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

    /**
     * Water-pickup locations + water cost (model 1), managed in app
     * settings and pushed here via AndroidBridge.setWaterSources(json).
     *
     * Canonical format the app should send (v116):
     *   [{"name":"نیروگاه","cost":500000,"enabled":true}, ...]
     * cost is tomans deducted from the entered (gross) price when the
     * service is registered/ticked, so the ledger price is net.
     * Backward compatible input also accepted:
     *   ["نیروگاه", ...]                          (legacy, cost 0)
     *   {"sources":[ ...either form above... ]}
     *   {"نیروگاه":500000, "ملارد":{"cost":0,"enabled":true}}
     * Object aliases: name/title/label/source, cost/waterCost/price/
     * amount/fee (number or digit string), enabled/active/on.
     * Stored normalised as the canonical array of {name,cost,enabled}.
     */
    public static final class WaterSource {
        public final String name;
        public final long cost;
        public final boolean enabled;
        WaterSource(String name, long cost, boolean enabled) {
            this.name = name; this.cost = cost; this.enabled = enabled;
        }
    }

    private static long parseCost(Object v) {
        if (v instanceof Number) return Math.max(0, ((Number) v).longValue());
        if (v == null) return 0;
        StringBuilder digits = new StringBuilder();
        for (char ch : String.valueOf(v).toCharArray()) {
            if (ch >= '0' && ch <= '9') digits.append(ch);
            else if (ch >= '۰' && ch <= '۹') digits.append((char) ('0' + ch - '۰'));
            else if (ch >= '٠' && ch <= '٩') digits.append((char) ('0' + ch - '٠'));
        }
        try { return digits.length() == 0 ? 0 : Long.parseLong(digits.toString()); }
        catch (Exception e) { return 0; }
    }

    private static void addSource(java.util.List<WaterSource> out,
                                  String name, long cost, boolean enabled) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) return;
        for (int i = 0; i < out.size(); i++) {
            if (out.get(i).name.equals(n)) {
                out.set(i, new WaterSource(n, cost, enabled));
                return;
            }
        }
        out.add(new WaterSource(n, Math.max(0, cost), enabled));
    }

    private static void parseSourceArray(JSONArray a,
                                         java.util.List<WaterSource> out) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) {
            Object v = a.opt(i);
            if (v instanceof JSONObject) {
                JSONObject o = (JSONObject) v;
                String name = o.optString("name");
                if (name.isEmpty()) name = o.optString("title");
                if (name.isEmpty()) name = o.optString("label");
                if (name.isEmpty()) name = o.optString("source");
                Object cost = o.has("cost") ? o.opt("cost")
                        : o.has("waterCost") ? o.opt("waterCost")
                        : o.has("price") ? o.opt("price")
                        : o.has("amount") ? o.opt("amount") : o.opt("fee");
                boolean enabled = o.has("enabled") ? o.optBoolean("enabled", true)
                        : o.has("active") ? o.optBoolean("active", true)
                        : !o.has("on") || o.optBoolean("on", true);
                addSource(out, name, parseCost(cost), enabled);
            } else if (v != null) {
                addSource(out, String.valueOf(v), 0, true);
            }
        }
    }

    static java.util.List<WaterSource> parseSources(String json) {
        java.util.List<WaterSource> out = new java.util.ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            String s = json.trim();
            if (s.startsWith("[")) {
                parseSourceArray(new JSONArray(s), out);
            } else {
                JSONObject o = new JSONObject(s);
                JSONArray a = o.optJSONArray("sources");
                if (a == null) a = o.optJSONArray("items");
                if (a == null) a = o.optJSONArray("data");
                if (a != null) {
                    parseSourceArray(a, out);
                } else {
                    java.util.Iterator<String> keys = o.keys();
                    while (keys.hasNext()) {
                        String name = keys.next();
                        Object v = o.opt(name);
                        if (v instanceof JSONObject) {
                            JSONObject so = (JSONObject) v;
                            Object cost = so.has("cost") ? so.opt("cost")
                                    : so.opt("waterCost");
                            boolean enabled = !so.has("enabled")
                                    || so.optBoolean("enabled", true);
                            addSource(out, name, parseCost(cost), enabled);
                        } else {
                            addSource(out, name, parseCost(v), true);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** All stored sources (defaults with cost 0 before the app pushes). */
    public static java.util.List<WaterSource> waterSources(Context c) {
        java.util.List<WaterSource> stored =
                parseSources(prefs(c).getString(KEY_SOURCES, "[]"));
        if (!stored.isEmpty()) return stored;
        java.util.List<WaterSource> def = new java.util.ArrayList<>();
        for (String n : DEFAULT_SOURCES) def.add(new WaterSource(n, 0, true));
        return def;
    }

    /** Names for the form dropdown: enabled ones (all if none enabled). */
    public static String[] sources(Context c) {
        java.util.List<WaterSource> all = waterSources(c);
        java.util.List<String> out = new java.util.ArrayList<>();
        for (WaterSource s : all) if (s.enabled) out.add(s.name);
        if (out.isEmpty()) for (WaterSource s : all) out.add(s.name);
        return out.toArray(new String[0]);
    }

    /** Water cost for a source name (0 if unknown / not pushed yet).
     *  Looked up even if disabled: an existing service keeps its cost. */
    public static long costForSource(Context c, String name) {
        if (name == null) return 0;
        for (WaterSource s : waterSources(c)) {
            if (s.name.equals(name.trim())) return s.cost;
        }
        return 0;
    }

    public static void setSources(Context c, String json) {
        java.util.List<WaterSource> parsed = parseSources(json);
        if (parsed.isEmpty()) return;
        JSONArray out = new JSONArray();
        try {
            for (WaterSource s : parsed) {
                JSONObject o = new JSONObject();
                o.put("name", s.name);
                o.put("cost", s.cost);
                o.put("enabled", s.enabled);
                out.put(o);
            }
        } catch (Exception ignored) {}
        String canonical = out.toString();
        boolean changed = !canonical.equals(prefs(c).getString(KEY_SOURCES, ""));
        if (changed) {
            prefs(c).edit().putString(KEY_SOURCES, canonical).commit();
            // Costs may have arrived/changed after services were typed:
            // re-derive the net price of not-yet-registered services
            // from their gross (never from the already-net price, so
            // this can never deduct twice). Ticked services already in
            // the ledger are left exactly as registered.
            JSONArray services = services(c);
            boolean itemsChanged = false;
            for (int i = 0; i < services.length(); i++) {
                JSONObject item = services.optJSONObject(i);
                if (item == null || item.optBoolean("done")) continue;
                long before = item.optLong("price");
                applyWaterCost(c, item);
                if (item.optLong("price") != before) itemsChanged = true;
            }
            if (itemsChanged) {
                prefs(c).edit().putString(KEY_SERVICES, services.toString()).apply();
            }
            refresh(c);
        }
    }

    /**
     * Model-1 deduction, idempotent by construction:
     *   gross     = amount the user entered (kept untouched)
     *   waterCost = current cost of item.source
     *   price     = max(0, gross - waterCost)   <- net, ledger amount
     * Always derived from gross, so form save -> tick -> untick ->
     * re-tick -> edit can never deduct the cost a second time.
     * Legacy items without gross: gross = price + waterCost (their
     * price was the entered amount, waterCost absent = 0).
     */
    public static long applyWaterCost(Context c, JSONObject item) {
        long gross = item.has("gross") ? item.optLong("gross")
                : item.optLong("price") + item.optLong("waterCost");
        long cost = costForSource(c, item.optString("source"));
        try {
            item.put("gross", gross);
            item.put("waterCost", cost);
            item.put("price", Math.max(0, gross - cost));
        } catch (Exception ignored) {}
        return cost;
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static JSONArray services(Context c) {
        try { return new JSONArray(prefs(c).getString(KEY_SERVICES, "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    public static void saveServices(Context c, JSONArray a) {
        saveServices(c, a, true);
    }

    /**
     * refresh=false: persist only. Pending-overlay transitions use this
     * plus notifyRows(): a full refresh() rebuilds the whole widget and
     * rebinds the ListView adapter, which on Samsung resets the list,
     * delays the row repaint and swallows برگرد taps. The summary does
     * not change when an overlay appears/disappears, so only the rows
     * need repainting.
     */
    public static void saveServices(Context c, JSONArray a, boolean refresh) {
        // commit(), not apply(): the alarm/receiver that repaints the
        // countdown may run in a fresh process and must see this state.
        prefs(c).edit().putString(KEY_SERVICES, a.toString()).commit();
        if (refresh) refresh(c);
    }

    /** Repaint only the collection rows (no adapter rebind). */
    public static void notifyRows(Context c) {
        AppWidgetManager mgr = AppWidgetManager.getInstance(c);
        int[] ids = mgr.getAppWidgetIds(new ComponentName(c, FarshadWidgetProvider.class));
        if (ids.length > 0) mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_list);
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
        upsert(c, item, true);
    }

    public static void upsert(Context c, JSONObject item, boolean refresh) {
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
        saveServices(c, a, refresh);
    }


    // ---- Pending delete/hide with 10s undo (model 2 v7, approved) ----
    // The service stays in the list with pendingAction/pendingUntil; the
    // row renders the blur frame over the card. Nothing is removed (and
    // no ledger op is queued) until the 10 seconds run out, so برگرد
    // restores the exact previous state for both delete and hide.
    //
    // Countdown engine (v116, single-flight): exactly ONE exact alarm
    // exists at any time. Every schedule call reuses the same
    // PendingIntent, so AlarmManager replaces the previous alarm
    // instead of adding another. Each alarm fires just after the next
    // 1-second boundary of the earliest pending row, the receiver
    // repaints the rows once and schedules the next boundary. There is
    // no goAsync thread: v115's 12s polling thread was frozen by
    // Samsung's app freezer / dropped past the broadcast window, so
    // the count sat on 1 and then jumped (1 -> 6 -> gone), and its
    // repeated notify calls were coalesced by the launcher. A short
    // alarm broadcast each second wakes a fresh process every time.
    // Overlay transitions repaint rows only (notifyRows), never a full
    // widget rebuild/adapter rebind, so برگرد taps are not swallowed.

    public static final long PENDING_MS = 10000L;

    public static void startPending(Context c, String id, String action) {
        JSONObject item = find(c, id);
        if (item == null) return;
        if (isPending(item)) return; // double tap: never restart the 10s
        try {
            item.put("pendingAction", action);
            item.put("pendingUntil", System.currentTimeMillis() + PENDING_MS);
        } catch (Exception ignored) {}
        upsert(c, item, false);
        notifyRows(c);          // overlay + count 1 + full ring step 1
        schedulePendingTick(c); // the one alarm, at the 1s boundary
    }

    public static void cancelPending(Context c, String id) {
        JSONObject item = find(c, id);
        if (item == null) return;
        item.remove("pendingAction");
        item.remove("pendingUntil");
        upsert(c, item, false);
        notifyRows(c);
        // Another row may still be counting: keep its chain, else stop.
        if (hasActivePending(c)) schedulePendingTick(c);
        else cancelPendingTick(c);
    }

    public static boolean isPending(JSONObject o) {
        return o != null && !o.optString("pendingAction").isEmpty()
                && o.optLong("pendingUntil", 0) > System.currentTimeMillis();
    }

    /** Seconds shown in the timer circle: 1 at start, +1 each second, 10 last. */
    public static int pendingCount(JSONObject o) {
        long start = o.optLong("pendingUntil", 0) - PENDING_MS;
        long elapsed = System.currentTimeMillis() - start;
        int count = (int) (elapsed / 1000L) + 1;
        return Math.max(1, Math.min(10, count));
    }

    /** Any row still inside its 10s window. */
    public static boolean hasActivePending(Context c) {
        JSONArray a = services(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && isPending(o)) return true;
        }
        return false;
    }

    /**
     * Finalise every pending row whose 10 seconds are over.
     * Persists quietly (no refresh): callers that need a repaint do it
     * themselves, so this is safe from updateOne()/factory reload
     * without recursive widget rebuilds. Returns true if a row left.
     */
    public static boolean finalizeExpiredPending(Context c) {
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
        if (changed) {
            saveServices(c, out, false);
            if (!hasActivePending(c)) cancelPendingTick(c);
        }
        return changed;
    }

    private static PendingIntent pendingTickPendingIntent(Context c) {
        Intent i = new Intent(c, FarshadWidgetProvider.class);
        i.setAction(FarshadWidgetProvider.ACTION_EXPIRE);
        // Constant data: every schedule/cancel addresses the SAME
        // PendingIntent, so alarms replace each other (single-flight)
        // and cancel really cancels the chain.
        i.setData(android.net.Uri.parse("farshad://pending-tick"));
        return PendingIntent.getBroadcast(c, 4001, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * Schedule the single countdown alarm just after the next
     * 1-second boundary (or expiry) of the earliest pending row.
     * Boundaries are derived from pendingUntil, not "now + 1000", so
     * the chain never drifts and the painted count is exact.
     */
    public static void schedulePendingTick(Context c) {
        long now = System.currentTimeMillis();
        long next = Long.MAX_VALUE;
        JSONArray a = services(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || !isPending(o)) continue;
            long until = o.optLong("pendingUntil", 0);
            long start = until - PENDING_MS;
            long boundary = start + ((now - start) / 1000L + 1) * 1000L;
            // +60ms: fire just past the boundary so pendingCount()
            // already reads the new second when the row repaints.
            next = Math.min(next, Math.min(boundary, until) + 60L);
        }
        if (next == Long.MAX_VALUE) { cancelPendingTick(c); return; }
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = pendingTickPendingIntent(c);
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
        } catch (Exception e) {
            try { am.setExact(AlarmManager.RTC_WAKEUP, next, pi); }
            catch (Exception e2) {
                try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi); }
                catch (Exception ignored) {}
            }
        }
    }

    public static void cancelPendingTick(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(pendingTickPendingIntent(c));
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
