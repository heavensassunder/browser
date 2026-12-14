package app.excelpilot;

/**
 * A deliberately tiny, honest experiment: does a real Tab / Enter key event reach
 * Excel through the IME + Bluetooth Keyboard app route?
 *
 * Nothing about this is guessed. Each test either sends a real key event or commits
 * plain text (as a control), and the user reports what Excel did. The result is
 * stored so the app only enables multi-column entry once real navigation is confirmed.
 */
final class NavigationProbe {

    enum Signal {
        /** Real Tab key event. Excel is expected to move one cell right. */
        KEY_TAB(KeyNav.Key.TAB, "Tab key event"),
        /** Real Enter key event. Excel is expected to move down one cell. */
        KEY_ENTER(KeyNav.Key.ENTER, "Enter key event"),
        /** Real arrow key event. Excel is expected to move left. */
        KEY_LEFT(KeyNav.Key.LEFT, "Left-arrow key event"),
        /** Control: committed text only. Nothing should move. */
        TEXT_MARKER(null, "Text control");

        final KeyNav.Key key;
        final String label;

        Signal(KeyNav.Key key, String label) {
            this.key = key;
            this.label = label;
        }

        boolean isKeyEvent() { return key != null; }
    }

    /** What the user reports Excel did. */
    enum Outcome {
        MOVED("Excel moved the selection as expected"),
        DID_NOT_MOVE("Excel stayed in the same cell"),
        BEHAVED_AS_TEXT("The character appeared as part of the cell text"),
        DID_NOT_REACH_EXCEL("Nothing arrived in Excel");

        final String label;

        Outcome(String label) { this.label = label; }
    }

    static final class Result {
        final Signal signal;
        final Outcome outcome;

        Result(Signal signal, Outcome outcome) {
            this.signal = signal;
            this.outcome = outcome;
        }
    }

    private final java.util.List<Result> results = new java.util.ArrayList<>();

    void record(Signal signal, Outcome outcome) {
        if (signal == null || outcome == null) throw new IllegalArgumentException("Report what happened for each step.");
        for (int i = results.size() - 1; i >= 0; i--) {
            if (results.get(i).signal == signal) results.remove(i);
        }
        results.add(new Result(signal, outcome));
    }

    java.util.List<Result> results() {
        return new java.util.ArrayList<>(results);
    }

    Outcome outcomeFor(Signal signal) {
        for (Result result : results) if (result.signal == signal) return result.outcome;
        return null;
    }

    boolean allReported() {
        return results.size() == Signal.values().length;
    }

    /** True only when both real navigation keys demonstrably moved the selection. */
    boolean confirmsKeyNavigation() {
        return outcomeFor(Signal.KEY_TAB) == Outcome.MOVED
                && outcomeFor(Signal.KEY_ENTER) == Outcome.MOVED;
    }

    /** True when a real key event was reported as being turned into cell text. */
    boolean revealedTextFallback() {
        for (Result result : results) {
            if (result.signal.isKeyEvent() && result.outcome == Outcome.BEHAVED_AS_TEXT) return true;
        }
        return false;
    }

    /**
     * The strategy that follows from what the user reported.
     * Never returns a multi-column strategy unless real keys were confirmed.
     */
    KeyNav.Strategy recommendedStrategy() {
        if (!allReported()) return null;
        if (confirmsKeyNavigation()) return KeyNav.REAL_KEYS;
        return KeyNav.SINGLE_COLUMN;
    }

    String summary() {
        if (!allReported()) return "Probe incomplete. Report what Excel did after each step.";
        if (confirmsKeyNavigation()) {
            return "Real Tab and Enter key events were reported to move the selection. The first entry workflow is single-column.";
        }
        if (revealedTextFallback()) {
            return "A navigation key arrived as cell text. This route cannot move between cells reliably; "
                    + "the app stays single-column and will not claim cell movement.";
        }
        return "Key navigation was not confirmed, so the app stays single-column. "
                + "A tab or newline character is never treated as a Tab or Enter key.";
    }

    /** The probe's own script, so the UI and tests share one definition. */
    static java.util.List<Step> script() {
        java.util.List<Step> steps = new java.util.ArrayList<>();
        steps.add(new Step(Signal.TEXT_MARKER, "Start in an empty cell. The app commits the text 'probe'.",
                "The cell should contain the text 'probe' and the selection should not move."));
        steps.add(new Step(Signal.KEY_TAB, "The app sends a real Tab key event.",
                "The selection should move one cell to the right, without adding a tab character to the text."));
        steps.add(new Step(Signal.KEY_ENTER, "The app sends a real Enter key event.",
                "The selection should move down one cell, without adding a line break to the text."));
        steps.add(new Step(Signal.KEY_LEFT, "The app sends a real Left-arrow key event.",
                "The selection should move one cell left."));
        return steps;
    }

    static final class Step {
        final Signal signal;
        final String instruction;
        final String expectation;

        Step(Signal signal, String instruction, String expectation) {
            this.signal = signal;
            this.instruction = instruction;
            this.expectation = expectation;
        }
    }
}
