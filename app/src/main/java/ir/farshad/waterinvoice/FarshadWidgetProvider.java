package ir.farshad.waterinvoice;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

/** Home-screen widget, model 3 (smart): gross/share/goal/next + tick list. */
public class FarshadWidgetProvider extends AppWidgetProvider {
    public static final String ACTION_TICK = "ir.farshad.waterinvoice.WIDGET_TICK";
    public static final String ACTION_CENTRE = "ir.farshad.waterinvoice.WIDGET_CENTRE";

    @Override
    public void onUpdate(Context context, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) updateOne(context, mgr, id);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager mgr, int id,
                                          android.os.Bundle options) {
        updateOne(context, mgr, id);
    }

    static void updateOne(Context context, AppWidgetManager mgr, int widgetId) {
        RemoteViews rv = new RemoteViews(context.getPackageName(), R.layout.widget_farshad);

        JSONArray services = WidgetStore.services(context);
        String today = WidgetStore.todayIso();
        long gross = 0;
        int done = 0;
        String next = "";
        for (int i = 0; i < services.length(); i++) {
            JSONObject o = services.optJSONObject(i);
            if (o == null) continue;
            boolean ticked = o.optBoolean("done");
            if (ticked) {
                done++;
                if (today.equals(o.optString("dateIso"))) gross += o.optLong("price");
            } else if (next.isEmpty()) {
                next = o.optString("customer") + " — " + WidgetStore.en(o.optLong("price")) + " تومان";
            }
        }
        long share = WidgetStore.shareOf(context, gross);
        long goal = WidgetStore.goal(context);
        int pct = goal > 0 ? (int) Math.min(100, share * 100 / goal) : 0;

        rv.setTextViewText(R.id.widget_gross, WidgetStore.en(gross));
        rv.setTextViewText(R.id.widget_share, WidgetStore.en(share));
        rv.setTextViewText(R.id.widget_goal_text,
                "هدف سهم امروز " + WidgetStore.en(goal) + " تومان");
        rv.setTextViewText(R.id.widget_goal_pct, pct + "%");
        rv.setProgressBar(R.id.widget_goal_bar, 100, pct, false);
        rv.setTextViewText(R.id.widget_next,
                next.isEmpty() ? "سرویس بعدی: —" : "سرویس بعدی: " + next);
        rv.setTextViewText(R.id.widget_counter,
                "\u200F" + done + " از " + services.length() + " سرویس انجام شد\u200F");

        // + opens the typing form
        Intent add = new Intent(context, WidgetFormActivity.class);
        add.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        rv.setOnClickPendingIntent(R.id.widget_plus, PendingIntent.getActivity(
                context, 1001, add,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        // Header tap opens the app
        Intent open = new Intent(context, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        rv.setOnClickPendingIntent(R.id.widget_title, PendingIntent.getActivity(
                context, 1002, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        // Scrollable service list
        Intent svc = new Intent(context, WidgetListService.class);
        svc.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        svc.setData(Uri.parse("farshad://widgetlist/" + widgetId));
        rv.setRemoteAdapter(R.id.widget_list, svc);
        rv.setEmptyView(R.id.widget_list, R.id.widget_empty);

        Intent tickTemplate = new Intent(context, FarshadWidgetProvider.class);
        tickTemplate.setAction(ACTION_TICK);
        tickTemplate.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId);
        tickTemplate.setData(Uri.parse("farshad://tick/" + widgetId));
        rv.setPendingIntentTemplate(R.id.widget_list, PendingIntent.getBroadcast(
                context, 2000 + widgetId, tickTemplate,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));

        mgr.updateAppWidget(widgetId, rv);
        mgr.notifyAppWidgetViewDataChanged(widgetId, R.id.widget_list);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (!ACTION_TICK.equals(intent.getAction())) return;
        String id = intent.getStringExtra("serviceId");
        String action = intent.getStringExtra("rowAction");
        if (id == null) return;
        JSONObject item = WidgetStore.find(context, id);
        if (item == null) return;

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
        try {
            item.put("done", done);
            if (done && item.optString("recordId").isEmpty()) {
                item.put("recordId", "w" + System.currentTimeMillis()
                        + Integer.toHexString((int) (Math.random() * 0xffffff)));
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
    }
}
