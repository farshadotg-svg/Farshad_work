package ir.farshad.waterinvoice;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Shared storage for the home-screen widget (model 3, approved design). */
public final class WidgetStore {
    private static final String TAG = "FarshadWidget";
    private static boolean loggedAlarmFallback;
    public static final String PREFS = "farshad_widget";
    public static final String KEY_SERVICES = "farshad_widget_services_v1";
    public static final String KEY_PENDING = "farshad_widget_pending_v1";
    /** Ids whose hide/delete already finalised (v119 tombstones). */
    public static final String KEY_REMOVED = "farshad_widget_removed_v1";
    public static final String KEY_GOAL = "daily_goal";
    public static final String KEY_SHARE_PCT = "share_pct";
    public static final String KEY_TIMING_ENABLED = "farshad_widget_timing_enabled";
    public static final String KEY_TIMING_HOURS = "farshad_widget_timing_hours";
    public static final String KEY_SOURCES = "farshad_water_sources_v1";
    /** Widget theme mode (v126 item 4): "light" | "dark" | "app"
     *  (follow the app day/night theme). Default "app". Pushed by the
     *  app via AndroidBridge.setWidgetTheme(mode, appTheme); the app
     *  keeps the choice in localStorage 'farshad-widget-theme'. */
    public static final String KEY_WIDGET_THEME = "farshad_widget_theme";
    /** Last app day/night theme pushed by the app: "light" | "dark"
     *  (localStorage 'water-accounting-theme-mode'). Default "dark"
     *  = unknown yet, so the approved dark widget shows unchanged
     *  until the app first pushes its real theme. */
    public static final String KEY_APP_THEME = "farshad_app_theme";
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
        } catch (Exception e) {
            Log.w(TAG, "water sources parse failed", e);
        }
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
            item.put("price", WidgetLogic.net(gross, cost));
        } catch (Exception ignored) {}
        return cost;
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static JSONArray rawServices(Context c) {
        try { return new JSONArray(prefs(c).getString(KEY_SERVICES, "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    /**
     * Live widget services. Tombstoned ids (hide/delete already
     * finalised, v119) are filtered here, at the single read point,
     * so no stale writer -- a dialog holding an old JSONObject, a
     * late tap, a re-merge -- can ever bring a removed row back:
     * find() misses it, upsert() refuses it, the list never sees it.
     */
    public static JSONArray services(Context c) {
        JSONArray raw = rawServices(c);
        java.util.Set<String> removed = removedIds(c);
        if (removed.isEmpty()) return raw;
        JSONArray out = new JSONArray();
        for (int i = 0; i < raw.length(); i++) {
            JSONObject o = raw.optJSONObject(i);
            if (o != null && removed.contains(o.optString("id"))) continue;
            out.put(raw.opt(i));
        }
        return out;
    }

    private static final long REMOVED_KEEP_MS = 14L * 24 * 3600000L;

    static java.util.Set<String> removedIds(Context c) {
        java.util.Set<String> out = new java.util.HashSet<>();
        try {
            String raw = prefs(c).getString(KEY_REMOVED, null);
            if (raw == null || raw.isEmpty() || "[]".equals(raw)) return out;
            JSONArray a = new JSONArray(raw);
            long cutoff = System.currentTimeMillis() - REMOVED_KEEP_MS;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                if (o.optLong("at", 0) < cutoff) continue; // aged out
                String id = o.optString("id");
                if (!id.isEmpty()) out.add(id);
            }
        } catch (Exception e) {
            Log.w(TAG, "removed-ids read failed", e);
        }
        return out;
    }

    static boolean isRemoved(Context c, String id) {
        return id != null && !id.isEmpty() && removedIds(c).contains(id);
    }

    /** Record a finalised hide/delete so the row can never return. */
    static void markRemoved(Context c, String id) {
        if (id == null || id.isEmpty()) return;
        try {
            JSONArray kept = new JSONArray();
            JSONArray a = new JSONArray(prefs(c).getString(KEY_REMOVED, "[]"));
            long now = System.currentTimeMillis();
            long cutoff = now - REMOVED_KEEP_MS;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || o.optLong("at", 0) < cutoff) continue;
                if (id.equals(o.optString("id"))) continue;
                kept.put(o);
            }
            JSONObject entry = new JSONObject();
            entry.put("id", id);
            entry.put("at", now);
            kept.put(entry);
            prefs(c).edit().putString(KEY_REMOVED, kept.toString()).commit();
        } catch (Exception e) {
            Log.e(TAG, "markRemoved failed", e);
        }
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
        // Strip tombstoned rows on every write too (v119): a caller
        // holding a pre-removal array must not persist the row back.
        java.util.Set<String> removed = removedIds(c);
        if (!removed.isEmpty()) {
            JSONArray out = new JSONArray();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && removed.contains(o.optString("id"))) continue;
                out.put(a.opt(i));
            }
            a = out;
        }
        // commit(), not apply(): the alarm/receiver that repaints the
        // countdown may run in a fresh process and must see this state.
        prefs(c).edit().putString(KEY_SERVICES, a.toString()).commit();
        if (refresh) refresh(c);
    }

    /** Repaint only the collection rows (no adapter rebind). */
    public static void notifyRows(Context c) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(c);
            int[] ids = mgr.getAppWidgetIds(
                    new ComponentName(c, FarshadWidgetProvider.class));
            if (ids.length > 0) {
                mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_list);
            }
        } catch (Exception e) {
            Log.e(TAG, "widget row repaint failed", e);
        }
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
        // A finalised hide/delete is final (v119): a stale dialog or
        // form still holding this item must not re-add it.
        if (isRemoved(c, item.optString("id"))) {
            Log.w(TAG, "upsert refused for removed service");
            return;
        }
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
    // Countdown engine (v118): PendingTimerService (started from the
    // foreground hide/delete tap) ticks a Handler on aligned 250ms
    // boundaries and repaints the rows; that is the primary engine.
    // Backup alarms here: one plain setExact() at the next 1s boundary
    // plus one setExactAndAllowWhileIdle() at expiry, each reusing a
    // constant PendingIntent so scheduling replaces, never duplicates.
    //
    // Why v116/v117 stayed broken: every repaint was driven by a
    // setExactAndAllowWhileIdle() alarm (1s in v116, 250ms in v117).
    // Android rate-limits exactly that API -- "it will not dispatch
    // these alarms more than about every minute" under normal
    // operation, longer in idle modes -- and documents Handler, not
    // AlarmManager, for ticks. Samsung enforces the batching, so the
    // receiver simply was not called each second: count stuck on 1,
    // then jumping. v117's other premise was also wrong: with
    // targetSdk 28 exact alarms are always allowed
    // (canScheduleExactAlarms() is true for targets below 31), so its
    // setAlarmClock fallback never ran -- and setAlarmClock is gated
    // by the same permission anyway, not exempt.
    // Overlay transitions repaint rows only (notifyRows), never a full
    // widget rebuild/adapter rebind, so برگرد taps are not swallowed.

    public static final long PENDING_MS = 10000L;

    public static void startPending(Context c, String id, String action) {
        // An earlier expired pending row finalises first, so it can
        // neither linger nor be restarted by this tap (v119).
        finalizeExpiredPending(c);
        JSONObject item = find(c, id);
        if (item == null) return;
        if (isPending(item)) return; // double tap: never restart the 10s
        try {
            item.put("pendingAction", action);
            item.put("pendingUntil", System.currentTimeMillis() + PENDING_MS);
        } catch (Exception ignored) {}
        upsert(c, item, false);
        schedulePendingTick(c); // backup alarms first: repaint latency
                                // must not delay them
        startTimerService(c);   // primary 250ms Handler engine; the
                                // caller is the foreground action
                                // dialog, so this start is allowed
        // Rows only, never a full widget rebuild (v119): refresh()
        // rebinds the whole collection, which reset the list,
        // swallowed برگرد taps and made the widget jump mid-count
        // (the second-6 jump). The summary does not change when an
        // overlay appears, so repainting the rows is enough and
        // paints the overlay immediately.
        notifyRows(c);
    }

    public static void cancelPending(Context c, String id) {
        JSONObject item = find(c, id);
        if (item == null) return;
        // برگرد after the 10s window must NOT resurrect the row
        // (v119 root cause): if the deadline already passed, the
        // hide/delete finalises instead of being cancelled. This
        // fired whenever the launcher still showed the stale
        // overlay after expiry and the user tapped برگرد.
        if (WidgetLogic.pendingExpired(item.optString("pendingAction"),
                item.optLong("pendingUntil", 0), System.currentTimeMillis())) {
            if (finalizeExpiredPending(c)) refresh(c);
            else notifyRows(c);
            return;
        }
        item.remove("pendingAction");
        item.remove("pendingUntil");
        upsert(c, item, false);
        // Another row may still be counting: keep its engine, else stop.
        if (hasActivePending(c)) schedulePendingTick(c);
        else { cancelPendingTick(c); stopTimerService(c); }
        // برگرد is instant at every size via the row repaint alone;
        // a full rebuild here was what made it feel stuck/jumpy.
        notifyRows(c);
    }

    public static boolean isPending(JSONObject o) {
        return o != null && !o.optString("pendingAction").isEmpty()
                && o.optLong("pendingUntil", 0) > System.currentTimeMillis();
    }

    /** Seconds shown in the timer circle: 1 at start, +1 each second, 10 last. */
    public static int pendingCount(JSONObject o) {
        long start = o.optLong("pendingUntil", 0) - PENDING_MS;
        return WidgetLogic.pendingCount(
                System.currentTimeMillis() - start, PENDING_MS);
    }

    /** Elapsed fraction 0..1 of the undo window, for the smooth ring. */
    public static float pendingFraction(JSONObject o) {
        long start = o.optLong("pendingUntil", 0) - PENDING_MS;
        return WidgetLogic.pendingFraction(
                System.currentTimeMillis() - start, PENDING_MS);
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
            if (WidgetLogic.pendingExpired(action, until, now)) {
                changed = true;
                // Tombstone first: from here the row cannot return,
                // whatever any stale writer does next (v119).
                markRemoved(c, o.optString("id"));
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
            if (!hasActivePending(c)) {
                cancelPendingTick(c);
                stopTimerService(c);
            }
        }
        return changed;
    }

    private static PendingIntent pendingAlarmPendingIntent(
            Context c, int requestCode, String data) {
        Intent i = new Intent(c, FarshadWidgetProvider.class);
        i.setAction(FarshadWidgetProvider.ACTION_EXPIRE);
        // Constant data per alarm: every schedule/cancel addresses the
        // SAME PendingIntent, so alarms replace each other instead of
        // stacking, and cancel really cancels them. The tick code/data
        // are unchanged from v117, so its leftover alarm is replaced.
        i.setData(android.net.Uri.parse(data));
        return PendingIntent.getBroadcast(c, requestCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent pendingTickPendingIntent(Context c) {
        return pendingAlarmPendingIntent(c, 4001, "farshad://pending-tick");
    }

    private static PendingIntent pendingExpiryPendingIntent(Context c) {
        return pendingAlarmPendingIntent(c, 4002, "farshad://pending-expiry");
    }

    /** Ring repaint step for the service Handler: 8 per second (v119,
     *  so the ring fills smoothly instead of 9-degree jumps). */
    static final long PENDING_STEP_MS = 125L;

    /** Backup-alarm repaint step: the number steps once a second. */
    private static final long PENDING_ALARM_STEP_MS = 1000L;

    /**
     * Delay until just past the next aligned 250ms boundary of the
     * earliest pending row (30..280ms), for PendingTimerService.
     * Boundaries derive from pendingUntil, never "now + step", so a
     * late tick cannot drift the count. 250ms when nothing is pending
     * (the service then re-checks and stops).
     */
    public static long nextTimerDelayMs(Context c) {
        long now = System.currentTimeMillis();
        long next = Long.MAX_VALUE;
        JSONArray a = services(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || !isPending(o)) continue;
            long until = o.optLong("pendingUntil", 0);
            next = Math.min(next, WidgetLogic.nextTickAt(
                    now, until - PENDING_MS, PENDING_STEP_MS, until));
        }
        if (next == Long.MAX_VALUE) return PENDING_STEP_MS;
        // +30ms: repaint just past the boundary so the painted
        // count/ring already read the new step.
        return Math.max(30L, Math.min(PENDING_STEP_MS + 30L, next + 30L - now));
    }

    /** Start the primary Handler engine; safe from any context. */
    public static void startTimerService(Context c) {
        try {
            c.startService(new Intent(c, PendingTimerService.class));
        } catch (Exception e) {
            // Background-start ban (e.g. re-arming from a widget
            // update after process death): not fatal, the backup
            // alarms below still tick each second and finalise.
            Log.w(TAG, "pending timer service start refused", e);
        }
    }

    public static void stopTimerService(Context c) {
        try {
            c.stopService(new Intent(c, PendingTimerService.class));
        } catch (Exception e) {
            Log.w(TAG, "pending timer service stop failed", e);
        }
    }

    /**
     * Arm the two backup alarms for the earliest pending row:
     *   tick   -- plain setExact() just after the next 1s boundary.
     *             Deliberately NOT setExactAndAllowWhileIdle(): that
     *             API is rate-limited to about one dispatch a minute,
     *             which is what froze the v116/v117 count. Plain
     *             setExact() has no such quota and fires on time
     *             while the user is watching the widget.
     *   expiry -- one setExactAndAllowWhileIdle() at pendingUntil, so
     *             the row still leaves on time if the service was
     *             killed and the device then idles. A single dispatch
     *             per pending row stays inside its quota in normal
     *             use; if a repeat delete inside a minute is quota-
     *             delayed, the service/tick path finalises anyway.
     * Exact alarms are always allowed here (targetSdk 28 < 31); the
     * canScheduleExactAlarms() check only guards a future target bump,
     * where the honest fallback is an inexact while-idle alarm --
     * setAlarmClock() needs the same permission and would also put a
     * bogus alarm-clock icon in the status bar, so it is not used.
     */
    public static void schedulePendingTick(Context c) {
        long now = System.currentTimeMillis();
        long nextTick = Long.MAX_VALUE;
        long earliestUntil = Long.MAX_VALUE;
        JSONArray a = services(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null || !isPending(o)) continue;
            long until = o.optLong("pendingUntil", 0);
            long boundary = WidgetLogic.nextTickAt(
                    now, until - PENDING_MS, PENDING_ALARM_STEP_MS, until);
            // +30ms: fire just past the boundary so the painted count
            // already reads the new second.
            nextTick = Math.min(nextTick, boundary + 30L);
            earliestUntil = Math.min(earliestUntil, until + 30L);
        }
        if (earliestUntil == Long.MAX_VALUE) { cancelPendingTick(c); return; }
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            Log.e(TAG, "pending tick: no AlarmManager");
            return;
        }
        PendingIntent tickPi = pendingTickPendingIntent(c);
        PendingIntent expiryPi = pendingExpiryPendingIntent(c);
        boolean exactAllowed = Build.VERSION.SDK_INT < 31
                || am.canScheduleExactAlarms();
        try {
            if (exactAllowed) {
                am.setExact(AlarmManager.RTC_WAKEUP, nextTick, tickPi);
                am.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, earliestUntil, expiryPi);
            } else {
                if (!loggedAlarmFallback) {
                    loggedAlarmFallback = true;
                    Log.w(TAG, "pending tick: exact alarms not granted, "
                            + "backup alarms are inexact; service is primary");
                }
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTick, tickPi);
                am.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, earliestUntil, expiryPi);
            }
        } catch (Exception e) {
            Log.e(TAG, "pending tick: exact schedule failed", e);
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextTick, tickPi);
                am.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, earliestUntil, expiryPi);
            } catch (Exception e2) {
                Log.e(TAG, "pending tick: fallback schedule failed", e2);
            }
        }
    }

    public static void cancelPendingTick(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        am.cancel(pendingTickPendingIntent(c));
        am.cancel(pendingExpiryPendingIntent(c));
    }

    public static void remove(Context c, String id) {
        markRemoved(c, id);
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
        return WidgetLogic.share(amount, sharePct(c));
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
    public static boolean visibleInWidget(Context c, JSONObject o) {
        // Callers pass rows from services(), which already filters
        // finalised hide/delete tombstones at the single read point.
        // Re-parsing the tombstone list for every row on every
        // 125ms timer repaint was pure overhead.
        if (!o.optBoolean("done")) return true;
        if (o.optLong("doneAt", 0) <= 0) return true;
        String date = o.optString("dateIso");
        if (date.isEmpty() || todayIso().equals(date)) return true;
        // Ticked today (early for tomorrow / late for yesterday):
        // keep the row today so it can still be unticked.
        String doneDay = new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                .format(new java.util.Date(o.optLong("doneAt", 0)));
        return todayIso().equals(doneDay);
    }

    // ---- Widget theme (v126 item 4) ----

    public static String widgetThemeMode(Context c) {
        return WidgetLogic.normalizeWidgetThemeMode(
                prefs(c).getString(KEY_WIDGET_THEME, "app"));
    }

    public static String appTheme(Context c) {
        String t = prefs(c).getString(KEY_APP_THEME, "dark");
        return "light".equals(t) ? "light" : "dark";
    }

    /** Effective appearance: true = cream/gold light, false = the
     *  approved dark-purple/gold. Read on every repaint, so a theme
     *  change only needs a refresh() to show. */
    public static boolean widgetIsLight(Context c) {
        return WidgetLogic.widgetIsLight(widgetThemeMode(c), appTheme(c));
    }

    /**
     * Store the widget theme choice + current app theme (either may
     * be null/empty = keep the stored value) and repaint if the
     * effective appearance flipped. Called from
     * AndroidBridge.setWidgetTheme on setting/app-theme change and
     * re-pushed by MainActivity on every resume, so follow-app can
     * never drift from the app theme for long.
     */
    public static void setWidgetTheme(Context c, String mode, String appTheme) {
        boolean wasLight = widgetIsLight(c);
        SharedPreferences.Editor e = prefs(c).edit();
        if (mode != null && !mode.trim().isEmpty()) {
            e.putString(KEY_WIDGET_THEME,
                    WidgetLogic.normalizeWidgetThemeMode(mode));
        }
        if (appTheme != null && !appTheme.trim().isEmpty()) {
            e.putString(KEY_APP_THEME,
                    "light".equals(appTheme.trim().toLowerCase(Locale.US))
                            ? "light" : "dark");
        }
        e.commit();
        if (widgetIsLight(c) != wasLight) refresh(c);
    }

    /**
     * Day label shown for a service, derived from its saved intended
     * date (dateIso) against today on every repaint (v126 item 3):
     * پس‌فردا -> فردا -> امروز -> دیروز -> Jalali date. The stored
     * record (day/dateIso) is never rewritten by this.
     */
    public static String dayLabel(JSONObject o) {
        if (o == null) return "امروز";
        return WidgetLogic.relativeDayLabel(
                o.optString("dateIso"), todayIso(), o.optString("day"));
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
        // v126: the derived label can read «دیروز» in the edit form;
        // it must resolve back to yesterday, never to today.
        if (s.contains("پریروز")) { cal.add(Calendar.DAY_OF_YEAR, -2); return iso(cal); }
        if (s.contains("دیروز")) { cal.add(Calendar.DAY_OF_YEAR, -1); return iso(cal); }
        // Longest first: "شنبه" is a substring of یکشنبه/دوشنبه/
        // سه‌شنبه/چهارشنبه/پنجشنبه, so checking it first resolved
        // every weekday to Saturday.
        String[] names = {"چهارشنبه", "پنجشنبه", "یکشنبه", "دوشنبه", "سه‌شنبه", "جمعه", "شنبه"};
        int[] calDays = {Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.SUNDAY,
                Calendar.MONDAY, Calendar.TUESDAY, Calendar.FRIDAY, Calendar.SATURDAY};
        String flat = s.replace(" ", "").replace("‌", "");
        for (int i = 0; i < names.length; i++) {
            if (flat.contains(names[i].replace("‌", ""))) {
                int diff = (calDays[i] - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7;
                if (diff == 0) diff = 7;
                cal.add(Calendar.DAY_OF_YEAR, diff);
                return iso(cal);
            }
        }
        // Smart typed date (v123): «28 دی» / «۲۸دی» / «28دی» for all
        // 12 Jalali months, Persian/English/Arabic digits, with or
        // without space/ZWNJ, ي/ك variants. Anchored to a month name
        // right after a 1-2 digit day, so amounts/names never match.
        {
            StringBuilder nb = new StringBuilder();
            for (char ch : s.toCharArray()) {
                if (ch >= '\u06F0' && ch <= '\u06F9') nb.append((char) ('0' + (ch - '\u06F0')));
                else if (ch >= '\u0660' && ch <= '\u0669') nb.append((char) ('0' + (ch - '\u0660')));
                else if (ch == '\u064A') nb.append('\u06CC');
                else if (ch == '\u0643') nb.append('\u06A9');
                else if (ch != '\u200C') nb.append(ch);
            }
            String[] months = {"\u0641\u0631\u0648\u0631\u062F\u06CC\u0646","\u0627\u0631\u062F\u06CC\u0628\u0647\u0634\u062A","\u062E\u0631\u062F\u0627\u062F","\u062A\u06CC\u0631","\u0645\u0631\u062F\u0627\u062F","\u0634\u0647\u0631\u06CC\u0648\u0631","\u0645\u0647\u0631","\u0622\u0628\u0627\u0646","\u0622\u0630\u0631","\u062F\u06CC","\u0628\u0647\u0645\u0646","\u0627\u0633\u0641\u0646\u062F"};
            String flat2 = nb.toString();
            for (int mi = 0; mi < 12; mi++) {
                java.util.regex.Matcher mm = java.util.regex.Pattern
                        .compile("(?<!\\d)(\\d{1,2})\\s*" + months[mi] + "(?!\\d)")
                        .matcher(flat2);
                if (mm.find()) {
                    int jd = Integer.parseInt(mm.group(1));
                    int jm = mi + 1;
                    int maxDay = jm <= 6 ? 31 : 30;
                    if (jd >= 1 && jd <= maxDay) {
                        int jy = currentJalaliYear(cal);
                        int[] gg = jalaliToGregorian(jy, jm, jd);
                        return String.format(Locale.US, "%04d-%02d-%02d", gg[0], gg[1], gg[2]);
                    }
                }
            }
        }
        // Jalali yyyy/mm/dd typed with English or Persian digits
        String norm = s.replaceAll("[۰-۹]", "0");
        StringBuilder sb = new StringBuilder();
        for (char ch : s.toCharArray()) {
            if (ch >= '۰' && ch <= '۹') sb.append((char) ('0' + (ch - '۰')));
            else if (ch >= '٠' && ch <= '٩') sb.append((char) ('0' + (ch - '٠')));
            else sb.append(ch);
        }
        norm = sb.toString();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d{4})[/\\-.](\\d{1,2})[/\\-.](\\d{1,2})").matcher(norm);
        if (m.find()) {
            int jy = Integer.parseInt(m.group(1)), jm = Integer.parseInt(m.group(2)), jd = Integer.parseInt(m.group(3));
            int maxDay = jm >= 1 && jm <= 6 ? 31 : jm >= 7 && jm <= 11 ? 30 : jm == 12 ? 30 : 0;
            if (jy < 1300 || jy > 1500 || maxDay == 0 || jd < 1 || jd > maxDay) return iso(cal);
            int[] g = jalaliToGregorian(jy, jm, jd);
            return String.format(Locale.US, "%04d-%02d-%02d", g[0], g[1], g[2]);
        }
        return iso(cal);
    }

    private static String iso(Calendar cal) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.getTime());
    }

    private static int currentJalaliYear(Calendar cal) {
        int gy = cal.get(Calendar.YEAR);
        int gm = cal.get(Calendar.MONTH) + 1;
        int gd = cal.get(Calendar.DAY_OF_MONTH);
        // Gregorian -> Jalali (standard arithmetic conversion).
        int[] gdm = {0,31,59,90,120,151,181,212,243,273,304,334};
        int jy = gy <= 1600 ? 0 : 979;
        gy -= gy <= 1600 ? 621 : 1600;
        int gy2 = gm > 2 ? gy + 1 : gy;
        int days = 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100
                + (gy2 + 399) / 400 - 80 + gd + gdm[gm - 1];
        jy += 33 * (days / 12053);
        days %= 12053;
        jy += 4 * (days / 1461);
        days %= 1461;
        if (days > 365) jy += (days - 1) / 365;
        return jy;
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
        // No full rebuild during a countdown (v119): an app-sync or
        // goal refresh landing mid-count rebound the collection and
        // the widget jumped (second 6) / برگرد taps were swallowed.
        // Repaint the rows only; the caller that finalises expiry
        // refreshes for real once nothing is pending.
        if (hasActivePending(c)) {
            notifyRows(c);
            return;
        }
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(c);
            int[] ids = mgr.getAppWidgetIds(
                    new ComponentName(c, FarshadWidgetProvider.class));
            if (ids.length == 0) return;
            Intent i = new Intent(c, FarshadWidgetProvider.class);
            i.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
            i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
            c.sendBroadcast(i);
            mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_list);
        } catch (Exception e) {
            Log.e(TAG, "widget refresh failed", e);
        }
    }
}
