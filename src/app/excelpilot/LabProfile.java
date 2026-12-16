package app.excelpilot;

import java.util.Random;

/** Opt-in synthetic timing and temporary typos. Never used for accurate entry. */
final class LabProfile {
    static final int MAX_TYPO_PERCENT = 10;
    static final int MAX_PAUSE_SECONDS = 180;
    static final int MIN_DELAY_MS = 250; // at most 4 typed characters per second
    final long seed;
    final int typoPercent;
    final int pauseChancePercent;
    final int maxPauseSeconds;
    final boolean leaveSomeUncorrected;
    private final Random random;
    private int charsSincePause;
    private int nextPauseAt;

    LabProfile(long seed, int typoPercent, int pauseChancePercent, int maxPauseSeconds) {
        this(seed, typoPercent, pauseChancePercent, maxPauseSeconds, false);
    }
    LabProfile(long seed, int typoPercent, int pauseChancePercent, int maxPauseSeconds, boolean leaveSomeUncorrected) {
        if (typoPercent < 0 || typoPercent > MAX_TYPO_PERCENT || pauseChancePercent < 0 || pauseChancePercent > 100
                || maxPauseSeconds < 0 || maxPauseSeconds > MAX_PAUSE_SECONDS)
            throw new IllegalArgumentException("Invalid Lab Mode settings.");
        this.seed = seed; this.typoPercent = typoPercent; this.pauseChancePercent = pauseChancePercent;
        this.maxPauseSeconds = maxPauseSeconds; this.leaveSomeUncorrected = leaveSomeUncorrected; this.random = new Random(seed);
        this.nextPauseAt = 250 + random.nextInt(351);
    }
    int nextDelayMs() { return MIN_DELAY_MS + random.nextInt(551); }
    boolean shouldTypo(EntryPlan.Kind kind, int cp) {
        return kind == EntryPlan.Kind.TEXT && ((cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z'))
                && random.nextInt(100) < typoPercent;
    }
    boolean correctTypo() { return !leaveSomeUncorrected || random.nextInt(100) < 65; }
    String wrongLetter(int cp) {
        char lower = Character.toLowerCase((char) cp);
        String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        for (String row : rows) {
            int index = row.indexOf(lower);
            if (index >= 0) {
                char replacement = index == row.length() - 1 ? row.charAt(index - 1) : row.charAt(index + 1);
                return String.valueOf(Character.isUpperCase((char) cp) ? Character.toUpperCase(replacement) : replacement);
            }
        }
        throw new IllegalArgumentException("Typos are restricted to ASCII letters.");
    }
    int pauseAfterCharacter() {
        if (++charsSincePause < nextPauseAt) return 0;
        charsSincePause = 0; nextPauseAt = 250 + random.nextInt(351);
        if (maxPauseSeconds == 0 || random.nextInt(100) >= pauseChancePercent) return 0;
        return 1000 + random.nextInt(maxPauseSeconds * 1000 - 999);
    }
}
