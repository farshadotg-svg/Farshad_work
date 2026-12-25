package ir.farshad.waterinvoice;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small shared styling for widget dialogs: glass, thin gold border, compact. */
final class WidgetUi {
    static final int GOLD = Color.rgb(232, 200, 122);
    static final int GOLD_BORDER = Color.argb(140, 232, 200, 122);

    private WidgetUi() {}

    static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable glass(Activity a, int fill, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(a, radiusDp));
        g.setStroke(Math.max(1, dp(a, 1)), GOLD_BORDER);
        return g;
    }

    static LinearLayout card(Activity a) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(a, 14), dp(a, 12), dp(a, 14), dp(a, 12));
        card.setBackground(glass(a, Color.argb(242, 26, 20, 52), 22));
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        return card;
    }

    static TextView title(Activity a, String text) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(16);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    static TextView glassButton(Activity a, String text, boolean light) {
        TextView b = new TextView(a);
        b.setText(text);
        b.setTextColor(light ? Color.rgb(30, 24, 48) : Color.WHITE);
        b.setTextSize(14);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(a, 10), dp(a, 8), dp(a, 10), dp(a, 8));
        b.setBackground(glass(a, light ? Color.argb(225, 245, 240, 255)
                : Color.argb(120, 20, 16, 40), 18));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    static void wrap(Activity a, View card) { wrap(a, card, 320); }

    /** Compact dialog centred over the home screen, never full-width. */
    static void wrap(Activity a, View card, int maxWidthDp) {
        LinearLayout root = new LinearLayout(a);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(a, 18), dp(a, 18), dp(a, 18), dp(a, 18));
        root.setBackgroundColor(Color.argb(110, 5, 4, 16));
        int screenW = a.getResources().getDisplayMetrics().widthPixels;
        int w = Math.min(dp(a, maxWidthDp), screenW - dp(a, 36));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                w, ViewGroup.LayoutParams.WRAP_CONTENT);
        root.addView(card, lp);
        root.setOnClickListener(v -> a.finish());
        card.setOnClickListener(v -> {});
        a.setContentView(root);
    }
}
