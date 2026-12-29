package ir.farshad.waterinvoice;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Log;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Home-screen widget, model 3 (smart): gross/share/goal/next + tick rows.
 *
 * Rows are a scrollable RemoteViews collection (ListView +
 * WidgetListService, declared with BIND_REMOTEVIEWS); each row fills
 * serviceId/rowAction into the one mutable PendingIntent template.
 * Pending delete/hide overlays repaint via notifyRows only, driven by
 * PendingTimerService's Handler with WidgetStore's backup alarms
 * behind it (see there for why an alarm chain alone froze).
 *
 * Sizes: one layout, sections shown/hidden by the real widget size from
 * AppWidgetManager options, and as many rows as fit are added:
 *   2x2  header + next + 1-2 rows + counter (no cards/subtitle)
 *   4x2  header + cards + 1-2 rows + counter
 *   4x3  header + cards + goal + 2 rows + counter
 *   4x4  everything + 3-4 rows
 * Rows are guaranteed first (target by height); summary sections are
 * added only while that row target still holds, so tickable rows are
 * never squeezed out by the summary.
 */
public class FarshadWidgetProvider extends AppWidgetProvider {
    private static final String TAG = "FarshadWidget";
    public static final String ACTION_TICK = "ir.farshad.waterinvoice.WIDGET_TICK";
    public static final String ACTION_CENTRE = "ir.farshad.waterinvoice.WIDGET_CENTRE";
    public static final String ACTION_EXPIRE = "ir.farshad.waterinvoice.WIDGET_EXPIRE";

    /** Shared-prefs key (in WidgetStore.PREFS) for the daily-goal toggle. */
    public static final String KEY_GOAL_ENABLED = "farshad_goal_enabled";

    // Height budget in dp, matching widget_farshad.xml / widget_row.xml.
    private static final int H_BASE = 76;      // padding 20 + header 32
                                               // + counter 18 + slack 6
    private static final int H_SUBTITLE = 15;
    private static final int H_CARDS = 52;     // incl. marginTop (no تومان line, v119)
    private static final int H_GOAL = 29;      // bar + label row + margins
    private static final int H_NEXT = 36;      // incl. marginTop
    private static final int H_ROW = 54;       // 48 card + 6 gap

    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) updateOne(context, mgr, id);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager mgr, int id,
                                          Bundle options) {
        updateOne(context, mgr, id);
    }

    /**
     * Widget theme (v126 item 4): manual light / manual dark /
     * follow the app day/night theme (WidgetStore.widgetIsLight).
     * Dark is the approved dark-purple/gold exactly as before;
     * light is its cream/gold twin (same geometry, *_light
     * drawables). Every colour/background is set on every update,
     * both ways, so flipping the setting repaints cleanly.
     * Row colours/backgrounds live in WidgetListService.
     */
    static void applyTheme(Context context, RemoteViews rv) {
        boolean light = WidgetStore.widgetIsLight(context);
        int title = light ? Color.rgb(59, 47, 26) : Color.WHITE;
        int muted = light ? Color.rgb(138, 115, 80) : Color.rgb(185, 176, 216);
        int gold = light ? Color.rgb(154, 107, 31) : Color.rgb(232, 200, 122);
        int card = light ? R.drawable.widget_card_light : R.drawable.widget_card;
        rv.setInt(R.id.widget_root, "setBackgroundResource",
                light ? R.drawable.widget_bg_light : R.drawable.widget_bg);
        rv.setInt(R.id.widget_logo, "setBackgroundResource",
                light ? R.drawable.widget_logo_circle_light
                        : R.drawable.widget_logo_circle);
        rv.setTextColor(R.id.widget_logo, gold);
        rv.setTextColor(R.id.widget_title, title);
        rv.setTextColor(R.id.widget_plus,
                light ? Color.rgb(185, 138, 62) : Color.rgb(232, 200, 122));
        rv.setTextColor(R.id.widget_subtitle, muted);
        rv.setInt(R.id.widget_card_gross, "setBackgroundResource", card);
        rv.setInt(R.id.widget_card_share, "setBackgroundResource", card);
        rv.setInt(R.id.widget_card_gross_narrow, "setBackgroundResource", card);
        rv.setInt(R.id.widget_card_share_narrow, "setBackgroundResource", card);
        rv.setTextColor(R.id.widget_gross_label, muted);
        rv.setTextColor(R.id.widget_share_label, muted);
        rv.setTextColor(R.id.widget_gross_label_narrow, muted);
        rv.setTextColor(R.id.widget_share_label_narrow, muted);
        rv.setTextColor(R.id.widget_gross, gold);
        rv.setTextColor(R.id.widget_share, gold);
        rv.setTextColor(R.id.widget_gross_narrow, gold);
        rv.setTextColor(R.id.widget_share_narrow, gold);
        // No setProgressDrawableResource exists; tint the bar
        // instead (API 31+; older launchers keep the XML gold bar,
        // whose track is merely faint on cream).
        if (Build.VERSION.SDK_INT >= 31) {
            rv.setColorStateList(R.id.widget_goal_bar, "setProgressTintList",
                    android.content.res.ColorStateList.valueOf(
                            light ? Color.rgb(199, 150, 73)
                                    : Color.rgb(232, 200, 122)));
            rv.setColorStateList(R.id.widget_goal_bar,
                    "setProgressBackgroundTintList",
                    android.content.res.ColorStateList.valueOf(
                            light ? Color.argb(51, 185, 138, 62)
                                    : Color.argb(51, 255, 255, 255)));
        }
        rv.setTextColor(R.id.widget_goal_text, muted);
        rv.setTextColor(R.id.widget_goal_pct, gold);
        rv.setInt(R.id.widget_next, "setBackgroundResource", card);
        rv.setTextColor(R.id.widget_next, title);
        rv.setTextColor(R.id.widget_empty, muted);
        rv.setTextColor(R.id.widget_counter, gold);
    }

    static void updateOne(Context context, AppWidgetManager mgr, int widgetId) {
      try {
        RemoteViews rv = new RemoteViews(context.getPackageName(), R.layout.widget_farshad);

        WidgetStore.finalizeExpiredPending(context);
        // Re-arm the backup alarms if a pending row exists (e.g. after
        // reboot/app update killed them). Same PendingIntents, so this
        // replaces, never duplicates.
        if (WidgetStore.hasActivePending(context)) {
            WidgetStore.schedulePendingTick(context);
        }
        WidgetStore.pruneExpired(context);
        JSONArray services = WidgetStore.services(context);
        String today = WidgetStore.todayIso();
        long gross = 0;
        int doneVisible = 0;
        String next = "";
        // Undone first (stable within each group) so the tickable rows are
        // the ones that fit in small sizes; done rows follow.
        List<JSONObject> ordered = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < services.length(); i++) {
                JSONObject o = services.optJSONObject(i);
                if (o == null) continue;
                if (o.optBoolean("done") != (pass == 1)) continue;
                if (!WidgetStore.visibleInWidget(context, o)) continue;
                String oid = o.optString("id");
                if (!oid.isEmpty() && !seenIds.add(oid)) continue; // dedupe
                ordered.add(o);
            }
        }
        // Gross/next derive from the same deduped visible rows the
        // list and counter show, so a duplicated stored row can
        // never inflate the money tiles or counter differently.
        for (JSONObject o : ordered) {
            if (o.optBoolean("done")) {
                if (today.equals(o.optString("dateIso"))) gross += o.optLong("price");
            } else if (next.isEmpty() && !WidgetStore.isPending(o)) {
                next = o.optString("customer") + " — " + WidgetStore.en(o.optLong("price")) + " تومان";
            }
        }
        long share = WidgetStore.shareOf(context, gross);
        long goal = WidgetStore.goal(context);
        int pct = goal > 0 ? (int) Math.min(100, share * 100 / goal) : 0;
        boolean goalEnabled = WidgetStore.prefs(context)
                .getBoolean(KEY_GOAL_ENABLED, true);

        rv.setTextViewText(R.id.widget_gross, WidgetStore.en(gross));
        rv.setTextViewText(R.id.widget_share, WidgetStore.en(share));
        rv.setTextViewText(R.id.widget_gross_narrow, WidgetStore.en(gross));
        rv.setTextViewText(R.id.widget_share_narrow, WidgetStore.en(share));
        rv.setTextViewText(R.id.widget_goal_text,
                "هدف سهم امروز " + WidgetStore.en(goal) + " تومان");
        rv.setTextViewText(R.id.widget_goal_pct, pct + "%");
        rv.setProgressBar(R.id.widget_goal_bar, 100, pct, false);
        // No empty «سرویس بعدی: —» row (v119): the section is only
        // shown when a next service actually exists (see budget loop).
        rv.setTextViewText(R.id.widget_next,
                next.isEmpty() ? "" : "سرویس بعدی: " + next);
        // Counter text is set below, once the hidden-row count is known.

        // + opens the typing form
        Intent add = new Intent(context, WidgetFormActivity.class);
        add.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        rv.setOnClickPendingIntent(R.id.widget_plus, PendingIntent.getActivity(
                context, 1001, add,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        // Header tap opens the app
        Intent open = new Intent(context, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPi = PendingIntent.getActivity(
                context, 1002, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        rv.setOnClickPendingIntent(R.id.widget_title, openPi);
        rv.setOnClickPendingIntent(R.id.widget_counter, openPi);

        // ---- size-adaptive sections + row count ----
        Bundle opts = mgr.getAppWidgetOptions(widgetId);
        int widthDp = opts != null
                ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) : 0;
        int heightDp = opts != null
                ? opts.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) : 0;
        if (widthDp <= 0) widthDp = 320;   // first placement: assume 4 cells
        if (heightDp <= 0) heightDp = 240; // first placement: assume 3 cells
        // Width tiers per approved preview: narrow <285, medium 285-359
        // (share under price, no "هوشمند" label), full >=360.
        boolean narrow = widthDp < 285;
        boolean medium = !narrow && widthDp < 360;
        // The gold + is always visible, narrow included (the tap-F-to-
        // reveal experiment was cancelled by the user in v109).
        rv.setViewVisibility(R.id.widget_plus, View.VISIBLE);
        rv.setOnClickPendingIntent(R.id.widget_logo, openPi);
        rv.setTextViewText(R.id.widget_title,
                narrow ? "ویجت فرشاد" : "ویجت هوشمند فرشاد");
        rv.setTextViewTextSize(R.id.widget_title,
                android.util.TypedValue.COMPLEX_UNIT_SP, narrow ? 12.5f : 15);

        // Rows first: guarantee a target number of tickable rows for the
        // height, then add summary sections only while that target holds.
        // (Summary sections together cost ~2 rows, so they must earn it.)
        int targetRows = heightDp >= 330 ? 3 : heightDp >= 240 ? 2
                : (narrow && heightDp >= 205) ? 2 : 1;
        // Narrow stacked tiles cost ~2 rows; guaranteeing 3 rows
        // there priced the tiles out entirely at normal heights
        // (v119). Narrow guarantees 2 rows tall, 1 row shorter, so
        // the centred amounts stay visible and un-squeezed.
        if (narrow) targetRows = Math.min(targetRows, heightDp >= 300 ? 2 : 1);
        if (ordered.isEmpty()) targetRows = 0;
        boolean showSubtitle = false, showCards = false;
        boolean showGoal = false, showNext = false;
        // Priority order differs by width: in 2x2 the "next service" line
        // is the summary; in wide sizes the money cards + goal are.
        // Narrow too: money tiles first, then next, then goal --
        // every section must earn its height against the row target
        // (v119 removed the narrow override that forced cards+next+
        // goal visible at any height, squeezing the rows/counter
        // and leaving the big empty bottom half).
        int[] order = narrow
                ? new int[]{H_CARDS, H_NEXT, H_GOAL, H_SUBTITLE}
                : new int[]{H_CARDS, H_GOAL, H_NEXT, H_SUBTITLE};
        for (int sectionH : order) {
            // Narrow tiles stack vertically (one-line label beside
            // amount, no تومان): two one-line tiles cost ~70dp.
            int secH = (sectionH == H_CARDS && narrow) ? 70 : sectionH;
            if (sectionH == H_NEXT && next.isEmpty()) continue;
            // Subtitle only as a caption to the cards in tall sizes; never
            // on its own in a short widget just because it is cheap.
            if (sectionH == H_SUBTITLE && (narrow || medium || !showCards || heightDp < 300)) continue;
            if (sectionH == H_GOAL && !goalEnabled) continue;
            int used = H_BASE
                    + (showSubtitle ? H_SUBTITLE : 0)
                    + (showCards ? (narrow ? 70 : H_CARDS) : 0)
                    + (showGoal ? H_GOAL : 0)
                    + (showNext ? H_NEXT : 0)
                    + secH;
            if ((heightDp - used) / H_ROW >= targetRows) {
                if (sectionH == H_SUBTITLE) showSubtitle = true;
                else if (sectionH == H_CARDS) showCards = true;
                else if (sectionH == H_GOAL) showGoal = true;
                else showNext = true;
            }
        }
        int usedFinal = H_BASE
                + (showSubtitle ? H_SUBTITLE : 0)
                + (showCards ? (narrow ? 70 : H_CARDS) : 0)
                + (showGoal ? H_GOAL : 0)
                + (showNext ? H_NEXT : 0);

        if (narrow) showSubtitle = false;
        rv.setViewVisibility(R.id.widget_subtitle,
                showSubtitle ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(R.id.widget_cards,
                showCards && !narrow ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(R.id.widget_cards_stacked,
                showCards && narrow ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(R.id.widget_goal_container,
                showGoal ? View.VISIBLE : View.GONE);
        rv.setViewVisibility(R.id.widget_next,
                showNext ? View.VISIBLE : View.GONE);

        // ---- static rows ----
        // Scrollable collection list. Unique data per widget+tier so the
        // launcher rebinds the factory when the width tier changes.
        Intent svc = new Intent(context, WidgetListService.class);
        svc.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        svc.putExtra("tier", narrow ? 0 : medium ? 1 : 2);
        // Theme in the data URI too: flipping light/dark rebinds the
        // row factory, so rows can never keep the old theme's colours.
        svc.setData(Uri.parse("farshad://list/" + widgetId + "/"
                + (narrow ? 0 : medium ? 1 : 2) + "/"
                + (WidgetStore.widgetIsLight(context) ? "light" : "dark")));
        rv.setRemoteAdapter(R.id.widget_list, svc);
        rv.setEmptyView(R.id.widget_list, R.id.widget_empty);
        // One mutable template; each row fills in serviceId/rowAction.
        Intent tpl = new Intent(context, FarshadWidgetProvider.class);
        tpl.setAction(ACTION_TICK);
        tpl.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        tpl.setData(Uri.parse("farshad://template/" + widgetId));
        rv.setPendingIntentTemplate(R.id.widget_list,
                PendingIntent.getBroadcast(context, 3000 + widgetId, tpl,
                        PendingIntent.FLAG_UPDATE_CURRENT
                                | PendingIntent.FLAG_MUTABLE));
        for (JSONObject o : ordered) if (o.optBoolean("done")) doneVisible++;
        rv.setTextViewText(R.id.widget_counter,
                "\u200F" + doneVisible + " از " + ordered.size() + " سرویس انجام شد\u200F");

        // Counter directly under the cards, no empty bottom half
        // (v119): the list is exactly as tall as its rows (capped
        // at the space left, extra rows scroll inside). The XML no
        // longer gives it layout_weight, which stretched it to the
        // widget bottom and pinned the counter there.
        if (Build.VERSION.SDK_INT >= 31) {
            int available = heightDp - usedFinal - 6; // list marginTop
            rv.setViewLayoutHeight(R.id.widget_list,
                    WidgetLogic.listHeightDp(ordered.size(), H_ROW, available),
                    android.util.TypedValue.COMPLEX_UNIT_DIP);
        }

        applyTheme(context, rv);
        mgr.updateAppWidget(widgetId, rv);
      } catch (Exception e) {
        // Logged, not swallowed silently; a crashing provider can
        // get the widget disabled by the launcher.
        Log.e(TAG, "widget update failed", e);
      }
    }


    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        // Day rolled over (or timezone changed): repaint so relative
        // day labels step پس‌فردا -> فردا -> امروز -> دیروز on time
        // (v126 item 3). The 30-min updatePeriodMillis is the backstop
        // if the launcher delays these broadcasts.
        if (Intent.ACTION_DATE_CHANGED.equals(intent.getAction())
                || Intent.ACTION_TIMEZONE_CHANGED.equals(intent.getAction())) {
            WidgetStore.refresh(context);
            return;
        }
        if (ACTION_EXPIRE.equals(intent.getAction())) {
            // Backup alarm (1s tick or expiry; see WidgetStore): the
            // primary engine is PendingTimerService's Handler, this
            // path only has to keep the count/finalise correct if
            // Samsung killed that service. Finalise what expired, arm
            // the next boundary FIRST (repaint latency must not delay
            // the chain), try to revive the service, then repaint
            // rows once. A short partial wakelock stops the CPU
            // sleeping mid-repaint when the alarm woke a frozen
            // process.
            PowerManager.WakeLock lock = null;
            try {
                PowerManager pm = (PowerManager)
                        context.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                            "farshad:pending-tick");
                    lock.setReferenceCounted(false);
                    lock.acquire(3000L);
                }
            } catch (Exception e) {
                Log.w(TAG, "pending tick wakelock failed", e);
            }
            try {
                boolean removed = WidgetStore.finalizeExpiredPending(context);
                if (WidgetStore.hasActivePending(context)) {
                    WidgetStore.schedulePendingTick(context);
                    // Revive the 250ms Handler engine if it was killed;
                    // refused background starts are logged and harmless
                    // (this alarm path still ticks every second).
                    WidgetStore.startTimerService(context);
                    WidgetStore.notifyRows(context);
                } else {
                    WidgetStore.cancelPendingTick(context);
                    WidgetStore.stopTimerService(context);
                    if (removed) WidgetStore.refresh(context);
                    else WidgetStore.notifyRows(context);
                }
            } catch (Exception e) {
                Log.e(TAG, "pending tick handling failed", e);
            } finally {
                if (lock != null && lock.isHeld()) lock.release();
            }
            return;
        }
        if (!ACTION_TICK.equals(intent.getAction())) return;
        String id = intent.getStringExtra("serviceId");
        String action = intent.getStringExtra("rowAction");
        if (id == null) {
            Log.w(TAG, "widget tap without service id");
            return;
        }
        JSONObject item = WidgetStore.find(context, id);
        if (item == null) {
            Log.w(TAG, "widget tap for unknown service");
            return;
        }

        if ("undoPending".equals(action)) {
            // cancelPending itself refuses to resurrect an expired
            // row; it finalises instead (v119).
            WidgetStore.cancelPending(context, id);
            return;
        }
        if (WidgetLogic.pendingExpired(item.optString("pendingAction"),
                item.optLong("pendingUntil", 0), System.currentTimeMillis())) {
            // Stale row tapped after its window: finalise, never act
            // on it as if it were a normal service again.
            if (WidgetStore.finalizeExpiredPending(context)) {
                WidgetStore.refresh(context);
            } else {
                WidgetStore.notifyRows(context);
            }
            return;
        }
        if (WidgetStore.isPending(item)) return; // counting down: locked
        if ("centre".equals(action)) {
            Intent i = new Intent(context, WidgetActionActivity.class);
            i.putExtra("serviceId", id);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
            return;
        }
        // tick circle
        if (item.optBoolean("done")) {
            // Un-tick needs confirmation (only un-tick asks)
            Intent i = new Intent(context, WidgetConfirmActivity.class);
            i.putExtra("serviceId", id);
            i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(i);
        } else {
            tick(context, item, true);
        }
    }

    static void tick(Context context, JSONObject item, boolean done) {
        // Idempotent: a stale/double tap must not queue a second op
        // (that re-registered the same service in the ledger).
        if (item.optString("id").isEmpty()) return;
        JSONObject current = WidgetStore.find(context, item.optString("id"));
        // Stale dialog/row for a service already hidden/deleted:
        // never queue a ledger op for it (that resurrected records).
        if (current == null) return;
        if (WidgetStore.isPending(current)) return;
        if (current.optBoolean("done") == done) return;
        item = current;
        // Model 1: registering deducts the source's water cost from
        // the entered gross; price becomes net. Derived from gross
        // every time, so re-tick/edit never deducts twice. Un-tick
        // leaves the amounts untouched.
        if (done) WidgetStore.applyWaterCost(context, item);
        try {
            item.put("done", done);
            if (done) item.put("doneAt", System.currentTimeMillis());
            else item.remove("doneAt");
            if (done && item.optString("recordId").isEmpty()) {
                // Deterministic per widget service: re-tick, update or
                // re-merge always hits the same ledger record, never
                // a duplicate; un-tick removes that same record.
                item.put("recordId", "w" + item.optString("id"));
            }
        } catch (Exception ignored) {}
        WidgetStore.upsert(context, item);
        if (item.optString("recordId").isEmpty()) {
            WidgetStore.refresh(context);
            return;
        }
        try {
            JSONObject op = new JSONObject();
            op.put("type", done ? "add" : "remove");
            op.put("recordId", item.optString("recordId"));
            op.put("customer", item.optString("customer"));
            op.put("source", item.optString("source"));
            op.put("price", item.optLong("price")); // net of water cost
            op.put("gross", item.optLong("gross", item.optLong("price")));
            op.put("waterCost", item.optLong("waterCost"));
            op.put("dateIso", item.optString("dateIso", WidgetStore.todayIso()));
            op.put("description", item.optString("description"));
            WidgetStore.queuePending(context, op);
        } catch (Exception ignored) {}
        WidgetStore.refresh(context);
        // No auto-hide timer: a ticked row stays for its day and leaves
        // only by the user's own "حذف از ویجت" tap (record stays).
    }
}
