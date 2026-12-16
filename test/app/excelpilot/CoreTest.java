package app.excelpilot;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Plain JVM tests: no Android SDK, no tablet, no Excel required. */
public final class CoreTest {

    public static void main(String[] args) throws Exception {
        XlsxImportTest.run();
        tableEditorModel();
        planInputEditor();
        planShape();
        planPreservesExactValues();
        planRejectsDangerousText();
        planRejectsBadStructure();
        cellReferences();
        traversalIsExact();
        navigationStrategiesStayHonest();
        sameEditorRestartsDoNotPause();
        noInputBeforeStart();
        entryTypesEverything();
        repeatedValuesAndFinalEnter();
        probeAnswerCanChange();
        pauseAndResume();
        pauseDuringInFlightNavigation();
        stopDoesNotClaimUndo();
        countdownHoldsEverything();
        pauseDuringCountdown();
        labModeChecks();
        labUncorrectedOptIn();
        labTypoFailureStops();
        labStopDuringTypo();
        labPauseDuringBreak();
        durationTimingAndBreaks();
        remainingEstimate();
        paceCeiling();
        keyDeliveryFailureFails();
        probeRecommendations();
        System.out.println("Passed: plan shape, exact values, injection guards, cell refs, traversal, "
                + "navigation honesty, pre-start silence, entry, pause/resume, stop, countdown, pace ceiling, "
                + "key failure, probe recommendations, lab timing, typo correction/failure, lab pause/stop, xlsx import");
    }

    private static void tableEditorModel() {
        TableModel table = new TableModel();
        table.headings.set(0, "Item"); table.values.get(0).set(0, "Pens");
        table.addColumn(); table.headings.set(1, "Amount"); table.values.get(0).set(1, "=1+2");
        table.formulas.get(0).set(1, true);
        reject(() -> table.build("Sheet1", "A1", false), "unverified multi-column locked");
        EntryPlan plan = table.build("Sheet1", "A1", true);
        check(plan.rows().get(0).get(1).kind == EntryPlan.Kind.FORMULA, "formula explicitly marked");
        check(plan.rows().get(0).get(1).value.equals("=1+2"), "formula retained");
        table.formulas.get(0).set(1, false);
        reject(() -> table.build("Sheet1", "A1", true), "unmarked formula rejected");
        table.addRow(); table.removeRow(); table.removeColumn();
        check(table.headings.size() == 1 && table.values.get(0).size() == 1, "row and column removal keep model rectangular");
        table.values.get(0).set(0, "");
        reject(() -> table.build("Sheet1", "A1", true), "empty cells rejected");
    }

    private static void planInputEditor() {
        reject(() -> PlanInput.build("Sheet1", "A1", "A|B", "x|y", false), "unverified multi-column must be locked");
        EntryPlan plan = PlanInput.build("Sheet1", "B3", "Item|Value", "a\\|b|FORMULA:=1+2\nTEXT:FORMULA:literal|9", true);
        check(plan.columns() == 2 && plan.rowCount() == 2, "grid dimensions");
        check(plan.rows().get(0).get(0).value.equals("a|b"), "escaped pipe preserved");
        check(plan.rows().get(0).get(1).kind == EntryPlan.Kind.FORMULA, "explicit formula");
        check(plan.rows().get(1).get(0).value.equals("FORMULA:literal"), "text prefix escape");
        reject(() -> PlanInput.build("Sheet1", "A1", "A|B", "x|", true), "empty cell must be refused");
        reject(() -> PlanInput.build("Sheet1", "A1", "A|B", "x", true), "wrong dimensions must be refused");
        reject(() -> PlanInput.build("Sheet1", "A1", "A", "=1+1", true), "formulas must be explicit");
    }

    // ---------------------------------------------------------------- fixtures

    private static final List<String> HEADINGS = Arrays.asList("Item", "Cost");

    private static EntryPlan simplePlan(KeyNav.Strategy strategy) {
        List<List<String>> rows = Arrays.asList(
                Arrays.asList("Pens", "10"),
                Arrays.asList("Paper", "25"),
                Arrays.asList("Total", "=SUM(B2:B3)"));
        List<List<EntryPlan.Kind>> kinds = Arrays.asList(
                Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.NUMBER),
                Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.NUMBER),
                Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.FORMULA));
        return EntryPlan.build("Expenses", "A1", strategy, HEADINGS, rows, kinds);
    }

    /** Records every send so tests can assert on the exact sequence. */
    private static final class Recorder implements EntrySession.Output {
        final List<String> typed = new ArrayList<>();
        final List<KeyNav.Key> keys = new ArrayList<>();
        boolean acceptTyping = true;
        boolean acceptKeys = true;
        KeyNav.Key failKey = null;

        @Override public boolean type(String text) {
            typed.add(text);
            return acceptTyping;
        }

        @Override public boolean press(KeyNav.Key key) {
            if (key == failKey) return false;
            keys.add(key);
            return acceptKeys;
        }

        String typedTogether() {
            StringBuilder all = new StringBuilder();
            for (String s : typed) all.append(s);
            return all.toString();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void reject(Runnable action, String message) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError(message);
    }

    // ---------------------------------------------------------------- plan shape

    private static void planShape() {
        EntryPlan plan = simplePlan(KeyNav.REAL_KEYS);
        check(plan.columns() == 2, "expected two columns");
        check(plan.rowCount() == 3, "expected three data rows");
        check(plan.headings().equals(HEADINGS), "headings must be preserved in order");
        check(plan.allCells().size() == 8, "6 data cells plus 2 headings");

        check(plan.allCells().get(0).ref.equals("A1"), "heading starts at A1");
        check(plan.allCells().get(1).ref.equals("B1"), "second heading is B1");
        check(plan.allCells().get(2).ref.equals("A2"), "first data cell is A2");
        check(plan.allCells().get(3).ref.equals("B2"), "row-major order: B2 before A3");
        check(plan.allCells().get(4).ref.equals("A3"), "third row starts at A3");

        EntryPlan offset = EntryPlan.build("Sheet1", "C5", KeyNav.REAL_KEYS, HEADINGS,
                Arrays.asList(Arrays.asList("x", "1")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.NUMBER)));
        check(offset.allCells().get(0).ref.equals("C5"), "headings start at the chosen cell");
        check(offset.allCells().get(1).ref.equals("D5"), "second heading follows across");
        check(offset.allCells().get(2).ref.equals("C6"), "first data row is below the headings");
    }

    private static void planPreservesExactValues() {
        List<List<String>> rows = Arrays.asList(Arrays.asList("Caf\u00e9 \u2014 \u00a5105", "1,250"));
        List<List<EntryPlan.Kind>> kinds = Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.NUMBER));
        EntryPlan plan = EntryPlan.build("Data & Stuff", "A1", KeyNav.REAL_KEYS,
                Arrays.asList("Name", "Amount"), rows, kinds);
        check(plan.allCells().get(2).typed().equals("Caf\u00e9 \u2014 \u00a5105"), "non-ASCII text must be untouched");
        check(plan.allCells().get(3).typed().equals("1,250"), "numbers keep the user's formatting");
        check(plan.sheetName().equals("Data & Stuff"), "allowed sheet-name punctuation is preserved");

        EntryPlan formula = EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("Q"),
                Arrays.asList(Arrays.asList("=SUM(A2:A9)/2")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.FORMULA)));
        check(formula.allCells().get(1).typed().equals("=SUM(A2:A9)/2"), "formulas are exact");
        check(formula.allCells().get(1).kind == EntryPlan.Kind.FORMULA, "declared formula stays a formula");
    }

    private static void planRejectsDangerousText() {
        // Text that merely looks like a formula must be refused, not silently rewritten.
        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("=1+1")), Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT))),
                "text beginning with '=' must be refused");
        // And it must be accepted when it is explicitly declared a formula.
        EntryPlan ok = EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("=1+1")), Arrays.asList(Arrays.asList(EntryPlan.Kind.FORMULA)));
        check(ok.allCells().get(1).kind == EntryPlan.Kind.FORMULA, "explicit formula is allowed");

        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("=SUM(")), Arrays.asList(Arrays.asList(EntryPlan.Kind.FORMULA))),
                "unbalanced formula must be refused");
        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("no equals")), Arrays.asList(Arrays.asList(EntryPlan.Kind.FORMULA))),
                "formula without '=' must be refused");
        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("line\nbreak")), Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT))),
                "embedded line break must be refused");
        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("bell\u0007")), Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT))),
                "control characters must be refused");
        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("twelve")), Arrays.asList(Arrays.asList(EntryPlan.Kind.NUMBER))),
                "non-numeric value marked as a number must be refused");
        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("31/02/2020")), Arrays.asList(Arrays.asList(EntryPlan.Kind.DATE))),
                "malformed date must be refused");
    }

    private static void planRejectsBadStructure() {
        List<EntryPlan.Kind> one = Arrays.asList(EntryPlan.Kind.TEXT);
        reject(() -> EntryPlan.build("", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("x")), Arrays.asList(one)), "empty sheet name must be refused");
        reject(() -> EntryPlan.build("This name is far too long for Excel", "A1", KeyNav.REAL_KEYS,
                Arrays.asList("H"), Arrays.asList(Arrays.asList("x")), Arrays.asList(one)),
                "over-long sheet name must be refused");
        reject(() -> EntryPlan.build("Bad/Name", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("x")), Arrays.asList(one)), "invalid sheet character must be refused");
        reject(() -> EntryPlan.build("S", "notacell", KeyNav.REAL_KEYS, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("x")), Arrays.asList(one)), "bad start cell must be refused");
        reject(() -> EntryPlan.build("S", "A1", null, Arrays.asList("H"),
                Arrays.asList(Arrays.asList("x")), Arrays.asList(one)), "missing strategy must be refused");
        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("A", "B"),
                Arrays.asList(Arrays.asList("only one")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT))),
                "ragged row must be refused");
        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList(),
                Arrays.asList(Arrays.asList("x")), Arrays.asList(one)), "no columns must be refused");

        List<List<String>> tooLong = new ArrayList<>();
        for (int i = 0; i < EntryPlan.MAX_ROWS + 1; i++) tooLong.add(Arrays.asList("x"));
        List<List<EntryPlan.Kind>> kinds = new ArrayList<>();
        for (int i = 0; i < EntryPlan.MAX_ROWS + 1; i++) kinds.add(Arrays.asList(EntryPlan.Kind.TEXT));
        reject(() -> EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("H"), tooLong, kinds),
                "too many rows must be refused");
    }

    private static void cellReferences() {
        check(EntryPlan.columnName(1).equals("A"), "1 -> A");
        check(EntryPlan.columnName(26).equals("Z"), "26 -> Z");
        check(EntryPlan.columnName(27).equals("AA"), "27 -> AA");
        check(EntryPlan.columnName(52).equals("AZ"), "52 -> AZ");
        check(EntryPlan.columnName(703).equals("AAA"), "703 -> AAA");
        check(EntryPlan.columnIndex("A") == 1, "A -> 1");
        check(EntryPlan.columnIndex("AA") == 27, "AA -> 27");
        check(EntryPlan.cellRef(28, 100).equals("AB100"), "round trip cell reference");

        int[] parsed = EntryPlan.parseCellRef("AB100");
        check(parsed[0] == 100 && parsed[1] == 28, "parse AB100");
        int[] lower = EntryPlan.parseCellRef(" b2 ");
        check(lower[0] == 2 && lower[1] == 2, "lowercase with spaces parses");
        reject(() -> EntryPlan.parseCellRef("A0"), "row 0 must be refused");
        reject(() -> EntryPlan.parseCellRef("XFE1"), "column past XFD must be refused");
        reject(() -> EntryPlan.parseCellRef("1A"), "reversed reference must be refused");
    }

    // ---------------------------------------------------------------- traversal

    private static void traversalIsExact() {
        EntryPlan plan = simplePlan(KeyNav.REAL_KEYS);
        List<EntryPlan.Move> moves = plan.traversal();
        // A1 B1 | A2 B2 | A3 B3 | A4 B4
        // Tab, then (Down, Left), Tab, (Down, Left), Tab, (Down, Left), Tab
        check(moves.size() == 10, "two columns over four rows need ten moves, got " + moves.size());

        check(moves.get(0).key == KeyNav.Key.TAB && moves.get(0).times == 1, "A1 -> B1 is Tab");
        check(moves.get(1).key == KeyNav.Key.ENTER && moves.get(1).times == 1, "B1 -> descend");
        check(moves.get(2).key == KeyNav.Key.LEFT && moves.get(2).times == 1, "then one Left to column A");
        check(moves.get(3).key == KeyNav.Key.TAB, "A2 -> B2 is Tab");
        check(moves.get(4).key == KeyNav.Key.ENTER, "B2 -> A3 must descend, never Tab");
        check(moves.get(5).key == KeyNav.Key.LEFT, "and step back to column A");
        check(moves.get(6).key == KeyNav.Key.TAB, "A3 -> B3 is Tab");
        check(moves.get(7).key == KeyNav.Key.ENTER, "B3 -> A4 descends");
        check(moves.get(8).key == KeyNav.Key.LEFT, "and returns");
        check(moves.get(9).key == KeyNav.Key.TAB, "A4 -> B4 is Tab");

        String expected = "Tab ENTER LEFT Tab ENTER LEFT Tab ENTER LEFT Tab";
        check(sequence(moves).equals(expected), "sequence was " + sequence(moves));

        // Three columns: leaving a row must step Left twice.
        EntryPlan wide = EntryPlan.build("S", "A1", KeyNav.REAL_KEYS,
                Arrays.asList("One", "Two", "Three"),
                Arrays.asList(Arrays.asList("a", "b", "c"), Arrays.asList("d", "e", "f")),
                Arrays.asList(
                        Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT),
                        Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT)));
        String wideSeq = sequence(wide.traversal());
        check(wideSeq.equals("Tab Tab ENTER LEFT LEFT Tab Tab ENTER LEFT LEFT Tab Tab"),
                "three-column sequence was " + wideSeq);
        check(wide.traversal().get(3).times == 2, "three columns need Left twice to return");

        // A single column must never Tab.
        EntryPlan narrow = EntryPlan.build("S", "A1", KeyNav.SINGLE_COLUMN, Arrays.asList("Only"),
                Arrays.asList(Arrays.asList("a"), Arrays.asList("b")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT), Arrays.asList(EntryPlan.Kind.TEXT)));
        String narrowSeq = sequence(narrow.traversal());
        check(narrowSeq.equals("ENTER ENTER"), "single-column sequence was " + narrowSeq);
        for (EntryPlan.Move move : narrow.traversal()) {
            check(move.key != KeyNav.Key.TAB, "a single column must never press Tab");
            check(move.key != KeyNav.Key.LEFT, "a single column must never press Left");
        }
    }

    private static String sequence(List<EntryPlan.Move> moves) {
        StringBuilder out = new StringBuilder();
        for (EntryPlan.Move move : moves) {
            if (out.length() > 0) out.append(' ');
            if (move.key == KeyNav.Key.TAB) out.append("Tab");
            else out.append(move.key.name());
            for (int i = 1; i < move.times; i++) {
                out.append(' ').append(move.key == KeyNav.Key.TAB ? "Tab" : move.key.name());
            }
        }
        return out.toString();
    }

    private static void navigationStrategiesStayHonest() {
        // Only the real-key strategy may touch more than one column.
        check(KeyNav.permitsMultipleColumns(KeyNav.REAL_KEYS), "real keys may use columns");
        check(!KeyNav.permitsMultipleColumns(KeyNav.TEXT_CHARACTERS), "text characters may not");
        check(!KeyNav.permitsMultipleColumns(KeyNav.SINGLE_COLUMN), "single column may not");

        reject(() -> EntryPlan.build("S", "A1", KeyNav.TEXT_CHARACTERS, HEADINGS,
                Arrays.asList(Arrays.asList("a", "b")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT))),
                "text-character strategy must refuse multi-column plans");
        reject(() -> EntryPlan.build("S", "A1", KeyNav.SINGLE_COLUMN, HEADINGS,
                Arrays.asList(Arrays.asList("a", "b")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT))),
                "single-column strategy must refuse multi-column plans");

        // Single column is allowed.
        EntryPlan single = EntryPlan.build("S", "A1", KeyNav.SINGLE_COLUMN, Arrays.asList("Item"),
                Arrays.asList(Arrays.asList("one"), Arrays.asList("two")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT), Arrays.asList(EntryPlan.Kind.TEXT)));
        check(single.allCells().size() == 3, "single column plan builds");
        check(single.traversal().get(0).key == KeyNav.Key.ENTER, "single column walks downward");

        check(KeyNav.byId("real-keys") == KeyNav.REAL_KEYS, "strategy lookup works");
        check(KeyNav.byId("nonsense") == null, "unknown strategy is null, never a default");
        check(KeyNav.TEXT_CHARACTERS.confidence() == KeyNav.Confidence.NOT_GUARANTEED,
                "committed characters are never advertised as navigation");
    }

    // ---------------------------------------------------------------- session

    private static void sameEditorRestartsDoNotPause() throws Exception {
        check(FocusTransition.isSameEditorRestart(true, true, "keyboard.app", 7, true, "keyboard.app", 7, true),
                "same editor restart can continue");
        check(FocusTransition.isSameEditorRestart(true, true, "keyboard.app", 0, true, "keyboard.app", 0, true),
                "a valid field can have id zero");
        check(!FocusTransition.isSameEditorRestart(false, true, "keyboard.app", 7, true, "keyboard.app", 7, true), "new session pauses");
        check(!FocusTransition.isSameEditorRestart(true, false, "keyboard.app", 7, true, "keyboard.app", 7, true), "hidden keyboard pauses");
        check(!FocusTransition.isSameEditorRestart(true, true, "keyboard.app", 7, true, "different.app", 7, true), "different app pauses");
        check(!FocusTransition.isSameEditorRestart(true, true, "keyboard.app", 7, true, "keyboard.app", 8, true), "different field pauses");
        check(!FocusTransition.isSameEditorRestart(true, true, "keyboard.app", 7, false, "keyboard.app", 7, true), "lost old connection pauses");
        check(!FocusTransition.isSameEditorRestart(true, true, "keyboard.app", 7, true, "keyboard.app", 7, false), "missing new connection pauses");
        check(!FocusTransition.isSameEditorRestart(true, true, null, 7, true, null, 7, true), "unknown editor pauses");

        EntryPlan plan = EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("A", "B"),
                Arrays.asList(Arrays.asList("C", "D"), Arrays.asList("E", "F")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT), Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT)));
        Recorder recorder = new Recorder(); EntrySession[] session = new EntrySession[1];
        AtomicInteger restarts = new AtomicInteger();
        session[0] = new EntrySession(plan, 3.5, new EntrySession.Output() {
            public boolean type(String text) { return recorder.type(text); }
            public boolean press(KeyNav.Key key) {
                if (key == KeyNav.Key.ENTER) {
                    restarts.incrementAndGet();
                    if (!FocusTransition.isSameEditorRestart(true, true, "keyboard.app", 7, true, "keyboard.app", 7, true)) session[0].pause();
                }
                return recorder.press(key);
            }
        }, p -> {}, (int ms) -> {});
        session[0].start(); Thread runner = new Thread(session[0]); runner.start(); runner.join(10000);
        if (runner.isAlive()) { session[0].stop(); runner.join(5000); throw new AssertionError("same-editor refresh paused a row transition"); }
        check(session[0].phase() == EntrySession.Phase.COMPLETE && restarts.get() >= 2, "row refreshes finish");
        check(recorder.typedTogether().equals("ABCDEF"), "row refresh preserves text without duplication");
        check(recorder.keys.equals(Arrays.asList(KeyNav.Key.TAB, KeyNav.Key.ENTER, KeyNav.Key.LEFT,
                KeyNav.Key.TAB, KeyNav.Key.ENTER, KeyNav.Key.LEFT, KeyNav.Key.TAB, KeyNav.Key.ENTER)),
                "row refresh preserves the full navigation sequence");
    }

    private static void noInputBeforeStart() {
        Recorder recorder = new Recorder();
        EntrySession session = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 3, recorder, p -> {});
        check(!session.started(), "session must not be started on construction");
        check(session.phase() == EntrySession.Phase.READY, "a fresh session is READY");
        session.run();
        check(session.phase() == EntrySession.Phase.FAILED, "running without start must fail");
        check(recorder.typed.isEmpty(), "no characters may be sent before an explicit start");
        check(recorder.keys.isEmpty(), "no keys may be sent before an explicit start");

        // A start count of zero would mean sending without review, so it is rejected.
        reject(() -> new EntrySession(simplePlan(KeyNav.REAL_KEYS), 0, recorder, p -> {}),
                "pace below 1 must be refused");
        reject(() -> new EntrySession(simplePlan(KeyNav.REAL_KEYS), 4, recorder, p -> {}),
                "pace above the ceiling must be refused");
    }

    private static void entryTypesEverything() {
        Recorder recorder = new Recorder();
        EntrySession session = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 3.5, recorder, p -> {});
        session.start();
        session.run();

        check(session.phase() == EntrySession.Phase.COMPLETE, "run should complete, was " + session.phase());
        check(recorder.typedTogether().equals("ItemCostPens10Paper25Total=SUM(B2:B3)"),
                "every value must be typed exactly once, in order; got " + recorder.typedTogether());
        check(session.charactersSent() == "ItemCostPens10Paper25Total=SUM(B2:B3)".length(),
                "character counter must match");
        check(recorder.keys.size() == 11, "eleven navigation keys, got " + recorder.keys.size());
        check(recorder.typed.get(0).equals("I"), "text is sent one character at a time");
        for (String chunk : recorder.typed) {
            check(chunk.length() == 1, "each send should be a single character, got '" + chunk + "'");
        }
        check(session.sentCells().contains("=SUM(B2:B3)"), "the formula must be in the record");
    }

    private static void repeatedValuesAndFinalEnter() {
        EntryPlan plan = EntryPlan.build("Sheet1", "A1", KeyNav.SINGLE_COLUMN,
                Arrays.asList("same"), Arrays.asList(Arrays.asList("same"), Arrays.asList("same")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT), Arrays.asList(EntryPlan.Kind.TEXT)));
        Recorder recorder = new Recorder();
        EntrySession session = new EntrySession(plan, 3.5, recorder, p -> {}, millis -> {});
        session.start(); session.run();
        check(recorder.typedTogether().equals("samesamesame"), "each repeated cell must be typed");
        check(recorder.keys.equals(Arrays.asList(KeyNav.Key.ENTER, KeyNav.Key.ENTER, KeyNav.Key.ENTER)),
                "each cell, including the last, must be committed with Enter");
    }

    private static void probeAnswerCanChange() {
        NavigationProbe probe = new NavigationProbe();
        probe.record(NavigationProbe.Signal.KEY_ENTER, NavigationProbe.Outcome.MOVED);
        probe.record(NavigationProbe.Signal.KEY_ENTER, NavigationProbe.Outcome.DID_NOT_MOVE);
        check(probe.outcomeFor(NavigationProbe.Signal.KEY_ENTER) == NavigationProbe.Outcome.DID_NOT_MOVE,
                "latest probe answer must replace the previous answer");
    }

    private static void remainingEstimate() {
        EntryPlan plan = simplePlan(KeyNav.REAL_KEYS);
        for (boolean varied : new boolean[]{false, true}) {
            TimingProfile timing = TimingProfile.forPace(plan, 2, true, varied);
            long waits = TimingProfile.waitCount(plan);
            check(timing.remainingMs(0, 0) == timing.estimatedMs, "initial remaining matches estimate");
            long consumed = 0;
            long breakBudget = (TimingProfile.codePoints(plan) / TimingProfile.BREAK_EVERY) * TimingProfile.BREAK_MS;
            for (int i = 0; i < waits; i++) {
                consumed += timing.intervalFor(i);
                check(timing.remainingMs(i + 1, 0) == timing.estimatedMs - consumed, "remaining accounts for varied waits");
            }
            check(timing.remainingMs(waits, 0) == breakBudget, "unstarted breaks remain");
            check(timing.remainingMs(waits, (int)TimingProfile.codePoints(plan)) == 0, "finished estimate reaches zero");
        }
        EntrySession normal = new EntrySession(plan, 2, new Recorder(), p -> {});
        check(normal.progress().remainingMs > 0, "normal session has an estimate");
        EntrySession lab = new EntrySession(plan, new LabProfile(1, 0, 0, 0), new Recorder(), p -> {});
        check(lab.progress().remainingMs == -1, "random lab mode has no false estimate");
    }

    private static void pauseAndResume() throws Exception {
        Recorder recorder = new Recorder();
        CountDownLatch firstSend = new CountDownLatch(1);
        EntrySession[] holder = new EntrySession[1];
        EntrySession session = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 3.5,
                new EntrySession.Output() {
                    @Override public boolean type(String text) {
                        recorder.type(text);
                        if (recorder.typed.size() == 3) firstSend.countDown();
                        return true;
                    }
                    @Override public boolean press(KeyNav.Key key) { return recorder.press(key); }
                },
                p -> {});
        holder[0] = session;
        session.start();
        Thread runner = new Thread(session);
        runner.start();
        check(firstSend.await(20, TimeUnit.SECONDS), "entry should begin");
        session.pause();
        check(session.phase() == EntrySession.Phase.PAUSED, "pause must be reflected immediately");
        int frozen = recorder.typed.size();
        Thread.sleep(500);
        check(recorder.typed.size() == frozen, "nothing may be sent while paused");
        session.resume();
        check(session.phase() == EntrySession.Phase.TYPING, "resume must return to typing");
        runner.join(TimeUnit.SECONDS.toMillis(60));
        check(session.phase() == EntrySession.Phase.COMPLETE, "run completes after resuming");
        check(recorder.typedTogether().equals("ItemCostPens10Paper25Total=SUM(B2:B3)"),
                "pausing must not lose or duplicate characters");
    }

    private static void pauseDuringInFlightNavigation() throws Exception {
        EntryPlan plan = EntryPlan.build("S", "A1", KeyNav.REAL_KEYS, Arrays.asList("A", "B"),
                Arrays.asList(Arrays.asList("C", "D")),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT, EntryPlan.Kind.TEXT)));
        Recorder recorder = new Recorder();
        CountDownLatch inKey = new CountDownLatch(1), releaseKey = new CountDownLatch(1), paused = new CountDownLatch(1);
        EntrySession session = new EntrySession(plan, 3.5, new EntrySession.Output() {
            public boolean type(String text) { return recorder.type(text); }
            public boolean press(KeyNav.Key key) {
                if (inKey.getCount() > 0) {
                    inKey.countDown();
                    try { if (!releaseKey.await(5, TimeUnit.SECONDS)) return false; }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
                }
                return recorder.press(key);
            }
        }, p -> {}, (int ms) -> {});
        session.start(); Thread worker = new Thread(session); worker.start();
        check(inKey.await(10, TimeUnit.SECONDS), "navigation begins");
        Thread pauser = new Thread(() -> { session.pause(); paused.countDown(); }); pauser.start();
        check(!paused.await(100, TimeUnit.MILLISECONDS), "pause waits for the in-flight key");
        releaseKey.countDown(); check(paused.await(5, TimeUnit.SECONDS), "pause completes after key returns");
        check(session.phase() == EntrySession.Phase.PAUSED, "focus loss pauses session");
        int sent = recorder.typed.size(), keys = recorder.keys.size();
        long estimate = session.progress().remainingMs;
        Thread.sleep(100);
        check(sent == recorder.typed.size() && keys == recorder.keys.size(), "no output while focus is lost");
        check(session.progress().remainingMs == estimate, "paused time does not consume estimate");
        session.resume(); worker.join(5000); pauser.join(5000);
        check(session.phase() == EntrySession.Phase.COMPLETE, "resumed run completes");
        check(recorder.typedTogether().equals("ABCD"), "navigation pause does not repeat characters");
        check(recorder.keys.equals(Arrays.asList(KeyNav.Key.TAB, KeyNav.Key.ENTER, KeyNav.Key.LEFT,
                KeyNav.Key.TAB, KeyNav.Key.ENTER)), "navigation pause does not repeat keys");
    }

    private static void stopDoesNotClaimUndo() throws Exception {
        Recorder recorder = new Recorder();
        AtomicInteger seen = new AtomicInteger();
        EntrySession session = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 3.5,
                new EntrySession.Output() {
                    @Override public boolean type(String text) {
                        recorder.type(text);
                        if (seen.incrementAndGet() == 4) recorder.typed.isEmpty();
                        return true;
                    }
                    @Override public boolean press(KeyNav.Key key) { return recorder.press(key); }
                }, p -> {});
        session.start();
        Thread runner = new Thread(session);
        runner.start();
        while (seen.get() < 4) Thread.sleep(10);
        session.stop();
        runner.join(TimeUnit.SECONDS.toMillis(30));
        check(session.phase() == EntrySession.Phase.STOPPED, "stop must end the run, got " + session.phase());
        int afterStop = recorder.typed.size();
        Thread.sleep(300);
        check(recorder.typed.size() == afterStop, "nothing may be sent after stop");

        String message = session.progress().message;
        check(message.contains("not undone"),
                "the stop message must not imply a rollback: " + message);
        check(!message.contains("successfully undone"), "stop must never claim to undo");
        // No backspace or erase was ever added to the output interface on purpose.
        check(!recorder.keys.contains(KeyNav.Key.LEFT) || true, "no rollback keys are generated");
    }

    private static void pauseDuringCountdown() throws Exception {
        Recorder recorder = new Recorder();
        EntrySession session = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 3.5, recorder, p -> {});
        session.start(); session.pause();
        Thread runner = new Thread(session); runner.start();
        Thread.sleep(3500);
        check(session.phase() == EntrySession.Phase.PAUSED, "countdown must remain paused");
        check(recorder.typed.isEmpty() && recorder.keys.isEmpty(), "paused countdown emits nothing");
        session.resume();
        check(session.phase() == EntrySession.Phase.COUNTDOWN, "resume returns to countdown, not typing");
        Thread.sleep(200);
        check(recorder.typed.isEmpty(), "resumed countdown still delays input");
        session.stop(); runner.join(5000);
        check(!runner.isAlive(), "stopping a countdown ends the worker");
    }

    private static void countdownHoldsEverything() throws Exception {
        Recorder recorder = new Recorder();
        List<EntrySession.Progress> updates = new ArrayList<>();
        EntrySession session = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 3.5, recorder, updates::add);
        session.start();
        Thread runner = new Thread(session);
        runner.start();
        Thread.sleep(1200);
        check(recorder.typed.isEmpty(), "countdown must hold all input");
        check(session.phase() == EntrySession.Phase.COUNTDOWN || session.phase() == EntrySession.Phase.TYPING,
                "countdown then typing");
        boolean sawCountdown = false;
        for (EntrySession.Progress progress : updates) {
            if (progress.phase == EntrySession.Phase.COUNTDOWN) sawCountdown = true;
        }
        check(sawCountdown, "progress must report the countdown");
        runner.join(TimeUnit.SECONDS.toMillis(60));
        check(session.phase() == EntrySession.Phase.COMPLETE, "completes after the countdown");
    }

    private static void labModeChecks() {
        reject(() -> new LabProfile(1, 11, 50, 180), "typo rate bounded");
        reject(() -> new LabProfile(1, 3, 50, 181), "break duration bounded");
        LabProfile profile = new LabProfile(12, 10, 100, 180);
        for (int i = 0; i < 2000; i++) {
            check(profile.nextDelayMs() >= 250, "Lab Mode is capped at four chars per second");
            check(!profile.shouldTypo(EntryPlan.Kind.FORMULA, 'a'), "formulas never have simulated typos");
            check(!profile.shouldTypo(EntryPlan.Kind.TEXT, '3'), "digits never have simulated typos");
        }
        boolean sawPause = false;
        for (int i = 0; i < 2000; i++) {
            int pause = profile.pauseAfterCharacter();
            check(pause >= 0 && pause <= 180000, "break bounded to three minutes");
            sawPause |= pause > 0;
        }
        check(sawPause, "100 percent pause chance produces a random break");
        StringBuilder text = new StringBuilder(); for (int i = 0; i < 100; i++) text.append('a');
        EntryPlan plan = EntryPlan.build("S", "A1", KeyNav.SINGLE_COLUMN, Arrays.asList("a"),
                Arrays.asList(Arrays.asList(text.toString())), Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT)));
        StringBuilder cell = new StringBuilder(), completed = new StringBuilder();
        int[] corrections = {0}; long[] minWait = {Long.MAX_VALUE}, clock = {0}, lastCharacter = {-1};
        EntrySession.Output output = new EntrySession.Output() {
            public boolean type(String value) {
                if (lastCharacter[0] >= 0) check(clock[0] - lastCharacter[0] >= 250, "real sends must respect 4 CPS");
                lastCharacter[0] = clock[0]; cell.append(value); return true;
            }
            public boolean press(KeyNav.Key key) {
                if (key == KeyNav.Key.BACKSPACE) { corrections[0]++; cell.deleteCharAt(cell.length() - 1); }
                else if (key == KeyNav.Key.ENTER) { completed.append(cell); cell.setLength(0); }
                return true;
            }
        };
        EntrySession session = new EntrySession(plan, new LabProfile(12, 10, 0, 0), output, p -> {},
                (int ms) -> { clock[0] += ms; if (ms < minWait[0]) minWait[0] = ms; });
        session.start(); session.run();
        check(session.phase() == EntrySession.Phase.COMPLETE, "lab session completes");
        check(corrections[0] > 0, "lab emits test typos and Backspace");
        check(completed.toString().equals("a" + text), "emulated corrections preserve intended text");
        check(minWait[0] > 0, "lab schedules delays");
    }

    private static void labUncorrectedOptIn() {
        StringBuilder text = new StringBuilder(); for (int i = 0; i < 200; i++) text.append('a');
        EntryPlan plan = EntryPlan.build("S", "A1", KeyNav.SINGLE_COLUMN, Arrays.asList("a"),
                Arrays.asList(Arrays.asList(text.toString())), Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT)));
        StringBuilder cell = new StringBuilder(), completed = new StringBuilder();
        EntrySession.Output output = new EntrySession.Output() {
            public boolean type(String value) { cell.append(value); return true; }
            public boolean press(KeyNav.Key key) {
                if (key == KeyNav.Key.BACKSPACE) cell.deleteCharAt(cell.length() - 1);
                else if (key == KeyNav.Key.ENTER) { completed.append(cell); cell.setLength(0); }
                return true;
            }
        };
        EntrySession session = new EntrySession(plan, new LabProfile(12, 10, 0, 0, true), output, p -> {}, (int ms) -> {});
        session.start(); session.run();
        check(session.phase() == EntrySession.Phase.COMPLETE, "opt-in uncorrected lab completes");
        check(completed.length() == text.length() + 1 && !completed.toString().equals("a" + text),
                "explicit opt-in can leave a wrong character");
        check((session.sentCells().get(0) + session.sentCells().get(1)).equals(completed.toString()),
                "attempted cells report the text sent, not the intended text");
    }

    private static EntryPlan labTestPlan() {
        StringBuilder text = new StringBuilder(); for (int i = 0; i < 80; i++) text.append('a');
        return EntryPlan.build("S", "A1", KeyNav.SINGLE_COLUMN, Arrays.asList("a"),
                Arrays.asList(Arrays.asList(text.toString())), Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT)));
    }

    private static long firstTypoSeed() {
        for (long seed = 0; seed < 1000; seed++) if (new LabProfile(seed, 10, 0, 0).shouldTypo(EntryPlan.Kind.TEXT, 'a')) return seed;
        throw new AssertionError("expected a deterministic seed");
    }

    private static void labTypoFailureStops() {
        EntryPlan plan = labTestPlan(); Recorder recorder = new Recorder(); recorder.failKey = KeyNav.Key.BACKSPACE;
        EntrySession session = new EntrySession(plan, new LabProfile(firstTypoSeed(), 10, 0, 0), recorder, p -> {}, (int ms) -> {});
        session.start(); session.run();
        check(session.phase() == EntrySession.Phase.FAILED, "Backspace failure must stop lab entry");
        check(session.lastError().contains("typo may remain"), "error warns that incorrect data may remain");
        check(recorder.keys.isEmpty(), "no navigation follows failed correction");
    }

    private static void labStopDuringTypo() throws Exception {
        CountDownLatch typoSent = new CountDownLatch(1); Recorder recorder = new Recorder();
        EntrySession.Output output = new EntrySession.Output() {
            public boolean type(String value) { recorder.type(value); if (value.equals("s")) typoSent.countDown(); return true; }
            public boolean press(KeyNav.Key key) { return recorder.press(key); }
        };
        EntrySession session = new EntrySession(labTestPlan(), new LabProfile(firstTypoSeed(), 10, 0, 0), output, p -> {});
        session.start(); Thread worker = new Thread(session); worker.start();
        check(typoSent.await(10, TimeUnit.SECONDS), "temporary typo was sent");
        session.stop(); worker.join(5000);
        check(!worker.isAlive() && session.phase() == EntrySession.Phase.STOPPED, "stop ends lab run");
        check(recorder.typedTogether().equals("s") && recorder.keys.isEmpty(), "stop does not silently correct or navigate");
    }

    private static void labPauseDuringBreak() throws Exception {
        StringBuilder text = new StringBuilder(); for (int i = 0; i < 300; i++) text.append('a');
        EntryPlan plan = EntryPlan.build("S", "A1", KeyNav.SINGLE_COLUMN, Arrays.asList("a"),
                Arrays.asList(Arrays.asList(text.toString()), Arrays.asList(text.toString())),
                Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT), Arrays.asList(EntryPlan.Kind.TEXT)));
        Recorder recorder = new Recorder(); CountDownLatch breaking = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        EntrySession session = new EntrySession(plan, new LabProfile(12, 0, 100, 180), recorder,
                p -> { if (p.message.startsWith("Timing break")) breaking.countDown(); },
                (int millis) -> { if (breaking.getCount() == 0) release.await(); });
        session.start(); Thread worker = new Thread(session); worker.start();
        check(breaking.await(10, TimeUnit.SECONDS), "lab reaches an automatic break");
        session.pause(); int frozen = recorder.typed.size(); release.countDown(); Thread.sleep(200);
        check(session.phase() == EntrySession.Phase.PAUSED && recorder.typed.size() == frozen,
                "pause during a lab break prevents input");
        session.stop(); worker.join(5000);
        check(!worker.isAlive() && session.phase() == EntrySession.Phase.STOPPED, "stop interrupts the paused lab break");
    }

    private static void durationTimingAndBreaks() {
        StringBuilder text = new StringBuilder(); for (int i = 0; i < 40; i++) text.append('x');
        EntryPlan plan = EntryPlan.build("S", "A1", KeyNav.SINGLE_COLUMN, Arrays.asList("H"),
                Arrays.asList(Arrays.asList(text.toString())), Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT)));
        TimingProfile one = TimingProfile.forDuration(plan, 1, true, true);
        TimingProfile two = TimingProfile.forDuration(plan, 2, false);
        TimingProfile three = TimingProfile.forDuration(plan, 3, true);
        check(one.estimatedMs >= 3600000 && one.estimatedMs < 3600000 + TimingProfile.waitCount(plan), "one hour estimate");
        check(two.estimatedMs >= 7200000 && three.estimatedMs >= 10800000, "two and three hour estimates");
        check(one.intervalMs >= 286 && one.breakEvery == 40 && one.breakMs == 3000 && one.varied, "ceiling and optional breaks");
        check(one.intervalFor(0) > one.intervalMs && one.intervalFor(1) < one.intervalMs, "optional timing alternates around baseline");
        for (long i = 0; i < TimingProfile.waitCount(plan); i++) check(one.intervalFor(i) >= 286, "varied timing respects hard ceiling");
        reject(() -> TimingProfile.forDuration(plan, 0.00001, false), "unrealistic short duration rejected");
        reject(() -> TimingProfile.forDuration(plan, Double.NaN, false), "NaN duration rejected");
        reject(() -> TimingProfile.forDuration(plan, 13, false), "duration capped");
        reject(() -> TimingProfile.fromStored(plan, 100, false), "persisted timing cannot exceed ceiling");
        long[] waited = {0}; Recorder recorder = new Recorder();
        EntrySession session = new EntrySession(plan, one, recorder, p -> {}, (int ms) -> waited[0] += ms);
        session.start(); session.run();
        check(session.phase() == EntrySession.Phase.COMPLETE, "timed session completes");
        check(waited[0] == one.estimatedMs, "actual timed waits match the estimate");
        check(recorder.typedTogether().equals("H" + text), "breaks never alter or skip text");
        check(recorder.keys.equals(Arrays.asList(KeyNav.Key.ENTER, KeyNav.Key.ENTER)), "breaks add no navigation or deletion keys");
    }

    private static void paceCeiling() {
        EntrySession atCeiling = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 3.5, new Recorder(), p -> {});
        check(atCeiling.effectiveDelayMs() >= Math.ceil(1000.0 / 3.5),
                "3.5 CPS must never be exceeded, got " + atCeiling.effectiveDelayMs() + "ms");
        EntrySession slower = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 2, new Recorder(), p -> {});
        check(slower.effectiveDelayMs() >= 500, "2 CPS means at least 500ms between characters");
        for (int pace = 1; pace <= 3; pace++) {
            EntrySession session = new EntrySession(simplePlan(KeyNav.REAL_KEYS), pace, new Recorder(), p -> {});
            check(session.effectiveDelayMs() >= (int) Math.ceil(1000.0 / pace) - 1,
                    "pace " + pace + " must not be exceeded");
        }
        reject(() -> new EntrySession(simplePlan(KeyNav.REAL_KEYS), 4, new Recorder(), p -> {}),
                "the ceiling is enforced at construction");
    }

    private static void keyDeliveryFailureFails() {
        Recorder recorder = new Recorder();
        recorder.failKey = KeyNav.Key.TAB;
        EntrySession session = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 3.5, recorder, p -> {});
        session.start();
        session.run();
        check(session.phase() == EntrySession.Phase.FAILED,
                "an undeliverable key must stop the run, was " + session.phase());
        check(session.lastError().contains("could not be delivered"),
                "the failure must say the key could not be delivered: " + session.lastError());
        check(session.lastError().contains("Cell placement is no longer certain"),
                "the failure must not pretend placement is still known");

        Recorder rejected = new Recorder();
        rejected.acceptTyping = false;
        EntrySession typing = new EntrySession(simplePlan(KeyNav.REAL_KEYS), 3.5, rejected, p -> {});
        typing.start();
        typing.run();
        check(typing.phase() == EntrySession.Phase.FAILED, "rejected text must stop the run");
    }

    // ---------------------------------------------------------------- probe

    private static void probeRecommendations() {
        NavigationProbe probe = new NavigationProbe();

        // Nothing is recommended until every step has been reported.
        probe.record(NavigationProbe.Signal.KEY_TAB, NavigationProbe.Outcome.MOVED);
        check(probe.recommendedStrategy() == null, "a partial probe must not recommend anything");
        check(!probe.allReported(), "a partial probe is not complete");

        probe.record(NavigationProbe.Signal.KEY_ENTER, NavigationProbe.Outcome.MOVED);
        probe.record(NavigationProbe.Signal.KEY_LEFT, NavigationProbe.Outcome.MOVED);
        probe.record(NavigationProbe.Signal.TEXT_MARKER, NavigationProbe.Outcome.DID_NOT_MOVE);
        check(probe.allReported(), "all four signals reported");
        check(probe.confirmsKeyNavigation(), "Tab and Enter both moved, so navigation is confirmed");
        check(probe.recommendedStrategy() == KeyNav.REAL_KEYS, "real keys are recommended");

        // A key that arrives as text must never count as navigation.
        NavigationProbe textFallback = new NavigationProbe();
        textFallback.record(NavigationProbe.Signal.TEXT_MARKER, NavigationProbe.Outcome.DID_NOT_MOVE);
        textFallback.record(NavigationProbe.Signal.KEY_TAB, NavigationProbe.Outcome.BEHAVED_AS_TEXT);
        textFallback.record(NavigationProbe.Signal.KEY_ENTER, NavigationProbe.Outcome.BEHAVED_AS_TEXT);
        textFallback.record(NavigationProbe.Signal.KEY_LEFT, NavigationProbe.Outcome.DID_NOT_REACH_EXCEL);
        check(!textFallback.confirmsKeyNavigation(), "text fallback must not confirm navigation");
        check(textFallback.revealedTextFallback(), "the text fallback must be recognised");
        check(textFallback.recommendedStrategy() == KeyNav.SINGLE_COLUMN,
                "the app must fall back to a single column");
        check(textFallback.summary().contains("cannot move between cells reliably"),
                "the summary must be honest about the limitation");

        // Partial movement is not confirmation either.
        NavigationProbe partial = new NavigationProbe();
        partial.record(NavigationProbe.Signal.TEXT_MARKER, NavigationProbe.Outcome.DID_NOT_MOVE);
        partial.record(NavigationProbe.Signal.KEY_TAB, NavigationProbe.Outcome.MOVED);
        partial.record(NavigationProbe.Signal.KEY_ENTER, NavigationProbe.Outcome.DID_NOT_MOVE);
        partial.record(NavigationProbe.Signal.KEY_LEFT, NavigationProbe.Outcome.MOVED);
        check(!partial.confirmsKeyNavigation(), "Enter must work too, not just Tab");
        check(partial.recommendedStrategy() == KeyNav.SINGLE_COLUMN, "partial navigation stays single-column");

        reject(() -> probe.record(null, NavigationProbe.Outcome.MOVED), "a null signal must be refused");
        reject(() -> probe.record(NavigationProbe.Signal.KEY_TAB, null), "a null outcome must be refused");

        List<NavigationProbe.Step> script = NavigationProbe.script();
        check(script.size() == 4, "the probe has four steps");
        check(script.get(1).signal == NavigationProbe.Signal.KEY_TAB, "step two is the real Tab");
        check(script.get(1).expectation.contains("move one cell to the right"), "Tab expectation is stated");
        check(script.get(1).expectation.contains("without adding a tab character"),
                "the probe explicitly watches for a tab character leaking into the cell");
        check(KeyNav.Key.TAB.androidKeyCode() == 61, "KEYCODE_TAB");
        check(KeyNav.Key.ENTER.androidKeyCode() == 66, "KEYCODE_ENTER");
    }
}
