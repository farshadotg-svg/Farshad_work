package ir.farshad.waterinvoice;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

/**
 * Primary countdown engine for the 10s pending delete/hide undo (v118).
 *
 * Why a service + Handler, not an alarm chain: Android documents that
 * setExactAndAllowWhileIdle() alarms are rate-limited ("it will not
 * dispatch these alarms more than about every minute" under normal
 * operation, longer in idle modes) and that AlarmManager is not for
 * ticks/timeouts -- Handler is. v116/v117 nevertheless drove every
 * 1s/250ms repaint from such an alarm, so on Samsung the dispatch was
 * batched/deferred and the number sat on 1, then jumped. No repaint
 * mechanism downstream of that alarm could ever look alive.
 *
 * This service is started from WidgetActionActivity while it is in the
 * foreground (the hide/delete tap), keeps the process non-cached for
 * the <=10s window, and repaints the rows on each aligned 250ms
 * boundary (smooth ring; the number steps each second, read from the
 * clock in WidgetListService). It finalises the row at expiry and
 * stops itself. It shows no notification and holds only a short
 * partial wakelock so the count also finishes if the screen goes off.
 *
 * Backup, if Samsung kills/freezes this service anyway: WidgetStore
 * also arms a plain setExact() alarm at each 1s boundary (no
 * allow-while-idle quota) plus one setExactAndAllowWhileIdle() alarm
 * at expiry, both handled by FarshadWidgetProvider. Whichever path
 * runs first finalises; the other then finds nothing pending.
 */
public class PendingTimerService extends Service {
    private static final String TAG = "FarshadWidget";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;
    /** True while the tick loop is scheduled (v119 re-entry guard). */
    private boolean looping;

    private final Runnable tick = new Runnable() {
        @Override public void run() { step(); }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        acquireLock();
        // The backup alarm re-starts this service every second; that
        // must NOT reset the loop (v119): removing + reposting the
        // tick each second added an extra repaint and shifted the
        // aligned 250ms boundaries, so the ring stuttered and the
        // list jumped. Only start the loop when it is not running;
        // a second pending row is picked up by the running loop,
        // which re-reads every pending row on each tick.
        if (!looping) {
            looping = true;
            handler.post(tick);
        }
        Log.i(TAG, "pending timer service started");
        // Not sticky: if the system kills us, the backup alarms in
        // WidgetStore still finalise the row; resurrecting with no
        // pending row would only stop again.
        return START_NOT_STICKY;
    }

    private void step() {
        try {
            boolean removed = WidgetStore.finalizeExpiredPending(this);
            if (WidgetStore.hasActivePending(this)) {
                // Timer-row repaint only: notifyRows rebinds the
                // collection rows in place; no full widget rebuild
                // and no adapter rebind during the countdown.
                WidgetStore.notifyRows(this);
                handler.postDelayed(tick, WidgetStore.nextTimerDelayMs(this));
            } else {
                looping = false;
                // Expiry (or برگرد already cleared it): one final
                // repaint so the row leaves / the overlay clears,
                // then stop. refresh() also fixes the counter.
                if (removed) WidgetStore.refresh(this);
                else WidgetStore.notifyRows(this);
                Log.i(TAG, "pending timer service done, removed=" + removed);
                stopSelf();
            }
        } catch (Exception e) {
            // Never loop on a broken state: the backup alarm chain
            // remains armed and will finalise at expiry.
            looping = false;
            Log.e(TAG, "pending timer tick failed", e);
            stopSelf();
        }
    }

    private void acquireLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null) return;
            if (lock == null) {
                lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                        "farshad:pending-timer");
                lock.setReferenceCounted(false);
            }
            // 15s covers one 10s window plus repaint; a later start
            // (second pending row) re-acquires and extends it. The
            // timeout guarantees the lock can never leak.
            lock.acquire(15000L);
        } catch (Exception e) {
            Log.w(TAG, "pending timer wakelock failed", e);
        }
    }

    @Override
    public void onDestroy() {
        looping = false;
        handler.removeCallbacks(tick);
        try {
            if (lock != null && lock.isHeld()) lock.release();
        } catch (Exception e) {
            Log.w(TAG, "pending timer wakelock release failed", e);
        }
        super.onDestroy();
    }
}
