package ir.farshad.waterinvoice;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.FirebaseFirestoreSettings;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.Source;
import com.google.firebase.firestore.Transaction;
import com.google.firebase.firestore.WriteBatch;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Uploads the WebView-prepared schema-v5 backup while the app is closed.
 * The generation check is identical in spirit to the in-app sync: if the
 * cloud copy changed on another device, nothing is overwritten.
 */
public class BackgroundSyncWorker extends Worker {
    private static final int CHUNK_CHARS = 140000;
    private static final int BATCH_SIZE = 450;

    public BackgroundSyncWorker(@NonNull Context context,
                                @NonNull WorkerParameters params) {
        super(context, params);
    }

    private static final class ConflictException extends Exception {
        final String remoteState;

        ConflictException(String remoteState) {
            super("Cloud backup changed on another device");
            this.remoteState = remoteState;
        }
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();
        BackgroundSyncStore.Queued queued = BackgroundSyncStore.read(context);
        if (queued == null) return Result.success();

        FirebaseUser user = FirebaseAuth.getInstance().getCurrentUser();
        if (user == null || !queued.uid().equals(user.getUid())) {
            BackgroundSyncStore.markState(context, "needs_sign_in",
                    "برای همگام‌سازی پس‌زمینه، یک بار داخل برنامه وارد حساب گوگل شو.");
            return Result.success();
        }

        String generation = null;
        DocumentReference base = null;
        try {
            JSONObject payload = new JSONObject(queued.payload);
            if (payload.optInt("schemaVersion", -1) != 5
                    || payload.optJSONObject("snapshot") == null
                    || payload.optJSONArray("invoicePhotos") == null) {
                BackgroundSyncStore.markState(context, "error",
                        "نسخه آماده پشتیبان معتبر نیست؛ برنامه را باز کن تا دوباره ساخته شود.");
                return Result.success();
            }

            FirebaseFirestore db = FirebaseFirestore.getInstance();
            try {
                db.setFirestoreSettings(new FirebaseFirestoreSettings.Builder()
                        .setPersistenceEnabled(false)
                        .build());
            } catch (IllegalStateException ignored) {
                // Firestore was already used in this process; Source.SERVER
                // below still prevents a stale generation check.
            }

            base = db.collection("users").document(queued.uid());
            DocumentSnapshot previous = Tasks.await(base.get(Source.SERVER), 30, TimeUnit.SECONDS);
            String oldGeneration = generationOf(previous);
            String remoteState = remoteStateOf(previous);
            if (!sameState(remoteState, queued.expectedState())) {
                BackgroundSyncStore.markConflict(context, queued.queueId(), remoteState);
                return Result.success();
            }
            if (BackgroundSyncStore.isBlocked(context, queued.queueId(), remoteState)) {
                return Result.success();
            }

            generation = System.currentTimeMillis() + "-"
                    + UUID.randomUUID().toString().replace("-", "").substring(0, 6);
            List<String> chunks = split(queued.payload);
            writeChunks(db, base, generation, chunks);

            JSONArray photos = payload.optJSONArray("invoicePhotos");
            int photoCount = queued.meta.optInt("photoCount",
                    photos == null ? 0 : photos.length());
            int photoChars = queued.meta.optInt("photoChars", 0);
            int skippedPhotos = queued.meta.optInt("skippedPhotos", 0);
            int totalPhotos = queued.meta.optInt("totalPhotos", photoCount);
            final String committedGeneration = generation;
            final int totalChunks = chunks.size();
            final DocumentReference baseRef = base;

            Tasks.await(db.runTransaction((Transaction.Function<Void>) transaction -> {
                DocumentSnapshot current = transaction.get(baseRef);
                String currentGeneration = generationOf(current);
                String currentState = remoteStateOf(current);
                if (!sameState(currentState, queued.expectedState())
                        || !sameState(currentGeneration, oldGeneration)) {
                    throw new FirebaseFirestoreException(
                            "Cloud backup changed during background sync",
                            FirebaseFirestoreException.Code.ABORTED);
                }
                Map<String, Object> manifest = new HashMap<>();
                manifest.put("generation", committedGeneration);
                manifest.put("total", totalChunks);
                manifest.put("schemaVersion", 5);
                manifest.put("photoCount", photoCount);
                manifest.put("photoChars", photoChars);
                manifest.put("skippedPhotos", skippedPhotos);
                manifest.put("totalPhotos", totalPhotos);
                manifest.put("createdAt", FieldValue.serverTimestamp());

                Map<String, Object> update = new HashMap<>();
                update.put("backupManifest", manifest);
                update.put("updatedAt", FieldValue.serverTimestamp());
                update.put("schemaVersion", 5);
                transaction.set(baseRef, update, com.google.firebase.firestore.SetOptions.merge());
                return null;
            }), 30, TimeUnit.SECONDS);

            // The manifest is committed; removing the previous generation is
            // best-effort and must not turn a successful sync into a retry.
            if (oldGeneration != null && !oldGeneration.equals(generation)) {
                try {
                    deleteGeneration(db, base, oldGeneration);
                } catch (Exception ignored) {
                }
            }
            BackgroundSyncStore.markUploaded(context, queued.queueId(), generation,
                    queued.expectedState());
            return Result.success();
        } catch (Exception e) {
            if (generation != null && base != null) {
                try {
                    deleteGeneration(FirebaseFirestore.getInstance(), base, generation);
                } catch (Exception ignored) {
                }
            }
            if (isConflict(e)) {
                BackgroundSyncStore.markConflict(context, queued.queueId(), null);
                return Result.success();
            }
            if (isPermissionFailure(e)) {
                BackgroundSyncStore.markState(context, "needs_sign_in",
                        "دسترسی همگام‌سازی پس‌زمینه کامل نیست؛ یک بار داخل برنامه وارد حساب گوگل شو.");
                return Result.success();
            }
            BackgroundSyncStore.markState(context, "retrying",
                    "همگام‌سازی پس‌زمینه عقب افتاد و دوباره تلاش می‌شود.");
            return getRunAttemptCount() < 5 ? Result.retry() : Result.failure();
        }
    }

    private static boolean sameState(String a, String b) {
        if (a == null) return b == null;
        return a.equals(b);
    }

    @SuppressWarnings("unchecked")
    private static String generationOf(DocumentSnapshot snapshot) {
        if (snapshot == null || !snapshot.exists()) return null;
        Object manifest = snapshot.get("backupManifest");
        if (manifest instanceof Map) {
            Object generation = ((Map<String, Object>) manifest).get("generation");
            return generation == null ? null : String.valueOf(generation);
        }
        return null;
    }

    private static String remoteStateOf(DocumentSnapshot snapshot) {
        String generation = generationOf(snapshot);
        if (generation != null) return generation;
        if (snapshot != null && snapshot.exists()
                && snapshot.get("records") instanceof List) {
            return "legacy";
        }
        return null;
    }

    private static List<String> split(String value) {
        List<String> out = new ArrayList<>();
        int start = 0;
        while (start < value.length()) {
            int end = Math.min(value.length(), start + CHUNK_CHARS);
            if (end < value.length()
                    && Character.isHighSurrogate(value.charAt(end - 1))) {
                end--;
            }
            out.add(value.substring(start, end));
            start = end;
        }
        if (out.isEmpty()) out.add("{}");
        return out;
    }

    private static void writeChunks(FirebaseFirestore db, DocumentReference base,
                                    String generation, List<String> chunks)
            throws Exception {
        for (int start = 0; start < chunks.size(); start += BATCH_SIZE) {
            WriteBatch batch = db.batch();
            int end = Math.min(chunks.size(), start + BATCH_SIZE);
            for (int i = start; i < end; i++) {
                Map<String, Object> chunk = new HashMap<>();
                chunk.put("generation", generation);
                chunk.put("index", i);
                chunk.put("total", chunks.size());
                chunk.put("data", chunks.get(i));
                batch.set(base.collection("backupChunks").document(generation + "-" + i), chunk);
            }
            Tasks.await(batch.commit(), 30, TimeUnit.SECONDS);
        }
    }

    private static void deleteGeneration(FirebaseFirestore db, DocumentReference base,
                                         String generation) throws Exception {
        QuerySnapshot snapshot = Tasks.await(
                base.collection("backupChunks")
                        .whereEqualTo("generation", generation)
                        .get(Source.SERVER),
                30, TimeUnit.SECONDS);
        List<DocumentSnapshot> docs = snapshot.getDocuments();
        for (int start = 0; start < docs.size(); start += BATCH_SIZE) {
            WriteBatch batch = db.batch();
            int end = Math.min(docs.size(), start + BATCH_SIZE);
            for (int i = start; i < end; i++) {
                batch.delete(docs.get(i).getReference());
            }
            Tasks.await(batch.commit(), 30, TimeUnit.SECONDS);
        }
    }

    private static boolean isConflict(Throwable e) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof ConflictException) return true;
            if (current instanceof FirebaseFirestoreException
                    && ((FirebaseFirestoreException) current).getCode()
                    == FirebaseFirestoreException.Code.ABORTED) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean isPermissionFailure(Throwable e) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof FirebaseFirestoreException) {
                FirebaseFirestoreException.Code code =
                        ((FirebaseFirestoreException) current).getCode();
                if (code == FirebaseFirestoreException.Code.PERMISSION_DENIED
                        || code == FirebaseFirestoreException.Code.UNAUTHENTICATED) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }
}
