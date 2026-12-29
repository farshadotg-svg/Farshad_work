package ir.farshad.waterinvoice;

import android.app.Activity;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Color;
import android.util.Log;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Locale;

/** Typing form opened from the widget + (add) or edit icon. All fields typed. */
public class WidgetFormActivity extends Activity {
    private static final String TAG = "FarshadWidget";
    private EditText customer, price, day, description;
    private TextView sourceLabel;
    private LinearLayout sourceTrigger;
    private ImageView sourceChevron;
    private PopupWindow sourcePopup;
    private LinearLayout summaryBox;
    private TextView sumGross, sumCost, sumNet, sumShare;
    private int selectedSource = 0;
    // Locations managed in app settings (model 2 tags), pushed to the
    // widget via AndroidBridge.setWaterSources; defaults match the app.
    private String[] sources = WidgetStore.DEFAULT_SOURCES.clone();
    private String editId = "";
    private boolean saving = false;
    /** Day text as shown when the edit form opened (the derived
     *  relative label, v126 item 3). Saving with this text untouched
     *  keeps the stored intended dateIso exactly. */
    private String initialDayText = "";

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
        sources = WidgetStore.sources(this);
        editId = getIntent().getStringExtra("serviceId");
        if (editId == null) editId = "";
        JSONObject existing = editId.isEmpty() ? null : WidgetStore.find(this, editId);
        if (!editId.isEmpty() && (existing == null || WidgetStore.isPending(existing))) {
            // Never silently turn a stale edit into a duplicate add.
            Log.w(TAG, "form: edit service gone/pending, closing");
            android.widget.Toast.makeText(this,
                    "این سرویس دیگر در ویجت نیست", android.widget.Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        if (sources.length == 0) sources = WidgetStore.DEFAULT_SOURCES.clone();

        LinearLayout card = WidgetUi.card(this);
        // Model 1 glass (v122, style only): dark-purple gradient
        // #241B3D -> #171126 with a thin gold frame.
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(36, 27, 61), Color.rgb(23, 17, 38)});
        cardBg.setCornerRadius(WidgetUi.dp(this, 22));
        cardBg.setStroke(Math.max(1, WidgetUi.dp(this, 1)),
                Color.argb(170, 232, 200, 122));
        card.setBackground(cardBg);
        // v123 compact: shorter window (Feri: too tall), style unchanged.
        card.setPadding(WidgetUi.dp(this, 14), WidgetUi.dp(this, 10),
                WidgetUi.dp(this, 14), WidgetUi.dp(this, 10));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = WidgetUi.title(this, existing == null ? "افزودن سرویس" : "ویرایش سرویس");
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // Drawn × (vector), optically centred in its circle; the text
        // glyph sat off-centre and looked crude.
        ImageView close = new ImageView(this);
        close.setImageResource(R.drawable.ic_widget_close);
        close.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int cpad = WidgetUi.dp(this, 8);
        close.setPadding(cpad, cpad, cpad, cpad);
        close.setBackground(WidgetUi.goldCircle(this));
        close.setClickable(true);
        int s = WidgetUi.dp(this, 28);
        head.addView(close, new LinearLayout.LayoutParams(s, s));
        close.setOnClickListener(v -> finish());
        card.addView(head);

        label(card, "نام مشتری");
        customer = field(card, "نام مشتری را وارد کنید", false);
        label(card, "محل آب‌گیری");
        sourceField(card);
        label(card, "مبلغ");
        price = field(card, "مبلغ را وارد کنید", true);
        // Price digits read left-to-right with thousand separators, but the
        // field itself aligns exactly like the others (start = right in RTL),
        // so the whole form has one clean edge.
        price.setTextDirection(View.TEXT_DIRECTION_LTR);
        label(card, "روز");
        day = field(card, "روز را بنویس، مثلاً امروز یا فردا", false);
        label(card, "توضیحات");
        description = field(card, "توضیحات را بنویس", false);
        // Amount lines at the BOTTOM of the form, directly above
        // the افزودن به ویجت button, live (v119; they sat mid-form
        // under the amount field before).
        summaryField(card);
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
                updateSummary();
            }
        });

        if (existing != null) {
            customer.setText(existing.optString("customer"));
            selectSource(existing.optString("source"));
            long p = existing.has("gross") ? existing.optLong("gross")
                    : existing.optLong("price") + existing.optLong("waterCost");
            price.setText(p > 0 ? String.format(Locale.US, "%,d", p) : "");
            // Show the derived label for the saved date (v126 item 3),
            // not the stale typed text: a service entered as «فردا»
            // reads «امروز» here once that day has arrived.
            initialDayText = WidgetStore.dayLabel(existing);
            day.setText(initialDayText);
            description.setText(existing.optString("description"));
        }
        updateSummary();

        TextView save = WidgetUi.glassButton(this,
                existing == null ? "افزودن به ویجت" : "ذخیره ویرایش", true);
        // Gold button like the app primary actions.
        save.setBackground(WidgetUi.glass(this, Color.rgb(242, 201, 76), 13));
        save.setTextColor(Color.rgb(42, 31, 8));
        save.setTypeface(null, android.graphics.Typeface.BOLD);
        // Save (solid gold) + cancel (outlined), model 1 glass.
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, WidgetUi.dp(this, 42));
        blp.topMargin = WidgetUi.dp(this, 7);
        card.addView(buttons, blp);
        buttons.addView(save, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 2f));
        save.setOnClickListener(v -> save(existing));
        TextView cancel = WidgetUi.glassButton(this, "انصراف", false);
        cancel.setBackground(WidgetUi.glass(this, Color.TRANSPARENT, 13));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        clp.setMarginStart(WidgetUi.dp(this, 8));
        buttons.addView(cancel, clp);
        cancel.setOnClickListener(v -> finish());

        // Compact glass card like the app/preview (330dp), not a
        // big flat sheet.
        WidgetUi.wrap(this, card, 330);
    }

    /** Small gold label above a field (model 1 glass, v122). */
    private void label(LinearLayout card, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(11.5f);
        t.setTextColor(Color.rgb(216, 201, 154));
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = WidgetUi.dp(this, 5);
        lp.setMarginStart(WidgetUi.dp(this, 4));
        card.addView(t, lp);
    }

    private EditText field(LinearLayout card, String hint, boolean numeric) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(Color.argb(170, 169, 154, 114));
        // v124: typed text gold, exactly as approved preview.
        e.setTextColor(Color.rgb(242, 201, 76));
        e.setTypeface(null, android.graphics.Typeface.BOLD);
        e.setTextSize(13.5f);
        e.setSingleLine(true);
        e.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        e.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG_RTL);
        e.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        e.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        e.setPadding(WidgetUi.dp(this, 14), 0, WidgetUi.dp(this, 14), 0);
        e.setBackground(WidgetUi.glass(this, Color.argb(13, 255, 255, 255), 13));
        if (numeric) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        // Fixed height: every field exactly the same, price included.
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, WidgetUi.dp(this, 36));
        lp.topMargin = WidgetUi.dp(this, 3);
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
        sourceTrigger = trigger;
        trigger.setOrientation(LinearLayout.HORIZONTAL);
        trigger.setGravity(Gravity.CENTER_VERTICAL);
        trigger.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        trigger.setPadding(WidgetUi.dp(this, 14), 0, WidgetUi.dp(this, 10), 0);
        GradientDrawable trigBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.argb(13, 255, 255, 255),
                        Color.argb(13, 255, 255, 255)});
        trigBg.setCornerRadius(WidgetUi.dp(this, 13));
        trigBg.setStroke(Math.max(1, WidgetUi.dp(this, 1)),
                Color.argb(128, 212, 175, 55));
        trigger.setBackground(trigBg);
        trigger.setClickable(true);
        trigger.setFocusable(true);

        sourceLabel = new TextView(this);
        sourceLabel.setText(sources[selectedSource]);
        sourceLabel.setTextColor(Color.rgb(242, 201, 76));
        sourceLabel.setTypeface(null, android.graphics.Typeface.BOLD);
        sourceLabel.setTextSize(13.5f);
        sourceLabel.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        trigger.addView(sourceLabel, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // Drawn chevron (vector, same path as the app .v50-chev),
        // centred in the gold ring; the ⌄ glyph sat low and crude.
        ImageView chevron = new ImageView(this);
        sourceChevron = chevron;
        chevron.setImageResource(R.drawable.ic_widget_chevron);
        chevron.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int vpad = WidgetUi.dp(this, 6);
        chevron.setPadding(vpad, vpad, vpad, vpad);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(Math.max(1, WidgetUi.dp(this, 1)),
                Color.argb(179, 212, 175, 55));
        chevron.setBackground(ring);
        int cs = WidgetUi.dp(this, 22);
        trigger.addView(chevron, new LinearLayout.LayoutParams(cs, cs));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, WidgetUi.dp(this, 36));
        lp.topMargin = WidgetUi.dp(this, 3);
        card.addView(trigger, lp);
        trigger.setOnClickListener(v -> showSourceMenu());
    }

    /**
     * Anchored dropdown, like the app's own: the menu drops from the
     * trigger at the trigger's exact width (the old centred Dialog
     * covered the notes, hid the chevron and read as a stock popup).
     * The chevron stays visible and rotates up while open. Rows are
     * a fixed compact 40dp; the selected row is clear gold glass
     * with a check; the water cost is its own tidy RTL column on
     * the same row (name right, "هزینه آب" + LTR amount left), so
     * bidi never throws the number to the wrong side.
     */
    private void showSourceMenu() {
        if (sources.length == 0) {
            Log.w(TAG, "form: no water sources to show");
            return;
        }
        if (sourcePopup != null && sourcePopup.isShowing()) {
            sourcePopup.dismiss();
            return;
        }
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int pad = WidgetUi.dp(this, 5);
        menu.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        // v124: menu in same dark-purple/gold family as form.
        bg.setColor(Color.rgb(29, 23, 48));
        bg.setCornerRadius(WidgetUi.dp(this, 15));
        bg.setStroke(Math.max(1, WidgetUi.dp(this, 1)),
                Color.argb(140, 212, 175, 55));
        menu.setBackground(bg);

        for (int i = 0; i < sources.length; i++) {
            if (i > 0) {
                View divider = new View(this);
                divider.setBackgroundColor(Color.argb(64, 212, 175, 55));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.max(1, WidgetUi.dp(this, 1)));
                dlp.setMarginStart(WidgetUi.dp(this, 12));
                dlp.setMarginEnd(WidgetUi.dp(this, 12));
                menu.addView(divider, dlp);
            }
            final int index = i;
            boolean selected = i == selectedSource;
            long cost = WidgetStore.costForSource(this, sources[i]);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(WidgetUi.dp(this, 10), 0, WidgetUi.dp(this, 12), 0);
            row.setClickable(true);
            row.setFocusable(true);
            if (selected) {
                row.setBackground(WidgetUi.glass(this,
                        Color.argb(41, 212, 175, 55), 11));
            }

            TextView check = new TextView(this);
            check.setText(selected ? "✓" : "");
            check.setTextColor(WidgetUi.GOLD);
            check.setTextSize(13);
            check.setTypeface(null, android.graphics.Typeface.BOLD);
            check.setGravity(Gravity.CENTER);
            row.addView(check, new LinearLayout.LayoutParams(
                    WidgetUi.dp(this, 20), ViewGroup.LayoutParams.MATCH_PARENT));

            TextView name = new TextView(this);
            name.setText(sources[i]);
            name.setTextSize(14);
            name.setMaxLines(1);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            name.setTextColor(selected
                    ? Color.rgb(242, 201, 76) : Color.rgb(243, 233, 200));
            if (selected) name.setTypeface(null, android.graphics.Typeface.BOLD);
            row.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

            if (cost > 0) {
                TextView costLabel = new TextView(this);
                costLabel.setText("هزینه آب");
                costLabel.setTextSize(11);
                costLabel.setTextColor(Color.rgb(216, 201, 154));
                costLabel.setGravity(Gravity.CENTER_VERTICAL);
                row.addView(costLabel, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

                TextView costValue = new TextView(this);
                costValue.setText(WidgetStore.en(cost));
                costValue.setTextDirection(View.TEXT_DIRECTION_LTR);
                costValue.setTextSize(12);
                costValue.setTextColor(Color.rgb(242, 201, 76));
                costValue.setTypeface(null, android.graphics.Typeface.BOLD);
                // Fixed-width, right-aligned amount column: every
                // row's number lines up on the same edge.
                costValue.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        WidgetUi.dp(this, 72), ViewGroup.LayoutParams.MATCH_PARENT);
                clp.setMarginStart(WidgetUi.dp(this, 6));
                row.addView(costValue, clp);
            }

            row.setOnClickListener(v -> {
                selectedSource = index;
                sourceLabel.setText(sources[index]);
                if (sourcePopup != null) sourcePopup.dismiss();
                updateSummary();
            });
            menu.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, WidgetUi.dp(this, 40)));
        }

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(menu, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        int rowH = WidgetUi.dp(this, 40);
        int contentH = pad * 2 + sources.length * rowH
                + Math.max(0, sources.length - 1);
        int maxH = pad * 2 + 5 * rowH + 4;
        int width = sourceTrigger.getWidth() > 0
                ? sourceTrigger.getWidth()
                : Math.min(WidgetUi.dp(this, 292),
                        getResources().getDisplayMetrics().widthPixels
                                - WidgetUi.dp(this, 64));
        sourcePopup = new PopupWindow(scroll, width,
                Math.min(contentH, maxH), true);
        sourcePopup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        sourcePopup.setOutsideTouchable(true);
        sourcePopup.setElevation(WidgetUi.dp(this, 12));
        sourcePopup.setOnDismissListener(() -> {
            if (sourceChevron != null) sourceChevron.setRotation(0f);
        });
        if (sourceChevron != null) sourceChevron.setRotation(180f);
        sourcePopup.showAsDropDown(sourceTrigger, 0, WidgetUi.dp(this, 4));
    }

    /**
     * Live money lines at the bottom of the form, above the save
     * button (e.g. حامد + 6,000,000):
     *   مبلغ کل 6,000,000 / هزینه آب -400,000 /
     *   مبلغ ثبت در دفتر 5,600,000 / سهم تو 1,866,667
     * Updated on every amount or source change; always visible.
     */
    private void summaryField(LinearLayout card) {
        summaryBox = new LinearLayout(this);
        summaryBox.setOrientation(LinearLayout.VERTICAL);
        summaryBox.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        summaryBox.setPadding(WidgetUi.dp(this, 13), WidgetUi.dp(this, 8),
                WidgetUi.dp(this, 13), WidgetUi.dp(this, 8));
        // v124: gold-glass gradient summary, approved preview.
        GradientDrawable sumBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.argb(36, 212, 175, 55),
                        Color.argb(10, 255, 255, 255)});
        sumBg.setCornerRadius(WidgetUi.dp(this, 15));
        sumBg.setStroke(Math.max(1, WidgetUi.dp(this, 1)),
                Color.argb(166, 212, 175, 55));
        summaryBox.setBackground(sumBg);
        // Always visible at the form bottom (v119), zeros until an
        // amount is typed, updating live on amount/source change.

        sumGross = summaryRow("مبلغ کل", Color.WHITE, true, 12.5f);
        sumCost = summaryRow("هزینه آب", Color.rgb(255, 157, 157), true, 12.5f);
        View divider = new View(this);
        divider.setBackgroundColor(Color.argb(102, 212, 175, 55));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, WidgetUi.dp(this, 1)));
        dlp.topMargin = WidgetUi.dp(this, 2);
        dlp.bottomMargin = WidgetUi.dp(this, 2);
        summaryBox.addView(divider, dlp);
        sumNet = summaryRow("مبلغ ثبت در دفتر", Color.rgb(242, 201, 76), true, 13f);
        sumShare = summaryRow("سهم تو", Color.rgb(242, 201, 76), true, 15f);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = WidgetUi.dp(this, 5);
        card.addView(summaryBox, lp);
    }

    private TextView summaryRow(String label, int valueColor, boolean bold, float valueSize) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView name = new TextView(this);
        name.setText(label);
        name.setTextSize(12.5f);
        name.setTextColor(Color.rgb(232, 220, 184));
        name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        row.addView(name, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        TextView value = new TextView(this);
        value.setTextDirection(View.TEXT_DIRECTION_LTR);
        value.setTextSize(valueSize);
        value.setTextColor(valueColor);
        if (bold) value.setTypeface(null, android.graphics.Typeface.BOLD);
        value.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        row.addView(value, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        summaryBox.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, WidgetUi.dp(this, 17)));
        return value;
    }

    private void updateSummary() {
        if (summaryBox == null || price == null) return;
        long gross = 0;
        String digits = digitsOnly(price.getText().toString());
        if (!digits.isEmpty()) {
            try { gross = Long.parseLong(digits); }
            catch (NumberFormatException e) {
                Log.w(TAG, "form: amount parse failed", e);
            }
        }
        long cost = sources.length > 0
                ? WidgetStore.costForSource(this, sources[selectedSource]) : 0;
        long net = WidgetLogic.net(gross, cost);
        sumGross.setText(WidgetStore.en(gross));
        sumCost.setText(cost > 0 && gross > 0 ? "-" + WidgetStore.en(cost) : "0");
        sumNet.setText(WidgetStore.en(net));
        sumShare.setText(WidgetStore.en(WidgetStore.shareOf(this, net)));
        summaryBox.setVisibility(View.VISIBLE);
    }

    private void selectSource(String value) {
        // Editing a service whose location was since deleted: keep its
        // own value in the list instead of silently switching it.
        if (value != null && !value.trim().isEmpty()) {
            boolean found = false;
            for (String v : sources) if (v.equals(value)) { found = true; break; }
            if (!found) {
                String[] grown = new String[sources.length + 1];
                grown[0] = value;
                System.arraycopy(sources, 0, grown, 1, sources.length);
                sources = grown;
            }
        }
        selectedSource = 0;
        for (int i = 0; i < sources.length; i++) {
            if (sources[i].equals(value)) { selectedSource = i; break; }
        }
        if (sourceLabel != null) sourceLabel.setText(sources[selectedSource]);
        updateSummary();
    }

    /** English digits only; Persian and Arabic-Indic digits converted. */
    static String digitsOnly(String raw) {
        return WidgetLogic.digitsOnly(raw);
    }

    @Override
    protected void onDestroy() {
        if (sourcePopup != null && sourcePopup.isShowing()) {
            sourcePopup.dismiss();
        }
        super.onDestroy();
    }

    private void save(JSONObject existing) {
        if (saving) return; // double-tap must not create a duplicate
        saving = true;
        String name = customer.getText().toString().trim();
        long amount = 0;
        try {
            amount = Long.parseLong(digitsOnly(price.getText().toString()));
        } catch (Exception ignored) {}
        if (name.isEmpty() || amount <= 0) {
            Log.w(TAG, "form: save blocked, name or amount missing");
            android.widget.Toast.makeText(this,
                    "نام مشتری و مبلغ را کامل کن", android.widget.Toast.LENGTH_SHORT).show();
            saving = false;
            return;
        }
        // Re-read at save time: the row may have been hidden/deleted
        // (or started its undo countdown) while this form was open.
        JSONObject current = existing == null ? null
                : WidgetStore.find(this, existing.optString("id"));
        if (existing != null && (current == null || WidgetStore.isPending(current))) {
            android.widget.Toast.makeText(this,
                    "این سرویس دیگر در ویجت نیست", android.widget.Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        JSONObject item = current != null ? current : new JSONObject();
        try {
            if (existing == null) {
                item.put("id", "s" + java.util.UUID.randomUUID().toString());
                item.put("done", false);
                item.put("recordId", "");
                item.put("addedAt", System.currentTimeMillis());
            }
            item.put("customer", name);
            item.put("source", sources[selectedSource]);
            // Typed amount is gross; price becomes net of the source's
            // water cost (model 1). applyWaterCost derives from gross,
            // so editing/re-saving never deducts twice.
            item.put("gross", amount);
            item.put("price", amount);
            WidgetStore.applyWaterCost(this, item);
            String dayText = day.getText().toString().trim();
            // Editing only the amount must not re-resolve a relative
            // day ("فردا"/weekday) against today and move the record.
            // Untouched = the derived label shown on open (v126) or
            // the originally typed text; either keeps dateIso as the
            // intended actual date.
            boolean dayUnchanged = current != null
                    && (dayText.equals(initialDayText)
                        || dayText.equals(current.optString("day").trim()))
                    && !current.optString("dateIso").isEmpty();
            item.put("day", dayText);
            if (!dayUnchanged) item.put("dateIso", WidgetStore.resolveDay(dayText));
            item.put("description", description.getText().toString().trim());
        } catch (Exception e) {
            Log.e(TAG, "form: building service failed", e);
        }
        WidgetStore.upsert(this, item);
        // Editing a ticked service also updates its ledger record.
        if (item.optBoolean("done") && !item.optString("recordId").isEmpty()) {
            try {
                JSONObject op = new JSONObject();
                op.put("type", "add");
                op.put("recordId", item.optString("recordId"));
                op.put("customer", item.optString("customer"));
                op.put("source", item.optString("source"));
                op.put("price", item.optLong("price")); // net
                op.put("gross", item.optLong("gross", item.optLong("price")));
                op.put("waterCost", item.optLong("waterCost"));
                op.put("dateIso", item.optString("dateIso"));
                op.put("description", item.optString("description"));
                WidgetStore.queuePending(this, op);
            } catch (Exception e) {
                Log.e(TAG, "form: queueing ledger update failed", e);
            }
        }
        finish();
    }
}
