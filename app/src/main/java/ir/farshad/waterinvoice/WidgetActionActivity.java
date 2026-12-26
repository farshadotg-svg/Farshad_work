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

        // Model 1 uniform gold: icon circle + one-word label under it,
        // order (RTL): ویرایش، پنهان، برگرد، حذف.
        ImageView edit = icon(R.drawable.ic_widget_edit);
        ImageView hide = icon(R.drawable.ic_widget_hide);
        ImageView delete = icon(R.drawable.ic_widget_delete);
        row.addView(labeled(edit, "ویرایش"));
        row.addView(labeled(hide, "پنهان"));
        if (item.optBoolean("done")) {
            ImageView undo = icon(R.drawable.ic_widget_undo);
            undo.setContentDescription("برگرداندن تیک");
            row.addView(labeled(undo, "برگرد"));
            undo.setOnClickListener(v -> {
                FarshadWidgetProvider.tick(this, item, false);
                finish();
            });
        }
        row.addView(labeled(delete, "حذف"));

        edit.setOnClickListener(v -> {
            Intent i = new Intent(this, WidgetFormActivity.class);
            i.putExtra("serviceId", id);
            startActivity(i);
            finish();
        });
        // Hide from the widget only: the app record stays exactly as
        // registered; nothing is queued to the ledger.
        hide.setOnClickListener(v -> {
            WidgetStore.remove(this, id);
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

        WidgetUi.wrap(this, card, 300);
    }

    private LinearLayout labeled(ImageView icon, String label) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.addView(icon);
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(WidgetUi.GOLD);
        t.setTextSize(11);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = WidgetUi.dp(this, 4);
        col.addView(t, lp);
        return col;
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
