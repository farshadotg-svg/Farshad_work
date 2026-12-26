package ir.farshad.waterinvoice;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Shared storage for the home-screen widget (model 3, approved design). */
public final class WidgetStore {
    public static final String PREFS = "farshad_widget";
    public static final String KEY_SERVICES = "farshad_widget_services_v1";
    public static final String KEY_PENDING = "farshad_widget_pending_v1";
    public static final String KEY_GOAL = "daily_goal";
    public static final String KEY_SHARE_PCT = "share_pct";
    public static final String KEY_TIMING_ENABLED = "farshad_widget_timing_enabled";
    public static final String KEY_TIMING_HOURS = "farshad_widget_timing_hours";
    public static final String KEY_SOURCES = "farshad_water_sources_v1";
    public static final String[] DEFAULT_SOURCES = {"نیروگاه", "ملارد", "حامد", "حسین"};

    private WidgetStore() {}

    /** Water-pickup locations, managed in app settings (model 2 tags)
     *  and pushed here via AndroidBridge.setWaterSources. */
    public static String[] sources(Context c) {
        try {
            JSONArray a = new JSONArray(prefs(c).getString(KEY_SOURCES, "[]"));
            java.util.List<String> out = new java.util.ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                String v = a.optString(i).trim();
                if (!v.isEmpty() && !out.contains(v)) out.add(v);
            }
            if (!out.isEmpty()) return out.toArray(new String[0]);
        } catch (Exception ignored) {}
        return DEFAULT_SOURCES.clone();
    }

    public static void setSources(Context c, String json) {
        try {
            JSONArray a = new JSONArray(json == null ? "[]" : json);
            JSONArray out = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                String v = a.optString(i).trim();
                if (!v.isEmpty()) out.put(v);
            }
            if (out.length() == 0) return;
            prefs(c).edit().putString(KEY_SOURCES, out.toString()).apply();
        } catch (Exception ignored) {}
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static JSONArray services(Context c) {
        try { return new JSONArray(prefs(c).getString(KEY_SERVICES, "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    public static void saveServices(Context c, JSONArray a) {
        prefs(c).edit().putString(KEY_SERVICES, a.toString()).apply();
        refresh(c);
    }

    public static JSONObject find(Context c, String id) {
        JSONArray a = services(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    public static void upsert(Context c, JSONObject item) {
        JSONArray a = services(c);
        boolean replaced = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && item.optString("id").equals(o.optString("id"))) {
                try { a.put(i, item); } catch (Exception ignored) {}
                replaced = true;
                break;
            }
        }
        if (!replaced) a.put(item);
        saveServices(c, a);
    }


    // ---- Pending delete/hide with 10s undo (model 2 v7, approved) ----
    // The service stays in the list with pendingAction/pendingUntil; the
    // row renders the blur frame over the card. Nothing is removed (and
    // no ledger op is queued) until the 10 seconds run out, so برگرد
    // restores the exact previous state for both delete and hide.

    public static void startPending(Context c, String id, String action) {
        JSONObject item = find(c, id);
        if (item == null) return;
        try {
            item.put("pendingAction", action);
            item.put("pendingUntil", System.currentTimeMillis() + 10000L);
        } catch (Exception ignored) {}
        upsert(c, item);
        schedulePendingTick(c);
    }

    public static void cancelPending(Context c, String id) {
        JSONObject item = find(c, id);
        if (item == null) return;
        item.remove("pendingAction");
        item.remove("pendingUntil");
        upsert(c, item);
    }

    public static boolean isPending(JSONObject o) {
        return o != null && !o.optString("pendingAction").isEmpty()
                && o.optLong("pendingUntil", 0) > System.currentTimeMillis();
    }

    /** Seconds shown in the timer circle: 1..10 counting up. */
    public static int pendingCount(JSONObject o) {
        long left = o.optLong("pendingUntil", 0) - System.currentTimeMillis();
        int elapsed = 10 - (int) Math.ceil(left / 1000.0);
        return Math.max(1, Math.min(10, elapsed + 1));
    }

    /** Highest current 1..10 count among pending rows, or -1. */
    public static int maxPendingCount(Context c) {
        int max = -1;
        JSONArray a = services(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && isPending(o)) max = Math.max(max, pendingCount(o));
        }
        return max;
    }

    public static boolean hasPending(Context c) {
        JSONArray a = services(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !o.optString("pendingAction").isEmpty()) return true;
        }
        return false;
    }

    /** Finalise every pending row whose 10 seconds are over. */
    public static void finalizeExpiredPending(Context c) {
        long now = System.currentTimeMillis();
        JSONArray a = services(c), out = new JSONArray();
        boolean changed = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) { changed = true; continue; }
            String action = o.optString("pendingAction");
            long until = o.optLong("pendingUntil", 0);
            if (!action.isEmpty() && until > 0 && now >= until) {
                changed = true;
                if ("delete".equals(action) && o.optBoolean("done")
                        && !o.optString("recordId").isEmpty()) {
                    try {
                        JSONObject op = new JSONObject();
                        op.put("type", "remove");
                        op.put("recordId", o.optString("recordId"));
                        queuePending(c, op);
                    } catch (Exception ignored) {}
                }
                continue; // row leaves the widget (hide: app record stays)
            }
            out.put(o);
        }
        if (changed) saveServices(c, out);
    }

    /** Wake the provider every second while a pending row counts. */
    public static void schedulePendingTick(Context c) {
        if (!hasPending(c)) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent i = new Intent(c, FarshadWidgetProvider.class);
        i.setAction(FarshadWidgetProvider.ACTION_EXPIRE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 4001, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        long at = System.currentTimeMillis() + 1000L;
        // Exact alarm: the inexact setAndAllowWhileIdle was batched by
        // the launcher/OEM and the 1..10 count never visibly moved.
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (Exception e) {
            try { am.setExact(AlarmManager.RTC_WAKEUP, at, pi); }
            catch (Exception e2) {
                try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi); }
                catch (Exception ignored) {}
            }
        }
    }

    public static void remove(Context c, String id) {
        JSONArray a = services(c), out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !id.equals(o.optString("id"))) out.put(o);
        }
        saveServices(c, out);
    }

    /**
     * Apply a ledger operation immediately: written into the shared ledger
     * mirror and the retained cloud payload, uploaded by WorkManager with the
     * app closed. The ops list only lets the WebView import the same record
     * into its localStorage whenever it next opens; nothing waits for that.
     */
    public static void queuePending(Context c, JSONObject op) {
        JSONArray a;
        try { a = new JSONArray(prefs(c).getString(KEY_PENDING, "[]")); }
        catch (Exception e) { a = new JSONArray(); }
        // Coalesce: only the latest op per record survives, so an
        // add queued before an un-tick remove can never replay after
        // it and re-register a duplicate.
        String rid = op.optString("recordId");
        if (!rid.isEmpty()) {
            JSONArray kept = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject old = a.optJSONObject(i);
                if (old != null && !rid.equals(old.optString("recordId"))) kept.put(old);
            }
            a = kept;
        }
        a.put(op);
        prefs(c).edit().putString(KEY_PENDING, a.toString()).commit();
        BackgroundSyncStore.applyWidgetOp(c, op);
    }

    public static String pendingJson(Context c) {
        return prefs(c).getString(KEY_PENDING, "[]");
    }

    public static void clearPending(Context c) {
        prefs(c).edit().remove(KEY_PENDING).commit();
    }

    public static long goal(Context c) {
        long g = prefs(c).getLong(KEY_GOAL, 0);
        return g > 0 ? g : 4000000L;
    }

    public static double sharePct(Context c) {
        float p = prefs(c).getFloat(KEY_SHARE_PCT, 33.3333f);
        return p > 0 ? p : 33.3333;
    }

    public static long shareOf(Context c, long amount) {
        double pct = sharePct(c);
        // Exact thirds: 33.3333% stored as float made 3,000,000/3 show
        // 999,999. Recognise the common fractions and divide exactly.
        if (Math.abs(pct - 100.0 / 3) < 0.01) return Math.round(amount / 3.0);
        if (Math.abs(pct - 25.0) < 0.01) return Math.round(amount / 4.0);
        if (Math.abs(pct - 50.0) < 0.01) return Math.round(amount / 2.0);
        return Math.round(amount * pct / 100.0);
    }

    public static boolean timingEnabled(Context c) {
        return prefs(c).getBoolean(KEY_TIMING_ENABLED, false);
    }

    public static int timingHours(Context c) {
        int h = prefs(c).getInt(KEY_TIMING_HOURS, 24);
        return (h == 12 || h == 24 || h == 48 || h == 72) ? h : 24;
    }

    /** Save timing choice; stamp legacy rows so they are not deleted at once. */
    public static void setTiming(Context c, boolean enabled, int hours) {
        int h = (hours == 12 || hours == 24 || hours == 48 || hours == 72) ? hours : 24;
        prefs(c).edit().putBoolean(KEY_TIMING_ENABLED, enabled)
                .putInt(KEY_TIMING_HOURS, h).apply();
        if (enabled) {
            JSONArray a = services(c);
            long now = System.currentTimeMillis();
            boolean changed = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && o.optLong("addedAt", 0) <= 0) {
                    try { o.put("addedAt", now); changed = true; }
                    catch (Exception ignored) {}
                }
            }
            if (changed) prefs(c).edit().putString(KEY_SERVICES, a.toString()).apply();
        }
        pruneExpired(c);
        refresh(c);
    }

    /**
     * Timing cleanup, deliberately narrow (v109): it may only remove a
     * service that is already ticked AND is not one of today's services.
     * Unticked services and today's services are never auto-deleted;
     * removing those from the widget is the user's own tap. App records
     * are never touched here.
     */
    public static void pruneExpired(Context c) {
        if (!timingEnabled(c)) return;
        long limit = timingHours(c) * 3600000L;
        long now = System.currentTimeMillis();
        String today = todayIso();
        JSONArray a = services(c), out = new JSONArray();
        boolean changed = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) { changed = true; continue; }
            long added = o.optLong("addedAt", 0);
            boolean removable = o.optBoolean("done")
                    && !today.equals(o.optString("dateIso"))
                    && added > 0 && now - added >= limit;
            if (removable) { changed = true; continue; }
            out.put(o);
        }
        if (changed) prefs(c).edit().putString(KEY_SERVICES, out.toString()).apply();
    }

    /**
     * A ticked service stays in the widget for the whole of its day, so
     * today's work never vanishes on its own (the v107/v108 10-second
     * auto-hide removed today's ticked rows and read as data loss).
     * Legacy ticked rows without doneAt also stay visible. Only a ticked
     * row from an earlier day leaves the list; its app record stays.
     * Manual removal is via the centre dialog ("حذف از ویجت").
     */
    public static boolean visibleInWidget(JSONObject o) {
        if (!o.optBoolean("done")) return true;
        if (o.optLong("doneAt", 0) <= 0) return true;
        String date = o.optString("dateIso");
        return date.isEmpty() || todayIso().equals(date);
    }

    public static String todayIso() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().getTime());
    }

    /** Resolve typed day text (امروز/فردا/پس‌فردا/weekday/Jalali date) to ISO date. */
    public static String resolveDay(String raw) {
        String s = raw == null ? "" : raw.trim();
        Calendar cal = Calendar.getInstance();
        if (s.isEmpty() || s.contains("امروز")) return iso(cal);
        if (s.contains("پس") && s.contains("فردا")) { cal.add(Calendar.DAY_OF_YEAR, 2); return iso(cal); }
        if (s.contains("فردا")) { cal.add(Calendar.DAY_OF_YEAR, 1); return iso(cal); }
        String[] names = {"شنبه", "یکشنبه", "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه"};
        // Calendar: SUNDAY=1..SATURDAY=7 ; Persian week starts Saturday
        int[] calDays = {Calendar.SATURDAY, Calendar.SUNDAY, Calendar.MONDAY, Calendar.TUESDAY,
                Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY};
        for (int i = 0; i < names.length; i++) {
            if (s.contains(names[i].replace("‌", "")) || s.contains(names[i])) {
                int diff = (calDays[i] - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7;
                if (diff == 0) diff = 7;
                cal.add(Calendar.DAY_OF_YEAR, diff);
                return iso(cal);
            }
        }
        // Jalali yyyy/mm/dd typed with English or Persian digits
        String norm = s.replaceAll("[۰-۹]", "0");
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (ch >= '۰' && ch <= '۹') sb.append((char) ('0' + (ch - '۰')));
            else sb.append(ch);
        }
        norm = sb.toString();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d{4})[/\\-.](\\d{1,2})[/\\-.](\\d{1,2})").matcher(norm);
        if (m.find()) {
            int jy = Integer.parseInt(m.group(1)), jm = Integer.parseInt(m.group(2)), jd = Integer.parseInt(m.group(3));
            int[] g = jalaliToGregorian(jy, jm, jd);
            return String.format(Locale.US, "%04d-%02d-%02d", g[0], g[1], g[2]);
        }
        return iso(cal);
    }

    private static String iso(Calendar cal) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.getTime());
    }

    private static int[] jalaliToGregorian(int jy, int jm, int jd) {
        jy += 1595;
        int days = -355668 + 365 * jy + (jy / 33) * 8 + ((jy % 33 + 3) / 4) + jd
                + (jm < 7 ? (jm - 1) * 31 : (jm - 7) * 30 + 186);
        int gy = 400 * (days / 146097);
        days %= 146097;
        if (days > 36524) {
            gy += 100 * (--days / 36524);
            days %= 36524;
            if (days >= 365) days++;
        }
        gy += 4 * (days / 1461);
        days %= 1461;
        if (days > 365) {
            gy += (days - 1) / 365;
            days = (days - 1) % 365;
        }
        int gd = days + 1;
        boolean leap = (gy % 4 == 0 && gy % 100 != 0) || gy % 400 == 0;
        int[] ml = {0, 31, leap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
        int gm = 1;
        while (gm <= 12 && gd > ml[gm]) { gd -= ml[gm]; gm++; }
        return new int[]{gy, gm, gd};
    }

    public static String en(long n) {
        return NumberFormat.getNumberInstance(Locale.US).format(n);
    }

    public static void refresh(Context c) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(c);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(c, FarshadWidgetProvider.class));
        if (ids.length == 0) return;
        Intent i = new Intent(c, FarshadWidgetProvider.class);
        i.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
        i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
        c.sendBroadcast(i);
        mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_list);
    }
}
