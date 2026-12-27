package ir.farshad.waterinvoice;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Durable queue for the closed-app cloud backup.
 *
 * The WebView prepares the exact schema-v5 payload while the app is open.
 * This class stores that payload in app-private storage and asks WorkManager
 * to upload it when a network connection is available. No foreground service
 * or permanent notification is used.
 */
final class BackgroundSyncStore {
    static final Object LOCK = new Object();

    private static final String PREFS = "farshad_background_sync";
    private static final String PAYLOAD_FILE = "background-sync-payload.json";
    private static final String TEMPLATE_FILE = "background-sync-template.json";
    private static final String LEDGER_FILE = "ledger-mirror.json";
    private static final String ONE_TIME_WORK = "farshad-background-sync";
    private static final String PERIODIC_WORK = "farshad-background-sync-periodic";

    private BackgroundSyncStore() {}

    static final class Queued {
        final String payload;
        final JSONObject meta;

        Queued(String payload, JSONObject meta) {
            this.payload = payload;
            this.meta = meta;
        }

        String queueId() {
            return meta.optString("queueId", "");
        }

        String uid() {
            return meta.optString("uid", "");
        }

        String expectedState() {
            String value = meta.optString("expectedState", "");
            return value == null || value.isEmpty() ? null : value;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static File payloadFile(Context context) {
        return new File(context.getFilesDir(), PAYLOAD_FILE);
    }

    static boolean queue(Context context, String payload, String metaJson) {
        if (payload == null || payload.isEmpty() || metaJson == null) return false;
        synchronized (LOCK) {
            try {
                JSONObject meta = new JSONObject(metaJson);
                if (meta.optString("queueId", "").isEmpty()
                        || meta.optString("uid", "").isEmpty()) {
                    return false;
                }
                File target = payloadFile(context);
                File temp = new File(context.getFilesDir(), PAYLOAD_FILE + ".tmp");
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(payload.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    out.getFD().sync();
                }
                if (target.exists() && !target.delete()) return false;
                if (!temp.renameTo(target)) return false;

                writeFileAtomic(context, TEMPLATE_FILE, payload);
                boolean saved = prefs(context).edit()
                        .putString("templateMeta", meta.toString())
                        .putString("meta", meta.toString())
                        .putString("state", "queued")
                        .putString("stateMessage", "")
                        .remove("blockedQueueId")
                        .remove("blockedRemoteState")
                        .commit();
                if (!saved) return false;
            } catch (Exception e) {
                return false;
            }
        }
        enqueue(context);
        return true;
    }

    static Queued read(Context context) {
        synchronized (LOCK) {
            try {
                String metaJson = prefs(context).getString("meta", "");
                File file = payloadFile(context);
                if (metaJson == null || metaJson.isEmpty() || !file.isFile()) return null;
                byte[] bytes = new byte[(int) file.length()];
                int offset = 0;
                try (FileInputStream in = new FileInputStream(file)) {
                    while (offset < bytes.length) {
                        int read = in.read(bytes, offset, bytes.length - offset);
                        if (read < 0) break;
                        offset += read;
                    }
                }
                if (offset != bytes.length) return null;
                return new Queued(new String(bytes, StandardCharsets.UTF_8),
                        new JSONObject(metaJson));
            } catch (Exception e) {
                return null;
            }
        }
    }

    static void clearIfQueueId(Context context, String queueId) {
        if (queueId == null || queueId.isEmpty()) return;
        synchronized (LOCK) {
            try {
                String metaJson = prefs(context).getString("meta", "");
                if (metaJson == null || metaJson.isEmpty()) return;
                JSONObject meta = new JSONObject(metaJson);
                if (!queueId.equals(meta.optString("queueId", ""))) return;
                File file = payloadFile(context);
                if (file.exists()) file.delete();
                prefs(context).edit()
                        .remove("meta")
                        .putString("state", "idle")
                        .putString("stateMessage", "")
                        .apply();
            } catch (Exception ignored) {
            }
        }
    }

    static void clearAll(Context context) {
        synchronized (LOCK) {
            File file = payloadFile(context);
            if (file.exists()) file.delete();
            File template = new File(context.getFilesDir(), TEMPLATE_FILE);
            if (template.exists()) template.delete();
            prefs(context).edit()
                    .remove("meta")
                    .remove("templateMeta")
                    .remove("blockedQueueId")
                    .remove("blockedRemoteState")
                    .putString("state", "idle")
                    .putString("stateMessage", "")
                    .apply();
        }
        WorkManager.getInstance(context).cancelUniqueWork(ONE_TIME_WORK);
    }

    static void markUploaded(Context context, String queueId, String generation) {
        markUploaded(context, queueId, generation, null);
    }

    static void markUploaded(Context context, String queueId, String generation,
                             String uploadedExpectedState) {
        synchronized (LOCK) {
            try {
                // Roll the expected remote state forward so a widget tick made
                // while this upload was in flight can upload next, closed-app.
                String[] metaKeys = {"meta", "templateMeta"};
                for (String key : metaKeys) {
                    String mj = prefs(context).getString(key, "");
                    if (mj == null || mj.isEmpty()) continue;
                    JSONObject m = new JSONObject(mj);
                    String expected = m.optString("expectedState", "");
                    String uploadedExpected = uploadedExpectedState == null
                            ? "" : uploadedExpectedState;
                    if ((queueId != null && queueId.equals(m.optString("queueId", "")))
                            || uploadedExpected.equals(expected)) {
                        m.put("expectedState", generation == null ? "" : generation);
                        prefs(context).edit().putString(key, m.toString()).apply();
                    }
                }
            } catch (Exception ignored) {
            }
            prefs(context).edit()
                    .putString("lastUploadedQueueId", queueId == null ? "" : queueId)
                    .putString("lastUploadedGeneration", generation == null ? "" : generation)
                    .putString("lastUploadedAt", String.valueOf(System.currentTimeMillis()))
                    .putString("state", "uploaded")
                    .putString("stateMessage", "")
                    .remove("blockedQueueId")
                    .remove("blockedRemoteState")
                    .apply();
        }
        clearIfQueueId(context, queueId);
    }

    static void markConflict(Context context, String queueId, String remoteState) {
        synchronized (LOCK) {
            prefs(context).edit()
                    .putString("blockedQueueId", queueId == null ? "" : queueId)
                    .putString("blockedRemoteState", remoteState == null ? "" : remoteState)
                    .putString("state", "conflict")
                    .putString("stateMessage",
                            "نسخه ابری در دستگاه دیگری تغییر کرده است؛ همگام‌سازی خودکار متوقف شد.")
                    .apply();
        }
    }

    static boolean isBlocked(Context context, String queueId, String remoteState) {
        SharedPreferences p = prefs(context);
        return queueId != null
                && queueId.equals(p.getString("blockedQueueId", ""))
                && (remoteState == null ? "" : remoteState)
                        .equals(p.getString("blockedRemoteState", ""));
    }

    static void markState(Context context, String state, String message) {
        prefs(context).edit()
                .putString("state", state == null ? "" : state)
                .putString("stateMessage", message == null ? "" : message)
                .apply();
    }

    static String stateJson(Context context) {
        try {
            SharedPreferences p = prefs(context);
            JSONObject out = new JSONObject();
            out.put("state", p.getString("state", "idle"));
            out.put("message", p.getString("stateMessage", ""));
            out.put("lastUploadedQueueId", p.getString("lastUploadedQueueId", ""));
            out.put("lastUploadedGeneration", p.getString("lastUploadedGeneration", ""));
            out.put("lastUploadedAt", p.getString("lastUploadedAt", ""));
            String metaJson = p.getString("meta", "");
            if (metaJson != null && !metaJson.isEmpty()) {
                JSONObject meta = new JSONObject(metaJson);
                out.put("queuedQueueId", meta.optString("queueId", ""));
                out.put("queuedUid", meta.optString("uid", ""));
            } else {
                out.put("queuedQueueId", "");
                out.put("queuedUid", "");
            }
            return out.toString();
        } catch (Exception e) {
            return "{\"state\":\"error\",\"message\":\"\"}";
        }
    }


    private static void writeFileAtomic(Context context, String name, String content)
            throws Exception {
        File temp = new File(context.getFilesDir(), name + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        }
        File target = new File(context.getFilesDir(), name);
        if (target.exists() && !target.delete()) throw new Exception("replace failed");
        if (!temp.renameTo(target)) throw new Exception("rename failed");
    }

    private static String readFile(Context context, String name) {
        try {
            File file = new File(context.getFilesDir(), name);
            if (!file.isFile()) return null;
            byte[] bytes = new byte[(int) file.length()];
            int offset = 0;
            try (FileInputStream in = new FileInputStream(file)) {
                while (offset < bytes.length) {
                    int read = in.read(bytes, offset, bytes.length - offset);
                    if (read < 0) break;
                    offset += read;
                }
            }
            return offset == bytes.length
                    ? new String(bytes, StandardCharsets.UTF_8) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** WebView mirrors its ledger here on every save; widget writes here directly. */
    static void setLedgerMirror(Context context, String recordsJson) {
        if (recordsJson == null || recordsJson.isEmpty()) return;
        synchronized (LOCK) {
            try {
                new JSONArray(recordsJson);
                writeFileAtomic(context, LEDGER_FILE, recordsJson);
            } catch (Exception ignored) {
            }
        }
    }

    private static JSONArray applyOpToRecords(JSONArray records, JSONObject op)
            throws Exception {
        String recordId = op.optString("recordId", "");
        if (recordId.isEmpty()) return records;
        JSONArray out = new JSONArray();
        JSONObject existing = null;
        int existingIx = -1;
        for (int i = 0; i < records.length(); i++) {
            JSONObject r = records.optJSONObject(i);
            if (r != null && recordId.equals(r.optString("id"))) {
                if (existing == null) { existing = r; existingIx = out.length(); }
            } else if (r != null) out.put(r);
        }
        if (!"remove".equals(op.optString("type"))) {
            long now = System.currentTimeMillis();
            // Start from the existing record so count/ignored/extra
            // fields survive, exactly like the JS merge.
            JSONObject item = existing != null
                    ? new JSONObject(existing.toString()) : new JSONObject();
            item.put("classification", existing != null
                    ? existing.optString("classification", "دسته‌بندی نشده")
                    : "دسته‌بندی نشده");
            item.put("id", recordId);
            item.put("customer", op.optString("customer", ""));
            item.put("phone", existing != null ? existing.optString("phone", "") : "");
            if (!item.has("count")) item.put("count", 1);
            // price is net of the water cost (model 1); gross and
            // waterCost ride along so the ledger keeps the breakdown.
            item.put("price", op.optLong("price", 0));
            long grossVal = op.has("gross") ? op.optLong("gross", 0)
                    : existing != null ? existing.optLong("gross", existing.optLong("grossPrice", op.optLong("price", 0)))
                    : op.optLong("price", 0);
            item.put("gross", grossVal);
            item.put("grossPrice", grossVal);
            item.put("waterCost", op.has("waterCost") ? op.optLong("waterCost", 0)
                    : existing != null ? existing.optLong("waterCost", 0) : 0);
            item.put("source", op.optString("source", ""));
            String opDate = op.optString("dateIso", "");
            item.put("date", opDate.isEmpty() && existing != null
                    ? existing.optString("date", "") : opDate);
            item.put("description", op.optString("description", ""));
            item.put("paid", existing != null && existing.optBoolean("paid"));
            if (!item.has("ignored")) item.put("ignored", false);
            item.put("createdAt", existing != null
                    ? existing.optLong("createdAt", now) : now);
            item.put("updatedAt", now);
            if (existingIx >= 0) {
                JSONArray placed = new JSONArray();
                for (int i = 0; i < out.length(); i++) {
                    if (i == existingIx) placed.put(item);
                    placed.put(out.get(i));
                }
                if (existingIx >= out.length()) placed.put(item);
                out = placed;
            } else out.put(item);
        }
        return out;
    }

    /**
     * Apply a widget tick/edit/delete directly to the shared ledger mirror and
     * to the retained cloud payload, then queue WorkManager. No app open needed:
     * the record is in the ledger storage the WebView reads on next launch and
     * the background worker uploads the updated payload while the app is closed.
     * Returns false only when no cloud payload template exists yet (the app has
     * never queued a sync since install); the op is still in the ledger mirror.
     */
    static boolean applyWidgetOp(Context context, JSONObject op) {
        boolean queuedForCloud = false;
        synchronized (LOCK) {
            try {
                String mirror = readFile(context, LEDGER_FILE);
                JSONArray records = mirror == null
                        ? new JSONArray() : new JSONArray(mirror);
                writeFileAtomic(context, LEDGER_FILE,
                        applyOpToRecords(records, op).toString());
            } catch (Exception ignored) {
            }
            try {
                Queued current = read(context);
                String payloadJson = current != null ? current.payload
                        : readFile(context, TEMPLATE_FILE);
                String metaJson = current != null ? current.meta.toString()
                        : prefs(context).getString("templateMeta", "");
                if (payloadJson == null || metaJson == null || metaJson.isEmpty()) {
                    return false;
                }
                JSONObject payload = new JSONObject(payloadJson);
                JSONObject snapshot = payload.optJSONObject("snapshot");
                if (snapshot == null) return false;
                JSONArray records = snapshot.optJSONArray("records");
                if (records == null) records = new JSONArray();
                snapshot.put("records", applyOpToRecords(records, op));
                String updated = payload.toString();
                JSONObject meta = new JSONObject(metaJson);
                meta.put("queueId", "w" + System.currentTimeMillis() + "-"
                        + Integer.toHexString(updated.hashCode()));
                meta.put("queuedAt", System.currentTimeMillis());
                writeFileAtomic(context, PAYLOAD_FILE, updated);
                writeFileAtomic(context, TEMPLATE_FILE, updated);
                queuedForCloud = prefs(context).edit()
                        .putString("meta", meta.toString())
                        .putString("templateMeta", meta.toString())
                        .putString("state", "queued")
                        .putString("stateMessage", "")
                        .remove("blockedQueueId")
                        .remove("blockedRemoteState")
                        .commit();
            } catch (Exception ignored) {
                queuedForCloud = false;
            }
        }
        if (queuedForCloud) enqueue(context);
        return queuedForCloud;
    }

    static void enqueue(Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();
        OneTimeWorkRequest request = new OneTimeWorkRequest.Builder(BackgroundSyncWorker.class)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build();
        WorkManager.getInstance(context).enqueueUniqueWork(
                ONE_TIME_WORK, ExistingWorkPolicy.REPLACE, request);
        enqueuePeriodic(context);
    }

    static void enqueuePeriodic(Context context) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();
        PeriodicWorkRequest request = new PeriodicWorkRequest.Builder(
                BackgroundSyncWorker.class, 6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build();
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request);
    }
}
