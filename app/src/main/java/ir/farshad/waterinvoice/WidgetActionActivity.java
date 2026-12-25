package ir.farshad.waterinvoice;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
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
        row.setPadding(0, WidgetUi.dp(this, 14), 0, 0);
        card.addView(row);

        TextView edit = icon("✎", Color.WHITE);
        TextView delete = icon("🗑", Color.rgb(255, 170, 180));
        row.addView(edit);
        row.addView(delete);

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

        WidgetUi.wrap(this, card);
    }

    private TextView icon(String glyph, int color) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextColor(color);
        t.setTextSize(18);
        t.setGravity(Gravity.CENTER);
        t.setBackground(WidgetUi.glass(this, Color.argb(120, 255, 255, 255), 20));
        int s = WidgetUi.dp(this, 40);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
        lp.setMarginStart(WidgetUi.dp(this, 8));
        lp.setMarginEnd(WidgetUi.dp(this, 8));
        t.setLayoutParams(lp);
        t.setClickable(true);
        return t;
    }
}
