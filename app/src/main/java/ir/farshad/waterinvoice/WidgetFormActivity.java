package ir.farshad.waterinvoice;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.view.Window;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Locale;

/** Typing form opened from the widget + (add) or edit icon. All fields typed. */
public class WidgetFormActivity extends Activity {
    private EditText customer, price, day, description;
    private TextView sourceLabel;
    private int selectedSource = 0;
    // Exactly the app register-form options (index.html #source), so the
    // value lands in the record's source field and classification matches.
    static final String[] SOURCES = {"نیروگاه", "ملارد", "حامد", "حسین"};
    private String editId = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        editId = getIntent().getStringExtra("serviceId");
        if (editId == null) editId = "";
        JSONObject existing = editId.isEmpty() ? null : WidgetStore.find(this, editId);

        LinearLayout card = WidgetUi.card(this);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = WidgetUi.title(this, existing == null ? "افزودن سرویس" : "ویرایش سرویس");
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("×");
        close.setTextColor(WidgetUi.GOLD);
        close.setTextSize(20);
        close.setGravity(Gravity.CENTER);
        close.setBackground(WidgetUi.glass(this, Color.argb(120, 20, 16, 40), 14));
        int s = WidgetUi.dp(this, 28);
        head.addView(close, new LinearLayout.LayoutParams(s, s));
        close.setOnClickListener(v -> finish());
        card.addView(head);

        customer = field(card, "نام مشتری را وارد کنید", false);
        sourceField(card);
        price = field(card, "مبلغ را وارد کنید", true);
        // Price digits read left-to-right with thousand separators, but the
        // field itself aligns exactly like the others (start = right in RTL),
        // so the whole form has one clean edge.
        price.setTextDirection(View.TEXT_DIRECTION_LTR);
        day = field(card, "روز را بنویس، مثلاً امروز یا فردا", false);
        description = field(card, "توضیحات را بنویس", false);
        customer.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        price.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        day.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        description.setImeOptions(EditorInfo.IME_ACTION_DONE);

        price.addTextChangedListener(new TextWatcher() {
            private boolean busy;
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                if (busy) return;
                busy = true;
                String raw = e.toString();
                int cursor = price.getSelectionStart();
                String digits = digitsOnly(raw);
                if (digits.length() > 12) digits = digits.substring(0, 12);
                String out = digits.isEmpty() ? ""
                        : String.format(Locale.US, "%,d", Long.parseLong(digits));
                if (!out.equals(raw)) {
                    // Keep the cursor after the same number of digits it
                    // was after before reformatting (separators shift it).
                    int digitsBefore = digitsOnly(
                            raw.substring(0, Math.max(0, Math.min(cursor, raw.length()))))
                            .length();
                    price.setText(out);
                    int pos = 0, seen = 0;
                    while (pos < out.length() && seen < digitsBefore) {
                        if (Character.isDigit(out.charAt(pos))) seen++;
                        pos++;
                    }
                    price.setSelection(pos);
                }
                busy = false;
            }
        });

        if (existing != null) {
            customer.setText(existing.optString("customer"));
            selectSource(existing.optString("source"));
            long p = existing.optLong("price");
            price.setText(p > 0 ? String.format(Locale.US, "%,d", p) : "");
            day.setText(existing.optString("day"));
            description.setText(existing.optString("description"));
        }

        TextView save = WidgetUi.glassButton(this,
                existing == null ? "افزودن به ویجت" : "ذخیره ویرایش", true);
        // Gold button like the app primary actions.
        save.setBackground(WidgetUi.glass(this, Color.rgb(217, 181, 108), 18));
        save.setTextColor(Color.rgb(42, 31, 8));
        save.setTypeface(null, android.graphics.Typeface.BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = WidgetUi.dp(this, 12);
        card.addView(save, lp);
        save.setOnClickListener(v -> save(existing));

        WidgetUi.wrap(this, card);
    }

    private EditText field(LinearLayout card, String hint, boolean numeric) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(Color.argb(150, 255, 255, 255));
        e.setTextColor(Color.WHITE);
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        e.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG_RTL);
        e.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        e.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        e.setPadding(WidgetUi.dp(this, 14), 0, WidgetUi.dp(this, 14), 0);
        e.setBackground(WidgetUi.glass(this, Color.argb(38, 255, 255, 255), 14));
        if (numeric) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        // Fixed height: every field exactly the same, price included.
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, WidgetUi.dp(this, 44));
        lp.topMargin = WidgetUi.dp(this, 8);
        card.addView(e, lp);
        return e;
    }

    /**
     * Water-source dropdown styled exactly like the app's own dropdown
     * (.fs-select-trigger / .fs-select-menu in index.html): translucent
     * violet trigger with a gold chevron circle; menu is the app menu
     * gradient with a thin gold border, 5dp padding, 43dp options,
     * hairline dividers and the selected option in translucent gold
     * with pale-gold text. A native Spinner popup cannot match that.
     */
    private void sourceField(LinearLayout card) {
        LinearLayout trigger = new LinearLayout(this);
        trigger.setOrientation(LinearLayout.HORIZONTAL);
        trigger.setGravity(Gravity.CENTER_VERTICAL);
        trigger.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        trigger.setPadding(WidgetUi.dp(this, 14), 0, WidgetUi.dp(this, 10), 0);
        trigger.setBackground(WidgetUi.glass(this,
                Color.argb(173, 35, 26, 58), 14));
        trigger.setClickable(true);
        trigger.setFocusable(true);

        sourceLabel = new TextView(this);
        sourceLabel.setText(SOURCES[selectedSource]);
        sourceLabel.setTextColor(Color.rgb(242, 237, 255));
        sourceLabel.setTextSize(14);
        sourceLabel.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        trigger.addView(sourceLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        TextView chevron = new TextView(this);
        chevron.setText("\u2304");
        chevron.setTextColor(Color.rgb(244, 212, 143));
        chevron.setTextSize(13);
        chevron.setGravity(Gravity.CENTER);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(Math.max(1, WidgetUi.dp(this, 1)),
                Color.rgb(244, 212, 143));
        chevron.setBackground(ring);
        int cs = WidgetUi.dp(this, 22);
        trigger.addView(chevron, new LinearLayout.LayoutParams(cs, cs));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, WidgetUi.dp(this, 44));
        lp.topMargin = WidgetUi.dp(this, 8);
        card.addView(trigger, lp);
        trigger.setOnClickListener(v -> showSourceMenu());
    }

    private void showSourceMenu() {
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int pad = WidgetUi.dp(this, 5);
        menu.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.argb(230, 64, 50, 116),
                        Color.argb(240, 36, 30, 76),
                        Color.argb(245, 24, 20, 56)});
        bg.setCornerRadius(WidgetUi.dp(this, 13));
        bg.setStroke(Math.max(1, WidgetUi.dp(this, 1)),
                Color.argb(158, 217, 181, 108));
        menu.setBackground(bg);

        for (int i = 0; i < SOURCES.length; i++) {
            if (i > 0) {
                TextView divider = new TextView(this);
                divider.setBackgroundColor(Color.argb(20, 255, 255, 255));
                menu.addView(divider, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.max(1, WidgetUi.dp(this, 1))));
            }
            final int index = i;
            TextView option = new TextView(this);
            option.setText(SOURCES[i]);
            option.setTextSize(14);
            option.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            option.setPadding(WidgetUi.dp(this, 13), WidgetUi.dp(this, 10),
                    WidgetUi.dp(this, 13), WidgetUi.dp(this, 10));
            option.setMinHeight(WidgetUi.dp(this, 43));
            if (i == selectedSource) {
                option.setTextColor(Color.rgb(255, 227, 160));
                option.setBackground(WidgetUi.glass(this,
                        Color.argb(51, 217, 181, 108), 9));
            } else {
                option.setTextColor(Color.rgb(242, 245, 249));
            }
            option.setClickable(true);
            option.setOnClickListener(v -> {
                selectedSource = index;
                sourceLabel.setText(SOURCES[index]);
                dialog.dismiss();
            });
            menu.addView(option, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        dialog.setContentView(menu);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            int screenW = getResources().getDisplayMetrics().widthPixels;
            window.setLayout(Math.min(WidgetUi.dp(this, 292),
                    screenW - WidgetUi.dp(this, 36)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    private void selectSource(String value) {
        selectedSource = 0;
        for (int i = 0; i < SOURCES.length; i++) {
            if (SOURCES[i].equals(value)) { selectedSource = i; break; }
        }
        if (sourceLabel != null) sourceLabel.setText(SOURCES[selectedSource]);
    }

    /** English digits only; Persian and Arabic-Indic digits converted. */
    static String digitsOnly(String raw) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') sb.append(c);
            else if (c >= '\u06F0' && c <= '\u06F9') sb.append((char) ('0' + c - '\u06F0'));
            else if (c >= '\u0660' && c <= '\u0669') sb.append((char) ('0' + c - '\u0660'));
        }
        return sb.toString();
    }

    private void save(JSONObject existing) {
        String name = customer.getText().toString().trim();
        long amount = 0;
        try {
            amount = Long.parseLong(digitsOnly(price.getText().toString()));
        } catch (Exception ignored) {}
        if (name.isEmpty() || amount <= 0) {
            android.widget.Toast.makeText(this,
                    "نام مشتری و مبلغ را کامل کن", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        JSONObject item = existing != null ? existing : new JSONObject();
        try {
            if (existing == null) {
                item.put("id", "s" + System.currentTimeMillis());
                item.put("done", false);
                item.put("recordId", "");
                item.put("addedAt", System.currentTimeMillis());
            }
            item.put("customer", name);
            item.put("source", SOURCES[selectedSource]);
            item.put("price", amount);
            item.put("day", day.getText().toString().trim());
            item.put("dateIso", WidgetStore.resolveDay(day.getText().toString()));
            item.put("description", description.getText().toString().trim());
        } catch (Exception ignored) {}
        WidgetStore.upsert(this, item);
        // Editing a ticked service also updates its ledger record.
        if (item.optBoolean("done") && !item.optString("recordId").isEmpty()) {
            try {
                JSONObject op = new JSONObject();
                op.put("type", "add");
                op.put("recordId", item.optString("recordId"));
                op.put("customer", item.optString("customer"));
                op.put("source", item.optString("source"));
                op.put("price", item.optLong("price"));
                op.put("dateIso", item.optString("dateIso"));
                op.put("description", item.optString("description"));
                WidgetStore.queuePending(this, op);
            } catch (Exception ignored) {}
        }
        finish();
    }
}
