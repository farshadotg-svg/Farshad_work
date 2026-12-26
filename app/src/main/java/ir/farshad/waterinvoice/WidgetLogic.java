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

    /** Elapsed fraction of the undo window, 0..1, for the smooth ring. */
    static float pendingFraction(long elapsedMs, long totalMs) {
        if (totalMs <= 0) return 0f;
        float f = (float) Math.max(0, elapsedMs) / (float) totalMs;
        return Math.max(0f, Math.min(1f, f));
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
