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
