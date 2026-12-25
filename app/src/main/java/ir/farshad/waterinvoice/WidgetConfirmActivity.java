package ir.farshad.waterinvoice;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** Un-tick confirmation. Shown only for un-ticking, never for ticking. */
public class WidgetConfirmActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String id = getIntent().getStringExtra("serviceId");
        JSONObject item = id == null ? null : WidgetStore.find(this, id);
        if (item == null) { finish(); return; }

        LinearLayout card = WidgetUi.card(this);
        card.addView(WidgetUi.title(this, "تیک این سرویس برداشته شود؟"));

        TextView sub = new TextView(this);
        sub.setText("«" + item.optString("customer") + "» از کارکرد امروز کم می‌شود.");
        sub.setTextColor(Color.argb(200, 255, 255, 255));
        sub.setTextSize(13);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, WidgetUi.dp(this, 8), 0, 0);
        card.addView(sub);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = WidgetUi.dp(this, 14);
        card.addView(row, rowLp);

        TextView yes = WidgetUi.glassButton(this, "بله", true);
        TextView no = WidgetUi.glassButton(this, "نه", false);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                WidgetUi.dp(this, 112), WidgetUi.dp(this, 36));
        blp.setMarginStart(WidgetUi.dp(this, 6));
        blp.setMarginEnd(WidgetUi.dp(this, 6));
        row.addView(yes, blp);
        row.addView(no, new LinearLayout.LayoutParams(blp));

        yes.setOnClickListener(v -> {
            FarshadWidgetProvider.tick(this, item, false);
            finish();
        });
        no.setOnClickListener(v -> finish());

        WidgetUi.wrap(this, card);
    }
}
