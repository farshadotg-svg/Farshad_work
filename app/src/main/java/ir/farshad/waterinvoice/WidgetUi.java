package ir.farshad.waterinvoice;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Small shared styling for widget dialogs: glass, thin gold border, compact. */
final class WidgetUi {
    static final int GOLD = Color.rgb(232, 200, 122);
    static final int GOLD_BORDER = Color.argb(140, 232, 200, 122);
    /** Gold-tinted glass fill (never the old white-grey wash). */
    static final int GOLD_GLASS = Color.argb(84, 217, 181, 108);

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

    /** True oval (a rounded-rectangle radius read as a grey squircle). */
    static GradientDrawable goldCircle(Activity a) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(GOLD_GLASS);
        // Thin gold border, clearly gold (never grey).
        g.setStroke(Math.max(1, dp(a, 1)), Color.argb(215, 232, 200, 122));
        return g;
    }

    static LinearLayout card(Activity a) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(a, 16), dp(a, 14), dp(a, 16), dp(a, 14));
        card.setBackground(glass(a, Color.argb(242, 26, 20, 52), 22));
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        return card;
    }

    static TextView title(Activity a, String text) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(15);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /**
     * Gold glass button. light=true is the solid-gold primary (dark
     * text); light=false is gold-tinted glass with gold text. The old
     * near-white / near-black pair read as stock Android buttons.
     */
    static TextView glassButton(Activity a, String text, boolean light) {
        TextView b = new TextView(a);
        b.setText(text);
        b.setTextColor(light ? Color.rgb(42, 31, 8) : GOLD);
        b.setTextSize(14);
        if (light) b.setTypeface(null, android.graphics.Typeface.BOLD);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(a, 10), dp(a, 8), dp(a, 10), dp(a, 8));
        b.setBackground(glass(a, light ? Color.rgb(217, 181, 108) : GOLD_GLASS, 18));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    static void wrap(Activity a, View card) { wrap(a, card, 320); }

    /**
     * Compact dialog centred over the home screen, never full-width,
     * never stuck to the bottom. FrameLayout + explicit window
     * gravity: the old horizontal LinearLayout root relied on its
     * gravity alone, which Samsung placed at the bottom with a huge
     * empty area. The ScrollView keeps the taller form (with its
     * live summary) reachable when the keyboard shrinks the window;
     * fillViewport + centred card keep short dialogs centred.
     */
    static void wrap(Activity a, View card, int maxWidthDp) {
        Window window = a.getWindow();
        if (window != null) {
            WindowManager.LayoutParams attrs = window.getAttributes();
            attrs.gravity = Gravity.CENTER;
            attrs.width = WindowManager.LayoutParams.MATCH_PARENT;
            attrs.height = WindowManager.LayoutParams.MATCH_PARENT;
            attrs.dimAmount = 0f;
            window.setAttributes(attrs);
        }
        FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(Color.argb(110, 5, 4, 16));
        root.setOnClickListener(v -> a.finish());

        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        root.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout inner = new FrameLayout(a);
        int pad = dp(a, 16);
        inner.setPadding(pad, pad, pad, pad);
        inner.setOnClickListener(v -> a.finish());
        scroll.addView(inner, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        int screenW = a.getResources().getDisplayMetrics().widthPixels;
        int w = Math.min(dp(a, maxWidthDp), screenW - dp(a, 32));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                w, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        inner.addView(card, lp);
        card.setOnClickListener(v -> {});
        a.setContentView(root);
    }
}
