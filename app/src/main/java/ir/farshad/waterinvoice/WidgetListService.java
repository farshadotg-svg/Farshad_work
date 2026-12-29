package ir.farshad.waterinvoice;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.RemoteViews;
import android.util.Log;
import android.widget.RemoteViewsService;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Scrollable widget service list. Declared in the manifest with
 * BIND_REMOTEVIEWS (its absence was why the list sat on "Loading...").
 * Rows: undone first, deduped by service id; layout by width tier
 * (0 narrow, 1 medium, 2 full) passed from the provider.
 */
public class WidgetListService extends RemoteViewsService {
    private static final String TAG = "FarshadWidget";
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        int tier = intent != null ? intent.getIntExtra("tier", 2) : 2;
        return new Factory(getApplicationContext(), tier);
    }

    static class Factory implements RemoteViewsFactory {
        private final Context context;
        private final int tier;
        private List<JSONObject> items = new ArrayList<>();

        Factory(Context c, int tier) { context = c; this.tier = tier; }

        @Override public void onCreate() { reload(); }
        @Override public void onDataSetChanged() { reload(); }
        @Override public void onDestroy() { items.clear(); }
        @Override public int getCount() { return items.size(); }
        @Override public RemoteViews getLoadingView() { return null; }
        @Override public int getViewTypeCount() { return 1; }
        @Override public long getItemId(int position) {
            if (position < 0 || position >= items.size()) return position;
            return items.get(position).optString("id").hashCode();
        }
        @Override public boolean hasStableIds() { return true; }

        private void reload() {
            List<JSONObject> out = new ArrayList<>();
            try {
                WidgetStore.finalizeExpiredPending(context);
                WidgetStore.pruneExpired(context);
                JSONArray services = WidgetStore.services(context);
                Set<String> seen = new HashSet<>();
                for (int pass = 0; pass < 2; pass++) {
                    for (int i = 0; i < services.length(); i++) {
                        JSONObject o = services.optJSONObject(i);
                        if (o == null) continue;
                        if (o.optBoolean("done") != (pass == 1)) continue;
                        if (!WidgetStore.visibleInWidget(context, o)) continue;
                        String id = o.optString("id");
                        if (!id.isEmpty() && !seen.add(id)) continue;
                        out.add(o);
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "widget list reload failed", e);
            }
            items = out;
        }

        @Override
        public RemoteViews getViewAt(int position) {
            if (position < 0 || position >= items.size()) {
                Log.w(TAG, "widget row bind out of range");
                // Dataset shrank (expiry) between count and bind:
                // return a blank row instead of crashing the factory,
                // which froze the whole list on the launcher.
                RemoteViews blank = new RemoteViews(context.getPackageName(),
                        tier == 2 ? R.layout.widget_row : R.layout.widget_row_narrow);
                blank.setViewVisibility(R.id.row_pending, android.view.View.GONE);
                return blank;
            }
            JSONObject o = items.get(position);
            RemoteViews rv = new RemoteViews(context.getPackageName(),
                    tier == 2 ? R.layout.widget_row : R.layout.widget_row_narrow);
            boolean done = o.optBoolean("done");
            String id = o.optString("id");
            // Theme read on every bind (v126 item 4): dark = approved
            // dark-purple/gold unchanged, light = cream/gold twin.
            boolean light = WidgetStore.widgetIsLight(context);
            int nameColor = light ? Color.rgb(59, 47, 26) : Color.WHITE;
            int subColor = light ? Color.rgb(138, 115, 80)
                    : Color.rgb(185, 176, 216);
            int goldColor = light ? Color.rgb(154, 107, 31)
                    : Color.rgb(232, 200, 122);
            rv.setInt(R.id.row_card, "setBackgroundResource",
                    light ? R.drawable.widget_card_light
                            : R.drawable.widget_card);
            // Day label derived from the saved dateIso vs today on
            // every repaint (v126 item 3), never the raw stored text:
            // پس‌فردا -> فردا -> امروز -> دیروز -> Jalali date.
            String dayLabel = WidgetStore.dayLabel(o);

            rv.setTextViewText(R.id.row_name, o.optString("customer"));
            if (tier == 2) {
                String sub = o.optString("source");
                rv.setTextViewText(R.id.row_sub,
                        (sub.isEmpty() ? "" : sub + " · ") + dayLabel);
                rv.setTextViewText(R.id.row_price, WidgetStore.en(o.optLong("price")));
                rv.setTextViewText(R.id.row_share,
                        WidgetStore.en(WidgetStore.shareOf(context, o.optLong("price"))));
            } else if (tier == 1) {
                rv.setTextViewText(R.id.row_sub,
                        WidgetStore.en(o.optLong("price")) + " · "
                                + WidgetStore.en(WidgetStore.shareOf(context, o.optLong("price"))));
            } else {
                // Narrow preview: prices hidden, name + source · day.
                String src = o.optString("source");
                rv.setTextViewText(R.id.row_sub,
                        (src.isEmpty() ? "" : src + " · ") + dayLabel);
            }
            rv.setTextViewText(R.id.row_tick, done ? "✓" : "");
            rv.setInt(R.id.row_tick, "setBackgroundResource",
                    done ? (light ? R.drawable.widget_tick_done_light
                                  : R.drawable.widget_tick_done)
                         : (light ? R.drawable.widget_tick_empty_light
                                  : R.drawable.widget_tick_empty));
            rv.setTextColor(R.id.row_tick,
                    light ? Color.rgb(58, 42, 8) : Color.rgb(36, 26, 69));
            // Solid colours always (v119): done rows used alpha-faded
            // text, which read as shadowed/double-printed amounts
            // under the name during and after the timer. The gold
            // tick alone marks a service done.
            rv.setTextColor(R.id.row_name, nameColor);
            rv.setTextColor(R.id.row_sub, subColor);
            if (tier == 2) {
                rv.setTextColor(R.id.row_price, goldColor);
                rv.setTextColor(R.id.row_share, subColor);
            }

            Intent tick = new Intent();
            tick.putExtra("serviceId", id);
            tick.putExtra("rowAction", "tick");
            rv.setOnClickFillInIntent(R.id.row_tick, tick);

            Intent centre = new Intent();
            centre.putExtra("serviceId", id);
            centre.putExtra("rowAction", "centre");
            rv.setOnClickFillInIntent(R.id.row_centre, centre);

            // Pending delete/hide: blur frame exactly over the card,
            // timer right counting 1..10, text centre, برگرد left.
            // EVERY field is set on EVERY bind: the launcher recycles
            // row views, so anything set only while pending (undo
            // fill-in intent with the old serviceId, text size, ring)
            // would leak into the next row bound into that view.
            boolean pending = WidgetStore.isPending(o);
            int count = pending ? WidgetStore.pendingCount(o) : 1;
            if (pending) {
                // Clean opaque card: blank every underlying text so
                // name/amount can never ghost through the overlay,
                // whatever the launcher does with translucency.
                // Restored on the next bind (set above every time).
                rv.setTextViewText(R.id.row_name, "");
                rv.setTextViewText(R.id.row_sub, "");
                if (tier == 2) {
                    rv.setTextViewText(R.id.row_price, "");
                    rv.setTextViewText(R.id.row_share, "");
                }
                rv.setTextViewText(R.id.row_tick, "");
            }
            // Hide the tick circle and centre zone under the pending
            // frame: the gold tick showed through the timer circle and
            // the centre zone could steal the برگرد tap.
            // Whole underlying content hidden while pending (v119),
            // not just blanked texts: a recycled row view can keep
            // stale text actions, and name/amount ghosted through
            // as a double print. Set on every bind, both ways.
            rv.setViewVisibility(R.id.row_content,
                    pending ? android.view.View.INVISIBLE : android.view.View.VISIBLE);
            rv.setViewVisibility(R.id.row_tick,
                    pending ? android.view.View.INVISIBLE : android.view.View.VISIBLE);
            rv.setViewVisibility(R.id.row_centre,
                    pending ? android.view.View.GONE : android.view.View.VISIBLE);
            rv.setViewVisibility(R.id.row_pending,
                    pending ? android.view.View.VISIBLE : android.view.View.GONE);
            // Pending overlay follows the theme too, set on every
            // bind like everything else (recycled row views).
            int pendingGold = light ? Color.rgb(140, 104, 43)
                    : Color.rgb(232, 200, 122);
            rv.setInt(R.id.row_pending, "setBackgroundResource",
                    light ? R.drawable.widget_pending_bg_light
                            : R.drawable.widget_pending_bg);
            rv.setTextColor(R.id.row_pending_text, pendingGold);
            rv.setTextColor(R.id.row_timer, pendingGold);
            rv.setTextColor(R.id.row_undo, pendingGold);
            rv.setInt(R.id.row_undo, "setBackgroundResource",
                    light ? R.drawable.widget_undo_pill_light
                            : R.drawable.widget_undo_pill);
            rv.setTextViewText(R.id.row_timer, String.valueOf(count));
            // Bitmap only on the pending row: attaching it to every row
            // would bloat each RemoteViews parcel (~83KB/row) and slow
            // the per-second repaint. A recycled normal row keeps the
            // old ring, but its overlay is GONE, so it never shows.
            if (pending) rv.setImageViewBitmap(R.id.row_timer_ring,
                    timerRing(WidgetStore.pendingFraction(o), light));
            // Short texts exactly, every size (v119): the long
            // sentences were squeezed/clipped, above all narrow.
            rv.setTextViewText(R.id.row_pending_text,
                    "delete".equals(o.optString("pendingAction"))
                            ? "حذف کلی"
                            : "حذف از ویجت");
            rv.setTextViewTextSize(R.id.row_pending_text,
                    android.util.TypedValue.COMPLEX_UNIT_SP, 13f);
            Intent undo = new Intent();
            undo.putExtra("serviceId", id);
            undo.putExtra("rowAction", "undoPending");
            rv.setOnClickFillInIntent(R.id.row_undo, undo);
            return rv;
        }

        // Timer ring bitmaps, one per 125ms step (81 frames),
        // generated once. A generated bitmap is used instead of a
        // ProgressBar/drawable because RemoteViews in the Samsung
        // launcher does not animate or re-level a determinate
        // circular ProgressBar reliably. The arc sweep is the exact
        // elapsed fraction, repainted every 125ms, so the ring
        // moves smoothly while the number steps once a second.
        // 96px is the 36dp timer at ~2.7x density; the old 144px
        // bitmap bloated every repaint parcel for no visible gain.
        // One cache per theme (v126): [0]=dark, [1]=light.
        private static final Bitmap[][] RINGS = new Bitmap[2][81];

        private static Bitmap timerRing(float fraction, boolean light) {
            int step = Math.max(0, Math.min(80, Math.round(fraction * 80f)));
            Bitmap cached = RINGS[light ? 1 : 0][step];
            if (cached != null) return cached;
            int size = 96;
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(light ? Color.rgb(255, 243, 214)
                    : Color.argb(255, 30, 20, 64));
            canvas.drawCircle(size / 2f, size / 2f, size / 2f - 1f, fill);
            float stroke = 7f;
            RectF arc = new RectF(stroke, stroke, size - stroke, size - stroke);
            Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
            track.setStyle(Paint.Style.STROKE);
            track.setStrokeWidth(stroke);
            track.setColor(light ? Color.argb(64, 199, 150, 73)
                    : Color.argb(64, 232, 200, 122));
            canvas.drawArc(arc, 0f, 360f, false, track);
            Paint progress = new Paint(Paint.ANTI_ALIAS_FLAG);
            progress.setStyle(Paint.Style.STROKE);
            progress.setStrokeWidth(stroke);
            progress.setStrokeCap(Paint.Cap.ROUND);
            progress.setColor(light ? Color.rgb(199, 150, 73)
                    : Color.rgb(232, 200, 122));
            // Sweep is exactly proportional to elapsed 1..10s.
            canvas.drawArc(arc, -90f, step * 4.5f, false, progress);
            RINGS[light ? 1 : 0][step] = bmp;
            return bmp;
        }
    }
}
