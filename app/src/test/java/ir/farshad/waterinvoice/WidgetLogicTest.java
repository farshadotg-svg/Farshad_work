package ir.farshad.waterinvoice;

/**
 * Regression checks for the pure widget arithmetic. No JUnit/Android
 * dependency: run on any JVM with
 *   javac WidgetLogic.java WidgetLogicTest.java
 *   java ir.farshad.waterinvoice.WidgetLogicTest
 * (also compiles under the Android unit-test source set as-is).
 * Exits non-zero on the first failed check.
 */
public final class WidgetLogicTest {
    private static int checks;

    private static void eq(long expected, long actual, String what) {
        checks++;
        if (expected != actual) {
            throw new AssertionError(what + ": expected " + expected
                    + " but got " + actual);
        }
    }

    private static void eq(String expected, String actual, String what) {
        checks++;
        if (!expected.equals(actual)) {
            throw new AssertionError(what + ": expected " + expected
                    + " but got " + actual);
        }
    }

    private static void near(float expected, float actual, String what) {
        checks++;
        if (Math.abs(expected - actual) > 0.001f) {
            throw new AssertionError(what + ": expected " + expected
                    + " but got " + actual);
        }
    }

    public static void main(String[] args) {
        // Timer number: 1 at start, +1 each second, 10 last, clamped.
        eq(1, WidgetLogic.pendingCount(0, 10000), "count at 0ms");
        eq(1, WidgetLogic.pendingCount(999, 10000), "count at 999ms");
        eq(2, WidgetLogic.pendingCount(1000, 10000), "count at 1s");
        eq(6, WidgetLogic.pendingCount(5000, 10000), "count at 5s");
        eq(10, WidgetLogic.pendingCount(9000, 10000), "count at 9s");
        eq(10, WidgetLogic.pendingCount(99999, 10000), "count clamped");
        eq(1, WidgetLogic.pendingCount(-500, 10000), "count negative");

        // Smooth ring fraction at 250ms steps.
        near(0f, WidgetLogic.pendingFraction(0, 10000), "ring at 0");
        near(0.025f, WidgetLogic.pendingFraction(250, 10000), "ring 250ms");
        near(0.5f, WidgetLogic.pendingFraction(5000, 10000), "ring half");
        near(1f, WidgetLogic.pendingFraction(10000, 10000), "ring full");
        near(1f, WidgetLogic.pendingFraction(20000, 10000), "ring clamped");

        // Repaint boundaries: aligned to start, strictly after now,
        // never past expiry, no drift after a late tick.
        // start=100000, until=110000 (10s window).
        eq(100250L, WidgetLogic.nextTickAt(100000, 100000, 250, 110000), "tick at start");
        eq(100250L, WidgetLogic.nextTickAt(100249, 100000, 250, 110000), "tick before boundary");
        eq(100500L, WidgetLogic.nextTickAt(100250, 100000, 250, 110000), "tick on boundary moves on");
        eq(101000L, WidgetLogic.nextTickAt(100100, 100000, 1000, 110000), "1s alarm boundary");
        eq(106000L, WidgetLogic.nextTickAt(105400, 100000, 1000, 110000), "late tick, no drift");
        eq(110000L, WidgetLogic.nextTickAt(109900, 100000, 250, 110000), "last tick capped at expiry");
        eq(110000L, WidgetLogic.nextTickAt(110000, 100000, 250, 110000), "tick at expiry");
        eq(110000L, WidgetLogic.nextTickAt(115000, 100000, 250, 110000), "tick after expiry");
        eq(110000L, WidgetLogic.nextTickAt(100000, 100000, 0, 110000), "zero step");
        eq(100250L, WidgetLogic.nextTickAt(99000, 100000, 250, 110000), "now before start");

        // Form summary example: حامد + 6,000,000, water cost 400,000.
        eq(5600000L, WidgetLogic.net(6000000L, 400000L), "net example");
        eq(1866667L, WidgetLogic.share(5600000L, 100.0 / 3), "share example");
        eq(0L, WidgetLogic.net(100000L, 400000L), "net never negative");
        eq(6000000L, WidgetLogic.net(6000000L, 0L), "net no cost");

        // Exact fractions (float 33.3333% must not give 999,999).
        eq(1000000L, WidgetLogic.share(3000000L, 33.3333), "exact third");
        eq(750000L, WidgetLogic.share(3000000L, 25.0), "exact quarter");
        eq(1500000L, WidgetLogic.share(3000000L, 50.0), "exact half");
        eq(300000L, WidgetLogic.share(3000000L, 10.0), "custom pct");

        // Digit normalisation for the amount field.
        eq("6000000", WidgetLogic.digitsOnly("6,000,000"), "separators");
        eq("6000000", WidgetLogic.digitsOnly("۶٬۰۰۰٬۰۰۰"), "persian digits");
        eq("123", WidgetLogic.digitsOnly("١٢٣"), "arabic-indic digits");
        eq("", WidgetLogic.digitsOnly(""), "empty");
        eq("", WidgetLogic.digitsOnly(null), "null");

        // Pending expiry (v119): deadline passed or missing = expired,
        // so برگرد after the window can never resurrect the row.
        eq(1, WidgetLogic.pendingExpired("hide", 10000, 10000) ? 1 : 0, "expired at deadline");
        eq(1, WidgetLogic.pendingExpired("delete", 10000, 15000) ? 1 : 0, "expired after deadline");
        eq(0, WidgetLogic.pendingExpired("hide", 10000, 9999) ? 1 : 0, "still counting");
        eq(1, WidgetLogic.pendingExpired("hide", 0, 5000) ? 1 : 0, "missing deadline expired");
        eq(0, WidgetLogic.pendingExpired("", 0, 5000) ? 1 : 0, "no action not expired");
        eq(0, WidgetLogic.pendingExpired(null, 0, 5000) ? 1 : 0, "null action not expired");

        // List height: content height, capped at available, 0 when empty.
        eq(0, WidgetLogic.listHeightDp(0, 54, 300), "empty list height");
        eq(216, WidgetLogic.listHeightDp(4, 54, 300), "list fits content");
        eq(162, WidgetLogic.listHeightDp(10, 54, 162), "list capped, scrolls");
        eq(54, WidgetLogic.listHeightDp(4, 54, 20), "list at least one row");
        eq(108, WidgetLogic.listHeightDp(2, 54, 0), "unknown available = content");

        // Relative day label (v126 item 3): derived from dateIso vs
        // today, so the same saved record relabels as days pass.
        // Anchor: 2026-12-30 = 9 Dey 1405.
        eq("پس‌فردا", WidgetLogic.relativeDayLabel("2027-01-01", "2026-12-30", "فردا"), "label +2");
        eq("فردا", WidgetLogic.relativeDayLabel("2026-12-31", "2026-12-30", ""), "label +1");
        eq("امروز", WidgetLogic.relativeDayLabel("2026-12-30", "2026-12-30", "فردا"), "label 0 (entered as فردا yesterday)");
        eq("دیروز", WidgetLogic.relativeDayLabel("2026-12-29", "2026-12-30", "امروز"), "label -1");
        eq("7 دی", WidgetLogic.relativeDayLabel("2026-12-28", "2026-12-30", ""), "label -2 jalali");
        eq("12 دی", WidgetLogic.relativeDayLabel("2027-01-02", "2026-12-30", ""), "label +3 jalali");
        // Month/year boundaries: 2026-03-21 = 1 Farvardin 1405.
        eq("امروز", WidgetLogic.relativeDayLabel("2026-03-21", "2026-03-21", ""), "nowruz today");
        eq("29 اسفند 1404", WidgetLogic.relativeDayLabel("2026-03-20", "2026-03-23", ""), "prev jalali year shown");
        eq("5 فروردین 1406", WidgetLogic.relativeDayLabel("2027-03-25", "2026-12-30", ""), "next jalali year shown");
        // Leap-year February and a 31-day month edge.
        eq("فردا", WidgetLogic.relativeDayLabel("2028-02-29", "2028-02-28", ""), "leap day +1");
        eq("دیروز", WidgetLogic.relativeDayLabel("2026-12-31", "2027-01-01", ""), "gregorian year edge -1");
        // Legacy/malformed dateIso: stored raw day, else امروز.
        eq("فردا", WidgetLogic.relativeDayLabel("", "2026-12-30", "فردا"), "legacy raw day");
        eq("امروز", WidgetLogic.relativeDayLabel(null, "2026-12-30", ""), "no date no day");
        eq("امروز", WidgetLogic.relativeDayLabel("garbage", "2026-12-30", null), "malformed date");

        // Gregorian -> Jalali anchors.
        eq(1405, WidgetLogic.gregorianToJalali(2026, 12, 30)[0], "jalali year anchor");
        eq(10, WidgetLogic.gregorianToJalali(2026, 12, 30)[1], "jalali month anchor (Dey)");
        eq(9, WidgetLogic.gregorianToJalali(2026, 12, 30)[2], "jalali day anchor");
        eq(1, WidgetLogic.gregorianToJalali(2026, 3, 21)[2], "nowruz 1405 day");
        eq(1404, WidgetLogic.gregorianToJalali(2026, 3, 20)[0], "last day of 1404");

        // Widget theme resolution (v126 item 4).
        eq(1, WidgetLogic.widgetIsLight("light", "dark") ? 1 : 0, "manual light wins");
        eq(0, WidgetLogic.widgetIsLight("dark", "light") ? 1 : 0, "manual dark wins");
        eq(1, WidgetLogic.widgetIsLight("app", "light") ? 1 : 0, "follow app light");
        eq(0, WidgetLogic.widgetIsLight("app", "dark") ? 1 : 0, "follow app dark");
        eq(0, WidgetLogic.widgetIsLight(null, null) ? 1 : 0, "default app, unknown app theme = dark");
        eq(0, WidgetLogic.widgetIsLight("bogus", "dark") ? 1 : 0, "bogus mode = follow app");
        eq("app", WidgetLogic.normalizeWidgetThemeMode(""), "empty mode = app");
        eq("light", WidgetLogic.normalizeWidgetThemeMode(" Light "), "mode trimmed/lowered");

        System.out.println("WidgetLogicTest: " + checks + " checks passed");
    }
}
