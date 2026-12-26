package ir.farshad.waterinvoice;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** Un-tick confirmation. Shown only for un-ticking, never for ticking. */
public class WidgetConfirmActivity extends Activity {
    private static final String TAG = "FarshadWidget";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String id = getIntent().getStringExtra("serviceId");
        JSONObject item = id == null ? null : WidgetStore.find(this, id);
        if (item == null) {
            Log.w(TAG, "confirm dialog: service not found");
            finish();
            return;
        }

        // Compact glass card centred by WidgetUi.wrap (the old root
        // sat at the bottom of the screen on Samsung).
        LinearLayout card = WidgetUi.card(this);
        card.addView(WidgetUi.title(this, "تیک این سرویس برداشته شود؟"));

        TextView sub = new TextView(this);
        sub.setText("«" + item.optString("customer") + "» از کارکرد امروز کم می‌شود.");
        sub.setTextColor(Color.argb(210, 232, 226, 255));
        sub.setTextSize(13);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, WidgetUi.dp(this, 8), 0, 0);
        card.addView(sub);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = WidgetUi.dp(this, 14);
        card.addView(row, rowLp);

        // Gold pair: solid gold بله (right, RTL first), gold glass نه.
        TextView yes = WidgetUi.glassButton(this, "بله", true);
        TextView no = WidgetUi.glassButton(this, "نه", false);
        LinearLayout.LayoutParams yesLp = new LinearLayout.LayoutParams(
                0, WidgetUi.dp(this, 40), 1f);
        yesLp.setMarginEnd(WidgetUi.dp(this, 6));
        LinearLayout.LayoutParams noLp = new LinearLayout.LayoutParams(
                0, WidgetUi.dp(this, 40), 1f);
        noLp.setMarginStart(WidgetUi.dp(this, 6));
        row.addView(yes, yesLp);
        row.addView(no, noLp);

        yes.setOnClickListener(v -> {
            FarshadWidgetProvider.tick(this, item, false);
            finish();
        });
        no.setOnClickListener(v -> finish());

        WidgetUi.wrap(this, card, 288);
    }
}
