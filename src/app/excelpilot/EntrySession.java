package app.excelpilot;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Runs a reviewed {@link EntryPlan} into the focused window, one cell at a time.
 *
 * Ported from Keyloom's TypingSession so the pacing, pause/resume and stop
 * behaviour are the same ones already proven on the tablet. The differences are
 * the unit of work (a cell, not a character) and the fact that cell movement is
 * sent as explicit key events that can fail.
 *
 * Two rules are structural, not cosmetic:
 *  - nothing is sent until {@link #start()} is called by an explicit user action;
 *  - {@link #stop()} only prevents future input. It never claims to undo anything.
 */
final class EntrySession implements Runnable {

    /** Where cell text goes. Returns false when the connection rejected it. */
    interface Output {
        boolean type(String text);

        /** Press a navigation key. Returns false when it could not be delivered. */
        boolean press(KeyNav.Key key);
    }

    /** Sleeps, so tests can run instantly. */
    interface Delay {
        void sleep(int millis) throws InterruptedException;
    }

    enum Phase { READY, COUNTDOWN, TYPING, PAUSED, STOPPED, COMPLETE, FAILED }

    /** Point-in-time view of a run, for the UI and for tests. */
    static final class Progress {
        final Phase phase;
        final int countdownSeconds;
        final int cellIndex;
        final int cellTotal;
        final String currentRef;
        final int charactersSent;
        final int charactersTotal;
        final String message;
        final long remainingMs;

        Progress(Phase phase, int countdownSeconds, int cellIndex, int cellTotal, String currentRef,
                 int charactersSent, int charactersTotal, String message, long remainingMs) {
            this.phase = phase;
            this.countdownSeconds = countdownSeconds;
            this.cellIndex = cellIndex;
            this.cellTotal = cellTotal;
            this.currentRef = currentRef;
            this.charactersSent = charactersSent;
            this.charactersTotal = charactersTotal;
            this.message = message;
            this.remainingMs = remainingMs;
        }

        @Override public String toString() {
            return phase + " cell " + cellIndex + "/" + cellTotal + " " + currentRef;
        }
    }

    /** Hard ceiling, matching Keyloom's Lab Mode limit. */
    static final double MAX_CPS = 3.5;
    static final int DEFAULT_CPS = 2;
    static final int MIN_CPS = 1;
    static final int COUNTDOWN_SECONDS = 3;

    private final EntryPlan plan;
    private final Output output;
    private final Consumer<Progress> observer;
    private final Delay delay;
    private final double charactersPerSecond;
    private final TimingProfile timing;
    private final LabProfile lab;
    private volatile int codePointsSent;
    private volatile long timingWaitIndex;

    private volatile Phase phase = Phase.READY;
    private volatile int countdownSeconds = COUNTDOWN_SECONDS;
    private Phase phaseBeforePause = Phase.READY;
    private volatile int cellIndex;
    private volatile int charactersSent;
    private volatile int cellsAttempted;
    private volatile String currentRef = "";
    private volatile String lastError = "";
    private volatile boolean started;
    private volatile boolean automaticBreak;

    private final List<KeyNav.Key> pressedKeys = new ArrayList<>();
    private final List<String> sentCells = new ArrayList<>();

    EntrySession(EntryPlan plan, int charactersPerSecond, Output output, Consumer<Progress> observer) {
        this(plan, (double) charactersPerSecond, output, observer, Thread::sleep);
    }

    EntrySession(EntryPlan plan, int charactersPerSecond, Output output, Consumer<Progress> observer, Delay delay) {
        this(plan, (double) charactersPerSecond, output, observer, delay);
    }

    EntrySession(EntryPlan plan, double charactersPerSecond, Output output, Consumer<Progress> observer) {
        this(plan, charactersPerSecond, output, observer, Thread::sleep);
    }

    EntrySession(EntryPlan plan, double charactersPerSecond, Output output, Consumer<Progress> observer, Delay delay) {
        if (plan == null) throw new IllegalArgumentException("No plan to run.");
        if (output == null) throw new IllegalArgumentException("No output connection.");
        if (observer == null) throw new IllegalArgumentException("No progress listener.");
        if (!(charactersPerSecond >= MIN_CPS) || charactersPerSecond > MAX_CPS) {
            throw new IllegalArgumentException("Pace must be between " + MIN_CPS + " and " + MAX_CPS
                    + " characters per second.");
        }
        this.plan = plan;
        this.output = output;
        this.observer = observer;
        this.delay = delay;
        this.charactersPerSecond = charactersPerSecond;
        this.timing = TimingProfile.forPace(plan, charactersPerSecond, false);
        this.lab = null;
    }

    EntrySession(EntryPlan plan, TimingProfile timing, Output output, Consumer<Progress> observer) {
        this(plan, timing, output, observer, Thread::sleep);
    }

    EntrySession(EntryPlan plan, TimingProfile timing, Output output, Consumer<Progress> observer, Delay delay) {
        if (plan == null || timing == null || output == null || observer == null || delay == null)
            throw new IllegalArgumentException("Missing session configuration.");
        this.plan = plan; this.timing = timing; this.output = output; this.observer = observer; this.delay = delay;
        this.charactersPerSecond = 1000.0 / timing.intervalMs;
        this.lab = null;
    }

    EntrySession(EntryPlan plan, LabProfile lab, Output output, Consumer<Progress> observer) {
        this(plan, lab, output, observer, Thread::sleep);
    }
    EntrySession(EntryPlan plan, LabProfile lab, Output output, Consumer<Progress> observer, Delay delay) {
        if (plan == null || lab == null || output == null || observer == null || delay == null)
            throw new IllegalArgumentException("Missing Lab Mode configuration.");
        this.plan = plan; this.lab = lab; this.output = output; this.observer = observer; this.delay = delay;
        this.timing = TimingProfile.forPace(plan, 2, false); this.charactersPerSecond = 2;
    }

    double charactersPerSecond() { return charactersPerSecond; }

    /**
     * Milliseconds between characters for the configured pace. Rounded up, so the
     * requested pace is never exceeded.
     */
    int characterDelayMs() {
        return (int) Math.ceil(1000.0 / charactersPerSecond - 1e-9);
    }

    /**
     * The delay actually used. Never shorter than the hard ceiling allows, whatever
     * was configured: 3.5 characters per second is the fastest this app will type.
     */
    int effectiveDelayMs() {
        double fastestAllowed = 1000.0 / MAX_CPS;
        return Math.max((int) Math.ceil(fastestAllowed), timing.intervalMs);
    }

    private int nextDelayMs() {
        return lab != null ? lab.nextDelayMs() : timing.intervalFor(timingWaitIndex++);
    }

    Phase phase() { return phase; }

    int charactersSent() { return charactersSent; }

    int charactersTotal() { return plan.totalCharacters(); }

    int cellTotal() { return plan.allCells().size(); }

    int cellIndex() { return cellIndex; }

    String lastError() { return lastError; }

    boolean started() { return started; }

    List<KeyNav.Key> pressedKeys() { return new ArrayList<>(pressedKeys); }

    List<String> sentCells() { return new ArrayList<>(sentCells); }

    Progress progress() {
        return new Progress(phase, countdownSeconds, cellIndex, cellTotal(), currentRef,
                charactersSent, charactersTotal(), describe(),
                lab == null ? timing.remainingMs(timingWaitIndex, codePointsSent) : -1);
    }

    private String describe() {
        switch (phase) {
            case READY: return "Ready. Nothing has been sent yet.";
            case COUNTDOWN: return "Starting in " + countdownSeconds + "\u2026 focus Excel now.";
            case TYPING: return (automaticBreak ? "Timing break at " : "Entering ") + currentRef + " (" + (cellIndex + 1) + " of " + cellTotal() + ")";
            case PAUSED: return "Paused at " + currentRef + ". Resume or stop.";
            case STOPPED: return "Stopped. " + cellsAttempted + " of " + cellTotal()
                    + " cells were attempted. Previously sent input is not undone; check Excel.";
            case COMPLETE: return "Attempted " + cellsAttempted + " of " + cellTotal() + " cells. Verify the result in Excel.";
            case FAILED: return "Stopped after attempting " + cellsAttempted + " of " + cellTotal() + " cells. " + lastError;
            default: return "";
        }
    }

    synchronized void pause() {
        if (phase == Phase.TYPING || phase == Phase.COUNTDOWN) {
            phaseBeforePause = phase;
            phase = Phase.PAUSED;
            publish();
        }
    }

    synchronized void resume() {
        if (phase == Phase.PAUSED) {
            phase = phaseBeforePause;
            publish();
            notifyAll();
        }
    }

    /**
     * Stop. Only prevents further input; it deliberately does not claim, and does
     * not attempt, to roll anything back.
     */
    synchronized void stop() {
        if (phase == Phase.COMPLETE || phase == Phase.FAILED || phase == Phase.STOPPED) return;
        phase = Phase.STOPPED;
        publish();
        notifyAll();
    }

    /** Explicit user start. Throws if called twice. */
    synchronized void start() {
        if (started) throw new IllegalStateException("This session has already been started.");
        started = true;
        phase = Phase.COUNTDOWN;
        countdownSeconds = COUNTDOWN_SECONDS;
        publish();
    }

    private synchronized boolean awaitTyping() throws InterruptedException {
        while (phase == Phase.PAUSED) wait();
        return phase == Phase.TYPING;
    }

    private void publish() {
        observer.accept(progress());
    }

    private boolean sleepPausable(int millis) throws InterruptedException {
        int remaining = millis;
        while (remaining > 0) {
            if (!awaitTyping()) return false;
            int slice = Math.min(100, remaining);
            delay.sleep(slice);
            if (phase == Phase.STOPPED || phase == Phase.FAILED) return false;
            if (phase == Phase.TYPING) remaining -= slice;
        }
        return awaitTyping();
    }

    private synchronized void finish(Phase result) {
        if (phase == Phase.STOPPED) return;
        phase = result;
        publish();
    }

    @Override public void run() {
        // A session may only ever run after an explicit start().
        if (!started) {
            lastError = "The session was not started.";
            finish(Phase.FAILED);
            return;
        }
        try {
            for (; countdownSeconds > 0; countdownSeconds--) {
                if (phase == Phase.STOPPED) return;
                publish();
                for (int slice = 0; slice < 10;) {
                    synchronized (this) {
                        while (phase == Phase.PAUSED) wait();
                        if (phase == Phase.STOPPED) return;
                    }
                    Thread.sleep(100);
                    if (phase == Phase.COUNTDOWN) slice++;
                }
                if (phase == Phase.STOPPED) return;
            }
            synchronized (this) {
                if (phase == Phase.STOPPED) return;
                while (phase == Phase.PAUSED) wait();
                if (phase == Phase.STOPPED) return;
                if (phase == Phase.COUNTDOWN) phase = Phase.TYPING;
            }
            publish();
            enterCells();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (phase != Phase.STOPPED) finish(Phase.STOPPED);
        } catch (RuntimeException connectionProblem) {
            lastError = connectionProblem.getMessage() == null ? connectionProblem.toString()
                    : connectionProblem.getMessage();
            if (phase != Phase.STOPPED) finish(Phase.FAILED);
        }
    }

    private void enterCells() throws InterruptedException {
        List<EntryPlan.Cell> cells = plan.allCells();
        // One entry per cell gap: cells.size() - 1 gaps, each with its own key presses.
        List<List<EntryPlan.Move>> gaps = plan.gaps();

        for (int i = 0; i < cells.size(); i++) {
            EntryPlan.Cell cell = cells.get(i);
            cellIndex = i;
            currentRef = cell.ref;
            if (!awaitTyping()) return;

            String value = cell.typed();
            StringBuilder attemptedValue = new StringBuilder();
            for (int c = 0; c < value.length();) {
                if (!awaitTyping()) return;
                if (c > 0 && !sleepPausable(nextDelayMs())) return;
                say(cell);
                int cp = value.codePointAt(c);
                int width = Character.charCount(cp);
                String intended = value.substring(c, c + width);
                String attempted = intended;
                boolean incorrectLeft = false;
                if (lab != null && lab.shouldTypo(cell.kind, cp)) {
                    // A wrong character can remain if the user stops, the connection fails,
                    // or Excel handles Backspace differently. Never assume rollback succeeded.
                    String wrong = lab.wrongLetter(cp);
                    if (!sendText(wrong)) {
                        if (phase == Phase.STOPPED) return;
                        lastError = "A simulated typo could not be sent. Check " + cell.ref + ".";
                        finish(Phase.FAILED); return;
                    }
                    if (lab.correctTypo()) {
                        if (!sleepPausable(nextDelayMs())) return;
                        if (!sendKey(KeyNav.Key.BACKSPACE)) {
                            if (phase == Phase.STOPPED) return;
                            lastError = "Backspace was rejected. A simulated typo may remain in " + cell.ref + ".";
                            finish(Phase.FAILED); return;
                        }
                        pressedKeys.add(KeyNav.Key.BACKSPACE);
                        if (!sleepPausable(nextDelayMs())) return;
                    } else {
                        attempted = wrong;
                        incorrectLeft = true;
                    }
                }
                if (!incorrectLeft && !sendText(intended)) {
                    if (phase == Phase.STOPPED) return;
                    lastError = "The input connection rejected a character for " + cell.ref + ".";
                    finish(Phase.FAILED);
                    return;
                }
                attemptedValue.append(attempted);
                charactersSent += width;
                c += width;
                codePointsSent++;
                publish();
                int breakMs = lab != null ? lab.pauseAfterCharacter()
                        : timing.breakEvery > 0 && codePointsSent % timing.breakEvery == 0 ? timing.breakMs : 0;
                if (breakMs > 0) {
                    automaticBreak = true;
                    publish();
                    if (!sleepPausable(breakMs)) return;
                    automaticBreak = false;
                    publish();
                }
            }
            sentCells.add(attemptedValue.toString());
            publish();

            if (i < cells.size() - 1) {
                for (EntryPlan.Move move : gaps.get(i)) {
                    for (int press = 0; press < move.times; press++) {
                        if (!awaitTyping()) return;
                        if (!sleepPausable(nextDelayMs())) return;
                        if (!sendKey(move.key)) {
                            if (phase == Phase.STOPPED) return;
                            lastError = "The " + move.key.label() + " key could not be delivered after "
                                    + cell.ref + ". Cell placement is no longer certain, so the run was "
                                    + "stopped. Check Excel and run a short manual test.";
                            finish(Phase.FAILED);
                            return;
                        }
                        pressedKeys.add(move.key);
                    }
                }
                publish();
            }
        }
        // Commit the final cell as well; typing alone can leave Excel in edit mode.
        if (!awaitTyping() || !sleepPausable(nextDelayMs())) return;
        if (!sendKey(KeyNav.Key.ENTER)) {
            if (phase == Phase.STOPPED) return;
            lastError = "The final Enter key was rejected; check the last cell in Excel.";
            finish(Phase.FAILED);
            return;
        }
        pressedKeys.add(KeyNav.Key.ENTER);
        finish(Phase.COMPLETE);
    }

    // Serialize each send with Pause/Stop. Once either control returns, no new
    // event can begin until Resume (or ever, after Stop).
    private synchronized boolean sendText(String text) throws InterruptedException {
        if (!awaitTyping()) return false;
        cellsAttempted = Math.max(cellsAttempted, cellIndex + 1);
        return output.type(text);
    }

    private synchronized boolean sendKey(KeyNav.Key key) throws InterruptedException {
        return awaitTyping() && output.press(key);
    }

    private void say(EntryPlan.Cell cell) {
        currentRef = cell.ref;
    }
}
