package ir.farshad.waterinvoice;

/**
 * Pure widget arithmetic (no Android types), so the countdown, water
 * cost and share rules can be regression-tested on a plain JVM
 * (see app/src/test/.../WidgetLogicTest.java).
 */
final class WidgetLogic {
    private WidgetLogic() {}

    /** Seconds shown in the timer circle: 1 at start, +1 each second, 10 last. */
    static int pendingCount(long elapsedMs, long totalMs) {
        if (totalMs <= 0) return 1;
        int max = (int) Math.max(1, totalMs / 1000L);
        int count = (int) (Math.max(0, elapsedMs) / 1000L) + 1;
        return Math.max(1, Math.min(max, count));
    }

    /**
     * Next repaint boundary strictly after {@code now}, aligned to the
     * pending start (start + k*step) and never past expiry. Boundaries
     * are derived from the stored start, not "now + step", so a late
     * tick cannot drift the chain and the painted count stays exact.
     * Returns {@code until} when the window is already over.
     */
    static long nextTickAt(long now, long start, long stepMs, long until) {
        if (stepMs <= 0 || now >= until) return until;
        long elapsed = Math.max(0L, now - start);
        long boundary = start + (elapsed / stepMs + 1L) * stepMs;
        return Math.min(boundary, until);
    }

    /** Elapsed fraction of the undo window, 0..1, for the smooth ring. */
    static float pendingFraction(long elapsedMs, long totalMs) {
        if (totalMs <= 0) return 0f;
        float f = (float) Math.max(0, elapsedMs) / (float) totalMs;
        return Math.max(0f, Math.min(1f, f));
    }

    /**
     * A pending row is expired once its window ends. A stored action
     * with a missing/zero deadline is also expired: it can never be
     * counting (isPending needs a future deadline), so leaving it
     * would strand the row in limbo forever (v119).
     */
    static boolean pendingExpired(String action, long until, long now) {
        return action != null && !action.isEmpty() && (until <= 0 || now >= until);
    }

    /**
     * Height (dp) for the scrollable row list: exactly the rows'
     * height (counter sits directly under the last card, no empty
     * bottom half), capped at the space the widget actually has so
     * extra rows scroll inside instead of pushing the counter out.
     * Zero rows -> 0 (the empty view shows instead).
     */
    static int listHeightDp(int rows, int rowDp, int availableDp) {
        if (rows <= 0 || rowDp <= 0) return 0;
        int content = rows * rowDp;
        if (availableDp <= 0) return content;
        return Math.max(rowDp, Math.min(content, availableDp));
    }

    /** Net (registered) amount after the water cost, never negative. */
    static long net(long gross, long waterCost) {
        return Math.max(0, gross - Math.max(0, waterCost));
    }

    /**
     * Share of an amount. Exact thirds/quarters/halves divide exactly:
     * 33.3333% stored as float made 3,000,000/3 show 999,999.
     */
    static long share(long amount, double pct) {
        if (Math.abs(pct - 100.0 / 3) < 0.01) return Math.round(amount / 3.0);
        if (Math.abs(pct - 25.0) < 0.01) return Math.round(amount / 4.0);
        if (Math.abs(pct - 50.0) < 0.01) return Math.round(amount / 2.0);
        return Math.round(amount * pct / 100.0);
    }

    // ---- Relative day label (v126 item 3) ----
    // The label is DERIVED from the saved intended date (dateIso,
    // Gregorian yyyy-MM-dd) against the current day on every repaint,
    // never stored: a service entered for «فردا» reads «امروز» when
    // that day arrives, then «دیروز», then its Jalali date. The saved
    // record itself is never rewritten by the passage of time.

    private static final String[] JALALI_MONTHS = {
            "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
            "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"};

    /** Parse yyyy-MM-dd into {y,m,d}, or null when malformed. */
    static int[] parseIso(String iso) {
        if (iso == null) return null;
        String s = iso.trim();
        if (s.length() != 10 || s.charAt(4) != '-' || s.charAt(7) != '-') return null;
        try {
            int y = Integer.parseInt(s.substring(0, 4));
            int m = Integer.parseInt(s.substring(5, 7));
            int d = Integer.parseInt(s.substring(8, 10));
            if (y < 1900 || y > 2100 || m < 1 || m > 12 || d < 1 || d > 31) return null;
            return new int[]{y, m, d};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Days since civil epoch (Howard Hinnant's algorithm). */
    static long daysFromCivil(int y, int m, int d) {
        int yy = m <= 2 ? y - 1 : y;
        int era = (yy >= 0 ? yy : yy - 399) / 400;
        int yoe = yy - era * 400;
        int mp = (m + 9) % 12;
        int doy = (153 * mp + 2) / 5 + d - 1;
        int doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097L + doe;
    }

    /** Gregorian -> Jalali {jy,jm,jd} (standard arithmetic conversion,
     *  same family as WidgetStore.jalaliToGregorian, its inverse). */
    static int[] gregorianToJalali(int gy, int gm, int gd) {
        int[] gdm = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334};
        int jy = gy <= 1600 ? 0 : 979;
        int g = gy - (gy <= 1600 ? 621 : 1600);
        int g2 = gm > 2 ? g + 1 : g;
        int days = 365 * g + (g2 + 3) / 4 - (g2 + 99) / 100
                + (g2 + 399) / 400 - 80 + gd + gdm[gm - 1];
        jy += 33 * (days / 12053);
        days %= 12053;
        jy += 4 * (days / 1461);
        days %= 1461;
        if (days > 365) {
            jy += (days - 1) / 365;
            days = (days - 1) % 365;
        }
        int jm = days < 186 ? 1 + days / 31 : 7 + (days - 186) / 30;
        int jd = 1 + (days < 186 ? days % 31 : (days - 186) % 30);
        return new int[]{jy, jm, jd};
    }

    /**
     * Label for a service date relative to today:
     *   +2 پس‌فردا, +1 فردا, 0 امروز, -1 دیروز,
     *   otherwise the Jalali date («12 دی», year added when it is not
     *   the current Jalali year). English digits, like widget amounts.
     * A missing/malformed dateIso (legacy rows) falls back to the
     * stored raw day text, then to «امروز» -- the old behaviour.
     */
    static String relativeDayLabel(String dateIso, String todayIso, String fallbackDay) {
        int[] date = parseIso(dateIso);
        int[] today = parseIso(todayIso);
        if (date == null || today == null) {
            String f = fallbackDay == null ? "" : fallbackDay.trim();
            return f.isEmpty() ? "امروز" : f;
        }
        long diff = daysFromCivil(date[0], date[1], date[2])
                - daysFromCivil(today[0], today[1], today[2]);
        if (diff == 2) return "پس‌فردا";
        if (diff == 1) return "فردا";
        if (diff == 0) return "امروز";
        if (diff == -1) return "دیروز";
        int[] j = gregorianToJalali(date[0], date[1], date[2]);
        int[] jt = gregorianToJalali(today[0], today[1], today[2]);
        String label = j[2] + " " + JALALI_MONTHS[j[1] - 1];
        if (j[0] != jt[0]) label += " " + j[0];
        return label;
    }

    // ---- Widget theme (v126 item 4) ----
    // Mode: "light" | "dark" | "app" (follow the app day/night theme).
    // Anything unrecognised means "app", the default.

    static String normalizeWidgetThemeMode(String mode) {
        if (mode == null) return "app";
        String m = mode.trim().toLowerCase(java.util.Locale.US);
        return ("light".equals(m) || "dark".equals(m)) ? m : "app";
    }

    /** Effective widget appearance: true = cream/gold light version. */
    static boolean widgetIsLight(String mode, String appTheme) {
        String m = normalizeWidgetThemeMode(mode);
        if ("light".equals(m)) return true;
        if ("dark".equals(m)) return false;
        return appTheme != null && "light".equals(appTheme.trim().toLowerCase(java.util.Locale.US));
    }

    /** English digits only; Persian and Arabic-Indic digits converted. */
    static String digitsOnly(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') sb.append(c);
            else if (c >= '۰' && c <= '۹') sb.append((char) ('0' + c - '۰'));
            else if (c >= '٠' && c <= '٩') sb.append((char) ('0' + c - '٠'));
        }
        return sb.toString();
    }
}
