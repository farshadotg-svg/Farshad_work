package ir.farshad.waterinvoice;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;

public class ReminderReceiver extends BroadcastReceiver {
    public static final String CHANNEL_ID = "farshad_reminders";
    public static final String PREFS = "farshad_reminders_prefs";
    public static final String PREF_ITEMS = "items";

    public static void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID, "یادآورهای دفتر هوشمند فرشاد",
                        NotificationManager.IMPORTANCE_HIGH);
                channel.setDescription("نوتیفیکیشن یادآور سرویس‌ها");
                channel.enableVibration(true);
                manager.createNotificationChannel(channel);
            }
        }
    }

    // Alarms are cleared by a reboot; re-arm the still-future reminders
    // persisted by MainActivity.scheduleReminders.
    private void rescheduleAfterBoot(Context context) {
        try {
            String json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(PREF_ITEMS, "[]");
            org.json.JSONArray items = new org.json.JSONArray(json == null ? "[]" : json);
            android.app.AlarmManager alarms =
                    (android.app.AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (alarms == null) return;
            boolean canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || alarms.canScheduleExactAlarms();
            for (int i = 0; i < items.length(); i++) {
                org.json.JSONObject item = items.getJSONObject(i);
                int id = item.optInt("id", 9100 + i);
                long at = item.optLong("at", 0);
                if (at <= System.currentTimeMillis()) continue;
                Intent intent = new Intent(context, ReminderReceiver.class);
                intent.putExtra("id", id);
                intent.putExtra("text", item.optString("text", "یادآور"));
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    flags |= PendingIntent.FLAG_IMMUTABLE;
                }
                PendingIntent pending =
                        PendingIntent.getBroadcast(context, id, intent, flags);
                if (canExact) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        alarms.setExactAndAllowWhileIdle(
                                android.app.AlarmManager.RTC_WAKEUP, at, pending);
                    } else {
                        alarms.setExact(android.app.AlarmManager.RTC_WAKEUP, at, pending);
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarms.setAndAllowWhileIdle(
                            android.app.AlarmManager.RTC_WAKEUP, at, pending);
                } else {
                    alarms.set(android.app.AlarmManager.RTC_WAKEUP, at, pending);
                }
            }
        } catch (Exception ignored) {
            // A failed re-arm must never crash the boot broadcast.
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            ensureChannel(context);
            rescheduleAfterBoot(context);
            return;
        }
        ensureChannel(context);
        String text = intent.getStringExtra("text");
        int id = intent.getIntExtra("id", 9100);
        Intent open = new Intent(context, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pending = PendingIntent.getActivity(context, id, open, flags);
        Notification notification = new NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_drop)
                .setColor(0xFFE8C77F)
                .setLargeIcon(android.graphics.BitmapFactory.decodeResource(context.getResources(), R.drawable.ic_launcher_final))
                .setContentTitle("دفتر هوشمند فرشاد · یادآور")
                .setContentText(text == null ? "یادآور" : text)
                .setStyle(new NotificationCompat.BigTextStyle()
                        .bigText(text == null ? "یادآور" : text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(Notification.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build();
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(id, notification);
    }
}
