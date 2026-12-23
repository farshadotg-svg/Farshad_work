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

                boolean saved = prefs(context).edit()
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
            prefs(context).edit()
                    .remove("meta")
                    .remove("blockedQueueId")
                    .remove("blockedRemoteState")
                    .putString("state", "idle")
                    .putString("stateMessage", "")
                    .apply();
        }
        WorkManager.getInstance(context).cancelUniqueWork(ONE_TIME_WORK);
    }

    static void markUploaded(Context context, String queueId, String generation) {
        synchronized (LOCK) {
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
