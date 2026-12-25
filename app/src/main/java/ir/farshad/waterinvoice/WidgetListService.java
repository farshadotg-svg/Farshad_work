package ir.farshad.waterinvoice;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import org.json.JSONArray;
import org.json.JSONObject;

public class WidgetListService extends RemoteViewsService {
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        return new Factory(getApplicationContext());
    }

    static class Factory implements RemoteViewsFactory {
        private final Context context;
        private JSONArray services = new JSONArray();

        Factory(Context c) { context = c; }

        @Override public void onCreate() { reload(); }
        @Override public void onDataSetChanged() { reload(); }
        @Override public void onDestroy() {}
        @Override public int getCount() { return services.length(); }
        @Override public RemoteViews getLoadingView() { return new RemoteViews(context.getPackageName(), R.layout.widget_row); }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean hasStableIds() { return false; }

        private void reload() { try { services = WidgetStore.services(context); } catch (Exception e) { services = new JSONArray(); } }

        @Override
        public RemoteViews getViewAt(int position) {
            JSONObject o = services.optJSONObject(position);
            RemoteViews rv = new RemoteViews(context.getPackageName(), R.layout.widget_row);
            if (o == null) return rv;
            boolean done = o.optBoolean("done");
            String id = o.optString("id");

            rv.setTextViewText(R.id.row_name, o.optString("customer"));
            String sub = o.optString("source");
            String day = o.optString("day");
            rv.setTextViewText(R.id.row_sub,
                    (sub.isEmpty() ? "" : sub + " · ") + (day.isEmpty() ? "امروز" : day));
            rv.setTextViewText(R.id.row_price, WidgetStore.en(o.optLong("price")));
            rv.setTextViewText(R.id.row_share,
                    WidgetStore.en(WidgetStore.shareOf(context, o.optLong("price"))));
            rv.setTextViewText(R.id.row_tick, done ? "✓" : "");
            rv.setInt(R.id.row_tick, "setBackgroundResource",
                    done ? R.drawable.widget_tick_done : R.drawable.widget_tick_empty);
            int dim = done ? Color.argb(140, 255, 255, 255) : Color.WHITE;
            rv.setTextColor(R.id.row_name, dim);

            Intent tick = new Intent();
            tick.putExtra("serviceId", id);
            tick.putExtra("rowAction", "tick");
            rv.setOnClickFillInIntent(R.id.row_tick, tick);

            // Hidden centre touch zone (~2.5cm, nothing drawn) -> edit/delete
            Intent centre = new Intent();
            centre.putExtra("serviceId", id);
            centre.putExtra("rowAction", "centre");
            rv.setOnClickFillInIntent(R.id.row_centre, centre);
            return rv;
        }
    }
}
