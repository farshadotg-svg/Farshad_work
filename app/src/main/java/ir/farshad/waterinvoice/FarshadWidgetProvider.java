package ir.farshad.waterinvoice;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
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
 * v103: rows are STATIC RemoteViews added directly to the widget layout.
 * The old RemoteViews collection (ListView + WidgetListService) could sit on
 * "Loading..." forever when the launcher never bound the service; static
 * rows render with the widget itself, so there is no loading state at all.
 * Each row carries its own tick / hidden-centre PendingIntent.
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
    public static final String ACTION_TICK = "ir.farshad.waterinvoice.WIDGET_TICK";
    public static final String ACTION_CENTRE = "ir.farshad.waterinvoice.WIDGET_CENTRE";
    public static final String ACTION_EXPIRE = "ir.farshad.waterinvoice.WIDGET_EXPIRE";

    /** Shared-prefs key (in WidgetStore.PREFS) for the daily-goal toggle. */
    public static final String KEY_GOAL_ENABLED = "farshad_goal_enabled";

    private static final int MAX_ROWS = 10;
    // Height budget in dp, matching widget_farshad.xml / widget_row.xml.
    private static final int H_BASE = 76;      // padding 20 + header 32
                                               // + counter 18 + slack 6
    private static final int H_SUBTITLE = 15;
    private static final int H_CARDS = 64;     // incl. marginTop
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

    static void updateOne(Context context, AppWidgetManager mgr, int widgetId) {
        RemoteViews rv = new RemoteViews(context.getPackageName(), R.layout.widget_farshad);

        WidgetStore.finalizeExpiredPending(context);
        WidgetStore.pruneExpired(context);
        JSONArray services = WidgetStore.services(context);
        String today = WidgetStore.todayIso();
        long gross = 0;
        int done = 0;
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
                if (!WidgetStore.visibleInWidget(o)) continue;
                String oid = o.optString("id");
                if (!oid.isEmpty() && !seenIds.add(oid)) continue; // dedupe
                ordered.add(o);
            }
        }
        for (int i = 0; i < services.length(); i++) {
            JSONObject o = services.optJSONObject(i);
            if (o == null) continue;
            if (o.optBoolean("done")) {
                done++;
                if (today.equals(o.optString("dateIso"))) gross += o.optLong("price");
            } else if (next.isEmpty()) {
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
        rv.setTextViewText(R.id.widget_next,
                next.isEmpty() ? "سرویس بعدی: —" : "سرویس بعدی: " + next);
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
                android.util.TypedValue.COMPLEX_UNIT_SP, narrow ? 13 : 15);

        // Rows first: guarantee a target number of tickable rows for the
        // height, then add summary sections only while that target holds.
        // (Summary sections together cost ~2 rows, so they must earn it.)
        int targetRows = heightDp >= 330 ? 3 : heightDp >= 240 ? 2
                : (narrow && heightDp >= 205) ? 2 : 1;
        if (ordered.isEmpty()) targetRows = 0;
        boolean showSubtitle = false, showCards = false;
        boolean showGoal = false, showNext = false;
        // Priority order differs by width: in 2x2 the "next service" line
        // is the summary; in wide sizes the money cards + goal are.
        int[] order = narrow
                ? new int[]{H_NEXT, H_GOAL, H_CARDS, H_SUBTITLE}
                : new int[]{H_CARDS, H_GOAL, H_NEXT, H_SUBTITLE};
        for (int sectionH : order) {
            int secH = (sectionH == H_CARDS && narrow) ? 76 : sectionH;
            // Subtitle only as a caption to the cards in tall sizes; never
            // on its own in a short widget just because it is cheap.
            if (sectionH == H_SUBTITLE && (narrow || medium || !showCards || heightDp < 300)) continue;
            if (sectionH == H_GOAL && !goalEnabled) continue;
            int used = H_BASE
                    + (showSubtitle ? H_SUBTITLE : 0)
                    + (showCards ? H_CARDS : 0)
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
                + (showCards ? H_CARDS : 0)
                + (showGoal ? H_GOAL : 0)
                + (showNext ? H_NEXT : 0);
        int rowsFit = Math.max(0, Math.min(MAX_ROWS, (heightDp - usedFinal) / H_ROW));
        // Even at the 110dp minimum, show one row; the counter may clip on
        // the very smallest launchers, the tick never does.
        if (rowsFit < 1 && !ordered.isEmpty()) rowsFit = 1;

        if (narrow) {
            showSubtitle = false;
            showCards = true;
            showNext = true;
            if (goalEnabled) showGoal = true;
        }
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
        svc.setData(Uri.parse("farshad://list/" + widgetId + "/"
                + (narrow ? 0 : medium ? 1 : 2)));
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

        mgr.updateAppWidget(widgetId, rv);
    }


    private static RemoteViews rowViews(Context context, int widgetId,
                                        JSONObject o, boolean narrow, boolean medium) {
        // Narrow rows use their own layout: at 2-cell width the wide row's
        // price column + centre zone would squeeze the name to nothing.
        RemoteViews row = new RemoteViews(context.getPackageName(),
                (narrow || medium) ? R.layout.widget_row_narrow : R.layout.widget_row);
        boolean done = o.optBoolean("done");
        String id = o.optString("id");

        row.setTextViewText(R.id.row_name, o.optString("customer"));
        if (narrow || medium) {
            // Price under the name, in gold; medium also shows the share.
            if (medium) {
                row.setTextViewText(R.id.row_sub,
                        WidgetStore.en(o.optLong("price")) + " · "
                                + WidgetStore.en(WidgetStore.shareOf(context, o.optLong("price"))));
            } else {
                String src = o.optString("source");
                String d = o.optString("day");
                row.setTextViewText(R.id.row_sub,
                        (src.isEmpty() ? "" : src + " · ")
                                + (d.isEmpty() ? "امروز" : d));
            }
        } else {
            String sub = o.optString("source");
            String day = o.optString("day");
            row.setTextViewText(R.id.row_sub,
                    (sub.isEmpty() ? "" : sub + " · ") + (day.isEmpty() ? "امروز" : day));
            row.setTextViewText(R.id.row_price, WidgetStore.en(o.optLong("price")));
            row.setTextViewText(R.id.row_share,
                    WidgetStore.en(WidgetStore.shareOf(context, o.optLong("price"))));
        }
        row.setTextViewText(R.id.row_tick, done ? "✓" : "");
        row.setInt(R.id.row_tick, "setBackgroundResource",
                done ? R.drawable.widget_tick_done : R.drawable.widget_tick_empty);
        row.setTextColor(R.id.row_name,
                done ? Color.argb(140, 255, 255, 255) : Color.WHITE);

        row.setOnClickPendingIntent(R.id.row_tick,
                rowPendingIntent(context, widgetId, id, "tick"));
        // Hidden centre touch zone -> edit/delete
        row.setOnClickPendingIntent(R.id.row_centre,
                rowPendingIntent(context, widgetId, id, "centre"));
        return row;
    }

    private static PendingIntent rowPendingIntent(Context context, int widgetId,
                                                  String serviceId, String action) {
        Intent i = new Intent(context, FarshadWidgetProvider.class);
        i.setAction(ACTION_TICK);
        i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        i.putExtra("serviceId", serviceId);
        i.putExtra("rowAction", action);
        // Unique data per row/action so PendingIntents never collapse into
        // each other (extras alone do not distinguish PendingIntents).
        i.setData(Uri.parse("farshad://row/" + widgetId + "/"
                + Uri.encode(serviceId) + "/" + action));
        int requestCode = ("row" + widgetId + serviceId + action).hashCode();
        return PendingIntent.getBroadcast(context, requestCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (ACTION_EXPIRE.equals(intent.getAction())) {
            // Keep the process alive with goAsync and repaint the row
            // every second ourselves: relying on a fresh alarm broadcast
            // each second left the timer circle frozen on the launcher.
            final PendingResult result = goAsync();
            final Context app = context.getApplicationContext();
            new Thread(() -> {
                try {
                    // Repaint only the list rows each second. A full
                    // updateOne() rebuild every second reset the
                    // ListView, swallowed برگرد taps and made the
                    // 1..10 count jump (1, then 6, then 10).
                    AppWidgetManager mgr = AppWidgetManager.getInstance(app);
                    int[] ids = mgr.getAppWidgetIds(new android.content.ComponentName(
                            app, FarshadWidgetProvider.class));
                    long deadline = System.currentTimeMillis() + 12000L;
                    int lastCount = -1;
                    while (System.currentTimeMillis() < deadline) {
                        WidgetStore.finalizeExpiredPending(app);
                        if (!WidgetStore.hasPending(app)) break;
                        int count = WidgetStore.maxPendingCount(app);
                        if (count != lastCount) {
                            lastCount = count;
                            if (ids.length > 0) {
                                mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_list);
                            }
                        }
                        Thread.sleep(200L);
                    }
                    for (int wid : ids) updateOne(app, mgr, wid);
                    if (ids.length > 0) {
                        mgr.notifyAppWidgetViewDataChanged(ids, R.id.widget_list);
                    }
                } catch (Exception ignored) {
                } finally {
                    WidgetStore.schedulePendingTick(app);
                    result.finish();
                }
            }).start();
            return;
        }
        if (!ACTION_TICK.equals(intent.getAction())) return;
        String id = intent.getStringExtra("serviceId");
        String action = intent.getStringExtra("rowAction");
        if (id == null) return;
        JSONObject item = WidgetStore.find(context, id);
        if (item == null) return;

        if ("undoPending".equals(action)) {
            WidgetStore.cancelPending(context, id);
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
        JSONObject current = WidgetStore.find(context, item.optString("id"));
        if (current != null) {
            if (current.optBoolean("done") == done) return;
            item = current;
        }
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
        try {
            JSONObject op = new JSONObject();
            op.put("type", done ? "add" : "remove");
            op.put("recordId", item.optString("recordId"));
            op.put("customer", item.optString("customer"));
            op.put("source", item.optString("source"));
            op.put("price", item.optLong("price"));
            op.put("dateIso", item.optString("dateIso", WidgetStore.todayIso()));
            op.put("description", item.optString("description"));
            WidgetStore.queuePending(context, op);
        } catch (Exception ignored) {}
        WidgetStore.refresh(context);
        // No auto-hide timer: a ticked row stays for its day and leaves
        // only by the user's own "حذف از ویجت" tap (record stays).
    }
}
