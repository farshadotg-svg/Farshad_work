package ir.farshad.waterinvoice;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.graphics.Color;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** Edit/hide/delete over the card, opened from the hidden centre touch zone. */
public class WidgetActionActivity extends Activity {
    private static final String TAG = "FarshadWidget";

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        // singleInstance: a second service tap must not reuse the
        // previous service's dialog.
        setIntent(intent);
        recreate();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String id = getIntent().getStringExtra("serviceId");
        JSONObject item = id == null ? null : WidgetStore.find(this, id);
        if (item == null) {
            Log.w(TAG, "action dialog: service not found");
            finish();
            return;
        }

        // Compact glass card, exactly the approved model: customer
        // name, then uniform gold circles with a one-word label
        // under each, order (RTL): ویرایش، پنهان، حذف. (برگرد lives
        // on the card itself during the 10s pending window.)
        // Pending/expired rows never open this dialog (v119): an
        // expired one finalises, a counting one is locked.
        if (WidgetLogic.pendingExpired(item.optString("pendingAction"),
                item.optLong("pendingUntil", 0), System.currentTimeMillis())) {
            if (WidgetStore.finalizeExpiredPending(this)) WidgetStore.refresh(this);
            finish();
            return;
        }
        if (WidgetStore.isPending(item)) { finish(); return; }

        LinearLayout card = WidgetUi.card(this);
        TextView title = WidgetUi.title(this, item.optString("customer"));
        title.setTextSize(14.5f);
        card.addView(title);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = WidgetUi.dp(this, 14);
        card.addView(row, rowLp);

        LinearLayout edit = action(R.drawable.ic_widget_edit, "ویرایش");
        LinearLayout hide = action(R.drawable.ic_widget_hide, "پنهان");
        LinearLayout delete = action(R.drawable.ic_widget_delete, "حذف");
        row.addView(edit, columnLp());
        row.addView(hide, columnLp());
        row.addView(delete, columnLp());

        edit.setOnClickListener(v -> {
            Intent i = new Intent(this, WidgetFormActivity.class);
            i.putExtra("serviceId", id);
            startActivity(i);
            finish();
        });
        // Hide from the widget only: the app record stays exactly as
        // registered; nothing is queued to the ledger.
        hide.setOnClickListener(v -> {
            WidgetStore.startPending(this, id, "hide");
            finish();
        });
        delete.setOnClickListener(v -> {
            // Deferred: the ledger record is removed only after the
            // 10s undo window on the card runs out.
            WidgetStore.startPending(this, id, "delete");
            finish();
        });

        WidgetUi.wrap(this, card, 276);
    }

    private LinearLayout.LayoutParams columnLp() {
        return new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
    }

    /** Whole column (circle + label) is the tap target. */
    private LinearLayout action(int drawable, String label) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setClickable(true);
        col.setFocusable(true);
        col.setContentDescription(label);

        ImageView icon = new ImageView(this);
        icon.setImageResource(drawable);
        // Explicit gold tint: the vector stroke alone rendered grey
        // on Samsung when the white-glass disc washed it out.
        icon.setImageTintList(ColorStateList.valueOf(WidgetUi.GOLD));
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = WidgetUi.dp(this, 13);
        icon.setPadding(pad, pad, pad, pad);
        icon.setBackground(WidgetUi.goldCircle(this));
        int s = WidgetUi.dp(this, 52);
        col.addView(icon, new LinearLayout.LayoutParams(s, s));

        TextView t = new TextView(this);
        t.setText(label);
        // Preview label colour: warm white, not grey, not gold-on-gold.
        t.setTextColor(Color.rgb(245, 236, 215));
        t.setTextSize(12.5f);
        t.setMaxLines(1);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = WidgetUi.dp(this, 6);
        col.addView(t, lp);
        return col;
    }
}
