package app.excelpilot;

/** Predictable timing for accurate entry. Optional breaks never modify spreadsheet content. */
final class TimingProfile {
    static final int BREAK_EVERY = 40;
    static final int BREAK_MS = 3000;
    static final int MAX_DURATION_HOURS = 12;
    final int intervalMs;
    final int breakEvery;
    final int breakMs;
    final long estimatedMs;
    final boolean varied;
    private final long waitCount;

    private TimingProfile(int intervalMs, int breakEvery, int breakMs, long estimatedMs, boolean varied, long waitCount) {
        this.intervalMs = intervalMs; this.breakEvery = breakEvery; this.breakMs = breakMs; this.estimatedMs = estimatedMs;
        this.varied = varied; this.waitCount = waitCount;
    }
    int intervalFor(long index) {
        int variation = varied ? Math.min(intervalMs / 5, intervalMs - 286) : 0;
        if ((index | 1L) >= waitCount) return intervalMs; // final unpaired wait stays neutral
        return intervalMs + ((index & 1) == 0 ? variation : -variation);
    }
    /** Remaining active delays, excluding a delay or break already underway and manual pauses. */
    long remainingMs(long waitsStarted, int codePointsSent) {
        long started = Math.max(0, Math.min(waitCount, waitsStarted));
        long used = started * intervalMs;
        int variation = varied ? Math.min(intervalMs / 5, intervalMs - 286) : 0;
        // Alternating variation cancels in pairs; the last unpaired wait is neutral.
        if ((started & 1L) != 0 && started < waitCount) used += variation;
        long remainingBreaks = breakEvery > 0 ? Math.max(0, (estimatedMs - waitCount * intervalMs) / breakMs - codePointsSent / breakEvery) : 0;
        return Math.max(0, waitCount * intervalMs - used) + remainingBreaks * breakMs;
    }
    static TimingProfile fromStored(EntryPlan plan, int intervalMs, boolean breaks) {
        return fromStored(plan, intervalMs, breaks, false);
    }
    static TimingProfile fromStored(EntryPlan plan, int intervalMs, boolean breaks, boolean varied) {
        if (intervalMs < 286 || intervalMs > MAX_DURATION_HOURS * 3600000) throw new IllegalArgumentException("Invalid timing interval.");
        return create(plan, intervalMs, breaks, varied);
    }
    static TimingProfile forPace(EntryPlan plan, double cps, boolean breaks) {
        return forPace(plan, cps, breaks, false);
    }
    static TimingProfile forPace(EntryPlan plan, double cps, boolean breaks, boolean varied) {
        if (!(cps >= EntrySession.MIN_CPS && cps <= EntrySession.MAX_CPS)) throw new IllegalArgumentException("Typing pace must be from 1 to 3.5 characters per second.");
        return create(plan, Math.max(286, (int)Math.ceil(1000.0 / cps)), breaks, varied);
    }
    static TimingProfile forDuration(EntryPlan plan, double hours, boolean breaks) {
        return forDuration(plan, hours, breaks, false);
    }
    static TimingProfile forDuration(EntryPlan plan, double hours, boolean breaks, boolean varied) {
        if (!Double.isFinite(hours) || hours <= 0 || hours > MAX_DURATION_HOURS)
            throw new IllegalArgumentException("Target duration must be greater than 0 and at most 12 hours.");
        long target = (long)Math.ceil(hours * 3600000.0);
        long pauses = breaks ? (codePoints(plan) / BREAK_EVERY) * BREAK_MS : 0;
        long waits = waitCount(plan);
        long minimum = waits * 286 + pauses;
        if (target < minimum) throw new IllegalArgumentException("That duration is too short for this plan at the 3.5 CPS ceiling. Choose a longer duration.");
        long interval = (target - pauses + waits - 1) / waits;
        if (interval > MAX_DURATION_HOURS * 3600000L) throw new IllegalArgumentException("Requested timing is too long.");
        return create(plan, (int) interval, breaks, varied);
    }
    private static TimingProfile create(EntryPlan plan, int intervalMs, boolean breaks, boolean varied) {
        long waitMs = waitCount(plan) * intervalMs;
        long breakMs = breaks ? (codePoints(plan) / BREAK_EVERY) * BREAK_MS : 0;
        return new TimingProfile(intervalMs, breaks ? BREAK_EVERY : 0, breaks ? BREAK_MS : 0, waitMs + breakMs, varied, waitCount(plan));
    }
    static long codePoints(EntryPlan plan) {
        long count = 0;
        for (EntryPlan.Cell cell : plan.allCells()) count += cell.typed().codePointCount(0, cell.typed().length());
        return count;
    }
    static long waitCount(EntryPlan plan) {
        long nonempty = 0;
        for (EntryPlan.Cell cell : plan.allCells()) if (!cell.typed().isEmpty()) nonempty++;
        long presses = 1; // final Enter
        for (java.util.List<EntryPlan.Move> gap : plan.gaps()) for (EntryPlan.Move move : gap) presses += move.times;
        return codePoints(plan) - nonempty + presses;
    }
}
