package ir.farshad.waterinvoice;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Locale;

/** Typing form opened from the widget + (add) or edit icon. All fields typed. */
public class WidgetFormActivity extends Activity {
    private EditText customer, source, price, day, description;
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
        source = field(card, "محل آب‌گیری را بنویس", false);
        price = field(card, "مبلغ را وارد کنید", true);
        price.setTextDirection(View.TEXT_DIRECTION_LTR);
        price.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        day = field(card, "روز را بنویس، مثلاً امروز یا فردا", false);
        description = field(card, "توضیحات را بنویس", false);

        price.addTextChangedListener(new TextWatcher() {
            private boolean busy;
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                if (busy) return;
                busy = true;
                String digits = e.toString().replaceAll("[^0-9]", "");
                String out = digits.isEmpty() ? ""
                        : String.format(Locale.US, "%,d", Long.parseLong(digits));
                if (!out.equals(e.toString())) {
                    price.setText(out);
                    price.setSelection(out.length());
                }
                busy = false;
            }
        });

        if (existing != null) {
            customer.setText(existing.optString("customer"));
            source.setText(existing.optString("source"));
            long p = existing.optLong("price");
            price.setText(p > 0 ? String.format(Locale.US, "%,d", p) : "");
            day.setText(existing.optString("day"));
            description.setText(existing.optString("description"));
        }

        TextView save = WidgetUi.glassButton(this,
                existing == null ? "افزودن به ویجت" : "ذخیره ویرایش", true);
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
        e.setTextDirection(View.TEXT_DIRECTION_RTL);
        e.setPadding(WidgetUi.dp(this, 12), WidgetUi.dp(this, 9),
                WidgetUi.dp(this, 12), WidgetUi.dp(this, 9));
        e.setBackground(WidgetUi.glass(this, Color.argb(90, 255, 255, 255), 14));
        if (numeric) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = WidgetUi.dp(this, 9);
        card.addView(e, lp);
        return e;
    }

    private void save(JSONObject existing) {
        String name = customer.getText().toString().trim();
        long amount = 0;
        try {
            amount = Long.parseLong(price.getText().toString().replaceAll("[^0-9]", ""));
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
            }
            item.put("customer", name);
            item.put("source", source.getText().toString().trim());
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
