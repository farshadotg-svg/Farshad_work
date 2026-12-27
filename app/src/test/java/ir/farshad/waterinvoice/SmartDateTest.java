package ir.farshad.waterinvoice;

/** v123 smart typed-date checks: all 12 months x 4 forms. */
public final class SmartDateTest {
    public static void main(String[] args) {
        String[] months = {"فروردین","اردیبهشت","خرداد","تیر","مرداد","شهریور",
                "مهر","آبان","آذر","دی","بهمن","اسفند"};
        int checks = 0;
        for (String m : months) {
            String a = WidgetStore.resolveDay("۲۸ " + m);
            String b = WidgetStore.resolveDay("28 " + m);
            String c = WidgetStore.resolveDay("۲۸" + m);
            String d = WidgetStore.resolveDay("28" + m);
            String e = WidgetStore.resolveDay("٢٨" + m);
            if (!a.equals(b) || !a.equals(c) || !a.equals(d) || !a.equals(e)) {
                throw new AssertionError(m + ": " + a + " " + b + " " + c + " " + d + " " + e);
            }
            checks += 5;
        }
        // Amounts/names must not be misread as dates (fall back to today).
        String today = WidgetStore.todayIso();
        if (!WidgetStore.resolveDay("4500000").equals(today)) throw new AssertionError("amount");
        if (!WidgetStore.resolveDay("حاتمی").equals(today)) throw new AssertionError("name");
        checks += 2;
        System.out.println("SmartDateTest: " + checks + " checks passed");
    }
}
