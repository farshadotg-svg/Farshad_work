package ir.farshad.waterinvoice;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONObject;

/** Edit/delete icons over the card, opened from the hidden centre touch zone. */
public class WidgetActionActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String id = getIntent().getStringExtra("serviceId");
        JSONObject item = id == null ? null : WidgetStore.find(this, id);
        if (item == null) { finish(); return; }

        LinearLayout card = WidgetUi.card(this);
        card.setGravity(Gravity.CENTER);
        card.addView(WidgetUi.title(this, item.optString("customer")));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, WidgetUi.dp(this, 10), 0, 0);
        card.addView(row);

        ImageView edit = icon(R.drawable.ic_widget_edit);
        ImageView delete = icon(R.drawable.ic_widget_delete);
        row.addView(edit);
        row.addView(delete);
        if (item.optBoolean("done")) {
            ImageView undo = icon(R.drawable.ic_widget_undo);
            undo.setContentDescription("برگرداندن تیک");
            row.addView(undo);
            undo.setOnClickListener(v -> {
                FarshadWidgetProvider.tick(this, item, false);
                finish();
            });
        }

        edit.setOnClickListener(v -> {
            Intent i = new Intent(this, WidgetFormActivity.class);
            i.putExtra("serviceId", id);
            startActivity(i);
            finish();
        });
        delete.setOnClickListener(v -> {
            if (item.optBoolean("done") && !item.optString("recordId").isEmpty()) {
                try {
                    JSONObject op = new JSONObject();
                    op.put("type", "remove");
                    op.put("recordId", item.optString("recordId"));
                    WidgetStore.queuePending(this, op);
                } catch (Exception ignored) {}
            }
            WidgetStore.remove(this, id);
            finish();
        });

        // Remove from the widget only: the app record stays exactly as
        // registered. This is the manual way a ticked service leaves
        // the widget; nothing is queued to the ledger.
        TextView removeFromWidget = WidgetUi.glassButton(
                this, "حذف از ویجت (در برنامه می‌ماند)", false);
        removeFromWidget.setTextColor(WidgetUi.GOLD);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = WidgetUi.dp(this, 12);
        card.addView(removeFromWidget, rlp);
        removeFromWidget.setOnClickListener(v -> {
            WidgetStore.remove(this, id);
            finish();
        });

        WidgetUi.wrap(this, card, 260);
    }

    private ImageView icon(int drawable) {
        ImageView t = new ImageView(this);
        t.setImageResource(drawable);
        t.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = WidgetUi.dp(this, 9);
        t.setPadding(pad, pad, pad, pad);
        // Glass circle like the approved preview: translucent, thin gold ring.
        t.setBackground(WidgetUi.glass(this, Color.argb(46, 255, 255, 255), 20));
        int s = WidgetUi.dp(this, 40);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        lp.setMarginStart(WidgetUi.dp(this, 8));
        lp.setMarginEnd(WidgetUi.dp(this, 8));
        t.setLayoutParams(lp);
        t.setClickable(true);
        return t;
    }
}
