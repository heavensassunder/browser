package app.excelpilot;

/**
 * How the app moves between spreadsheet cells.
 *
 * Every navigation behaviour lives behind this interface so that the entry engine
 * never commits to a strategy it has not verified. Nothing here assumes that a
 * committed '\t' or '\n' character is equivalent to pressing Tab or Enter: those
 * are separate, explicit outcomes that the user must confirm on the real setup.
 */
final class KeyNav {

    /** Navigation keys the app may ask the input connection to deliver. */
    enum Key {
        TAB,
        ENTER,
        BACKSPACE,
        LEFT,
        RIGHT,
        UP,
        DOWN;

        /** Android KeyEvent keycode; kept as a plain int so this class stays testable off-device. */
        int androidKeyCode() {
            switch (this) {
                case TAB: return 61;      // KEYCODE_TAB
                case ENTER: return 66;    // KEYCODE_ENTER
                case BACKSPACE: return 67; // KEYCODE_DEL (backspace)
                case LEFT: return 21;     // KEYCODE_DPAD_LEFT
                case RIGHT: return 22;    // KEYCODE_DPAD_RIGHT
                case UP: return 19;       // KEYCODE_DPAD_UP
                case DOWN: return 20;     // KEYCODE_DPAD_DOWN
                default: throw new IllegalStateException("Unmapped key " + this);
            }
        }

        String label() {
            switch (this) {
                case TAB: return "Tab";
                case ENTER: return "Enter";
                case BACKSPACE: return "Backspace";
                case LEFT: return "\u2190";
                case RIGHT: return "\u2192";
                case UP: return "\u2191";
                case DOWN: return "\u2193";
                default: throw new IllegalStateException("Unmapped key " + this);
            }
        }
    }

    /** What a strategy believes will happen, stated before anything is sent. */
    enum Confidence {
        /** Real key events; Excel is expected to move the selection. */
        EXPECTED_TO_NAVIGATE,
        /** Committed text only; cell movement is NOT guaranteed. */
        NOT_GUARANTEED
    }

    /** A single navigation step: which key to press, and how many times. */
    static final class Step {
        final Key key;
        final int times;

        Step(Key key, int times) {
            if (key == null) throw new IllegalArgumentException("Missing key");
            if (times < 1) throw new IllegalArgumentException("Step must press at least once");
            this.key = key;
            this.times = times;
        }

        @Override public String toString() {
            return times == 1 ? key.label() : key.label() + "\u00d7" + times;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Step)) return false;
            Step that = (Step) other;
            return key == that.key && times == that.times;
        }

        @Override public int hashCode() {
            return key.hashCode() * 31 + times;
        }
    }

    private KeyNav() {}

    /** The strategy the app will use. Chosen by the user, never guessed. */
    interface Strategy {
        String id();

        String description();

        Confidence confidence();

        /** A real key between cells in the same row, or null if unsupported. */
        default Step betweenColumns() { return null; }

        /**
         * Navigation steps to move from the last cell of one row to the first cell
         * of the next row, given the row width. Returns an empty list when the
         * strategy cannot make that move at all.
         */
        java.util.List<Step> rowBreak(int columns);

        /** Steps to move from the last filled cell back to the starting column. */
        java.util.List<Step> returnToStart(int columns, int rows);
    }

    /**
     * Real key events: Tab between columns, Enter to start the next row.
     * The plan must be run from the first column of the chosen start row.
     */
    static final Strategy REAL_KEYS = new Strategy() {
        @Override public String id() { return "real-keys"; }

        @Override public String description() {
            return "Sends Tab across, then Enter and Left at row breaks. The full sequence must be verified.";
        }

        @Override public Confidence confidence() { return Confidence.EXPECTED_TO_NAVIGATE; }

        @Override public Step betweenColumns() { return new Step(Key.TAB, 1); }

        @Override public java.util.List<Step> rowBreak(int columns) {
            java.util.List<Step> steps = new java.util.ArrayList<>();
            steps.add(new Step(Key.ENTER, 1));
            if (columns > 1) steps.add(new Step(Key.LEFT, columns - 1));
            return steps;
        }

        @Override public java.util.List<Step> returnToStart(int columns, int rows) {
            return java.util.Collections.emptyList();
        }
    };

    /**
     * Committed '\t' and '\n' characters instead of key events. This is the route
     * Keyloom used for plain text. It is kept only so the user can compare it in
     * the probe; the app will not use it for multi-column entry.
     */
    static final Strategy TEXT_CHARACTERS = new Strategy() {
        @Override public String id() { return "text-characters"; }

        @Override public String description() {
            return "Commits a tab or newline character as text. Cell movement is NOT guaranteed.";
        }

        @Override public Confidence confidence() { return Confidence.NOT_GUARANTEED; }

        @Override public java.util.List<Step> rowBreak(int columns) {
            return java.util.Collections.emptyList();
        }

        @Override public java.util.List<Step> returnToStart(int columns, int rows) {
            return java.util.Collections.emptyList();
        }
    };

    /** Single column only: Enter moves down, so no column traversal is possible. */
    static final Strategy SINGLE_COLUMN = new Strategy() {
        @Override public String id() { return "single-column"; }

        @Override public String description() {
            return "Single column only. Navigates downward with Enter; never assumes sideways movement.";
        }

        @Override public Confidence confidence() { return Confidence.NOT_GUARANTEED; }

        @Override public java.util.List<Step> rowBreak(int columns) {
            if (columns != 1) return java.util.Collections.emptyList();
            return java.util.Collections.singletonList(new Step(Key.ENTER, 1));
        }

        @Override public java.util.List<Step> returnToStart(int columns, int rows) {
            if (columns != 1) return java.util.Collections.emptyList();
            return rows <= 1 ? java.util.Collections.<Step>emptyList()
                    : java.util.Collections.singletonList(new Step(Key.UP, rows - 1));
        }
    };

    /** Look up a strategy by its stable id; returns null when unknown. */
    static Strategy byId(String id) {
        if (REAL_KEYS.id().equals(id)) return REAL_KEYS;
        if (TEXT_CHARACTERS.id().equals(id)) return TEXT_CHARACTERS;
        if (SINGLE_COLUMN.id().equals(id)) return SINGLE_COLUMN;
        return null;
    }

    /** True when a strategy is allowed to drive a multi-column entry plan. */
    static boolean permitsMultipleColumns(Strategy strategy) {
        return strategy != null && strategy.confidence() == Confidence.EXPECTED_TO_NAVIGATE;
    }
}
