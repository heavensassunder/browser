package app.excelpilot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A reviewed, deterministic spreadsheet entry plan.
 *
 * This is the only structure the input layer is ever allowed to act on. It is
 * built from explicit values, validated, and then previewed to the user before a
 * single keystroke is sent. Nothing here guesses: a cell is a formula only when it
 * was explicitly declared as one.
 */
final class EntryPlan {

    /** Cell kinds the user can declare. Text is never silently promoted to a formula. */
    enum Kind {
        TEXT,
        NUMBER,
        DATE,
        FORMULA
    }

    /** One planned cell. */
    static final class Cell {
        final String ref;
        final Kind kind;
        final String value;

        Cell(String ref, Kind kind, String value) {
            this.ref = ref;
            this.kind = kind;
            this.value = value;
        }

        /** Exactly the characters that will be committed to Excel for this cell. */
        String typed() {
            return value;
        }

        @Override public String toString() {
            return ref + "=" + kind + "(" + value + ")";
        }
    }

    /** One way of moving between cells, with the keystrokes it implies. */
    static final class Move {
        final KeyNav.Key key;
        final int times;
        final String reason;

        Move(KeyNav.Key key, int times, String reason) {
            this.key = key;
            this.times = times;
            this.reason = reason;
        }

        KeyNav.Step asStep() {
            return new KeyNav.Step(key, times);
        }

        @Override public String toString() {
            return times == 1 ? key.label() : key.label() + "\u00d7" + times;
        }
    }

    static final int MAX_ROWS = 10000;
    static final int MAX_COLUMNS = 256;
    static final int MAX_CELLS = 50000;
    static final int MAX_CELL_CHARS = 2000;
    static final int MAX_TOTAL_CHARS = 2000000;

    private static final Pattern SHEET_NAME = Pattern.compile("[A-Za-z0-9 _&()'-]{1,31}");
    private static final Pattern CELL_REF = Pattern.compile("([A-Z]{1,3})([1-9][0-9]{0,6})");
    private static final Pattern COLUMN_LETTERS = Pattern.compile("[A-Z]{1,3}");

    private final String sheetName;
    private final String startRef;
    private final int startRow;
    private final int startColumn;
    private final KeyNav.Strategy strategy;
    private final List<String> headings;
    private final List<List<Cell>> rows;
    private final List<Cell> headingCells;
    private final List<Cell> flatCells;
    private final int characterCount;

    private EntryPlan(String sheetName, String startRef, int startRow, int startColumn,
                      KeyNav.Strategy strategy, List<String> headings, List<List<Cell>> rows) {
        this.sheetName = sheetName;
        this.startRef = startRef;
        this.startRow = startRow;
        this.startColumn = startColumn;
        this.strategy = strategy;
        this.headings = headings;
        this.rows = rows;
        List<Cell> header = new ArrayList<>();
        int count = 0;
        for (int c = 0; c < headings.size(); c++) {
            header.add(new Cell(cellRef(startColumn + c, startRow), Kind.TEXT, headings.get(c)));
            count += headings.get(c).length();
        }
        for (List<Cell> row : rows) for (Cell cell : row) count += cell.value.length();
        this.characterCount = count;
        this.headingCells = Collections.unmodifiableList(header);
        this.flatCells = Collections.unmodifiableList(new java.util.AbstractList<Cell>() {
            @Override public int size() { return headings.size() * (rows.size() + 1); }
            @Override public Cell get(int index) {
                if (index < 0 || index >= size()) throw new IndexOutOfBoundsException();
                return index < headings.size() ? headingCells.get(index)
                        : rows.get(index / headings.size() - 1).get(index % headings.size());
            }
        });
    }

    /**
     * Build and validate a plan.
     *
     * @param headings column headings, written across the start row
     * @param rawRows  row data; each row must have exactly one value per heading
     * @param kinds    one kind per value, in the same nested order as rawRows
     */
    static EntryPlan build(String sheetName, String startRef, KeyNav.Strategy strategy,
                           List<String> headings, List<List<String>> rawRows, List<List<Kind>> kinds) {
        if (strategy == null) throw new IllegalArgumentException("Choose a navigation strategy first.");
        String name = requireSheetName(sheetName);
        if (headings == null || headings.isEmpty()) throw new IllegalArgumentException("The plan needs at least one column.");
        if (headings.size() > MAX_COLUMNS) throw new IllegalArgumentException("Plans are limited to " + MAX_COLUMNS + " columns.");
        if (rawRows == null) throw new IllegalArgumentException("The plan needs row data.");
        if (rawRows.size() > MAX_ROWS) throw new IllegalArgumentException("Plans are limited to " + MAX_ROWS + " rows.");
        if (rawRows.isEmpty() && headings.isEmpty()) throw new IllegalArgumentException("The plan is empty.");
        if (kinds == null || kinds.size() != rawRows.size()) throw new IllegalArgumentException("Every row needs a kind for each value.");

        if (!KeyNav.permitsMultipleColumns(strategy) && headings.size() > 1) {
            throw new IllegalArgumentException("This navigation strategy cannot move across columns. "
                    + "Use a single column, or confirm real Tab/Enter key navigation in the probe first.");
        }

        int[] origin = parseCellRef(startRef);
        int startRow = origin[0];
        int startColumn = origin[1];
        int columns = headings.size();

        String headingSanitized;
        long charCount = 0;
        for (int i = 0; i < columns; i++) {
            headingSanitized = textOf(headings.get(i), "heading " + (i + 1));
            charCount += headingSanitized.length();
            if (headingSanitized.length() > MAX_CELL_CHARS) {
                throw new IllegalArgumentException("Heading " + (i + 1) + " is longer than " + MAX_CELL_CHARS + " characters.");
            }
        }

        long totalCells = (long) columns * (rawRows.size() + 1);
        if (totalCells > MAX_CELLS) throw new IllegalArgumentException("Plans are limited to " + MAX_CELLS + " cells.");

        if (startColumn + columns - 1 > 16384) throw new IllegalArgumentException("The plan runs past the last Excel column.");
        if (startRow + rawRows.size() > 1048576) throw new IllegalArgumentException("The plan runs past the last Excel row.");

        List<List<Cell>> rows = new ArrayList<>();
        for (int r = 0; r < rawRows.size(); r++) {
            List<String> values = rawRows.get(r);
            List<Kind> rowKinds = kinds.get(r);
            if (values == null) throw new IllegalArgumentException("Row " + (r + 1) + " is missing.");
            if (values.size() != columns) {
                throw new IllegalArgumentException("Row " + (r + 1) + " has " + values.size()
                        + " values but the plan has " + columns + " columns.");
            }
            if (rowKinds == null || rowKinds.size() != columns) {
                throw new IllegalArgumentException("Row " + (r + 1) + " needs one kind per column.");
            }
            List<Cell> cells = new ArrayList<>();
            for (int c = 0; c < columns; c++) {
                String ref = cellRef(startColumn + c, startRow + 1 + r);
                Cell next = cell(ref, rowKinds.get(c), values.get(c));
                charCount += next.value.length();
                if (charCount > MAX_TOTAL_CHARS) throw new IllegalArgumentException("The plan exceeds " + MAX_TOTAL_CHARS + " characters; split it into smaller plans.");
                cells.add(next);
            }
            rows.add(Collections.unmodifiableList(cells));
        }

        return new EntryPlan(name, cellRef(startColumn, startRow), startRow, startColumn, strategy,
                Collections.unmodifiableList(new ArrayList<>(headings)),
                Collections.unmodifiableList(rows));
    }

    private static Cell cell(String ref, Kind kind, String raw) {
        if (kind == null) throw new IllegalArgumentException("Cell " + ref + " has no declared kind.");
        if (raw == null) throw new IllegalArgumentException("Cell " + ref + " has no value.");
        if (raw.length() > MAX_CELL_CHARS) {
            throw new IllegalArgumentException("Cell " + ref + " is longer than " + MAX_CELL_CHARS + " characters.");
        }
        if (raw.indexOf('\n') >= 0 || raw.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Cell " + ref + " contains a line break; enter it in Excel manually.");
        }
        switch (kind) {
            case NUMBER:
                return new Cell(ref, kind, requireNumber(ref, raw));
            case DATE:
                return new Cell(ref, kind, requireDate(ref, raw));
            case FORMULA:
                return new Cell(ref, kind, requireFormula(ref, raw));
            case TEXT:
            default:
                return new Cell(ref, kind, textOf(raw, "cell " + ref));
        }
    }

    /**
     * Text is committed verbatim. A leading '=' is refused rather than rewritten,
     * because rewriting would silently change what the user asked for.
     */
    private static String textOf(String raw, String where) {
        if (raw == null) return "";
        if (raw.startsWith("=")) {
            throw new IllegalArgumentException(where + " starts with '='. "
                    + "Mark it as a formula, or remove the '=' if it is meant to be text.");
        }
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\n' || ch == '\r') throw new IllegalArgumentException(where + " contains a line break.");
            if (ch < 0x20) throw new IllegalArgumentException(where + " contains a control character.");
        }
        return raw;
    }

    private static String requireNumber(String ref, String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        String normalized = trimmed.replace(",", "").replace("\u00a0", "");
        try {
            new java.math.BigDecimal(normalized);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException("Cell " + ref + " is marked as a number but is not numeric: " + trimmed);
        }
        return trimmed;
    }

    private static final Pattern ISO_DATE = Pattern.compile("([0-9]{4})-([0-9]{2})-([0-9]{2})");
    private static final Pattern SLASH_DATE = Pattern.compile("([0-9]{1,2})/([0-9]{1,2})/([0-9]{4})");

    /** Dates are committed as text in the format the user typed; Excel decides how to read them. */
    private static String requireDate(String ref, String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return "";
        Matcher iso = ISO_DATE.matcher(trimmed);
        Matcher slash = SLASH_DATE.matcher(trimmed);
        if (iso.matches()) {
            int year = Integer.parseInt(iso.group(1));
            int month = Integer.parseInt(iso.group(2));
            int day = Integer.parseInt(iso.group(3));
            requireRealDate(ref, year, month, day);
            return trimmed;
        }
        if (slash.matches()) {
            int day = Integer.parseInt(slash.group(1));
            int month = Integer.parseInt(slash.group(2));
            int year = Integer.parseInt(slash.group(3));
            requireRealDate(ref, year, month, day);
            return trimmed;
        }
        throw new IllegalArgumentException("Cell " + ref + " is marked as a date but is not "
                + "YYYY-MM-DD or D/M/YYYY: " + trimmed);
    }

    /** Rejects impossible calendar dates such as 31 February or 30 February 2020. */
    private static void requireRealDate(String ref, int year, int month, int day) {
        if (month < 1 || month > 12) {
            throw new IllegalArgumentException("Cell " + ref + " has month " + month + ", which is not a real date.");
        }
        int maxDay;
        if (month == 2) {
            boolean leap = (year % 4 == 0 && year % 100 != 0) || year % 400 == 0;
            maxDay = leap ? 29 : 28;
        } else if (month == 4 || month == 6 || month == 9 || month == 11) {
            maxDay = 30;
        } else {
            maxDay = 31;
        }
        if (day < 1 || day > maxDay) {
            throw new IllegalArgumentException("Cell " + ref + " has day " + day + " in a month with "
                    + maxDay + " days, which is not a real date.");
        }
    }

    private static String requireFormula(String ref, String raw) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) throw new IllegalArgumentException("Formula cell " + ref + " is empty.");
        if (!trimmed.startsWith("=")) throw new IllegalArgumentException("Formula cell " + ref + " must start with '='.");
        if (trimmed.length() < 2) throw new IllegalArgumentException("Formula cell " + ref + " has no expression.");
        if (trimmed.indexOf('\n') >= 0 || trimmed.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("Formula cell " + ref + " contains a line break.");
        }
        if (trimmed.indexOf('"') >= 0) {
            throw new IllegalArgumentException("Formula cell " + ref + " contains a string literal; enter it in Excel manually.");
        }
        if (!balanced(trimmed)) throw new IllegalArgumentException("Formula cell " + ref + " has unbalanced brackets.");
        return trimmed;
    }

    private static boolean balanced(String formula) {
        int round = 0;
        int square = 0;
        for (int i = 0; i < formula.length(); i++) {
            char ch = formula.charAt(i);
            if (ch == '(') round++;
            else if (ch == ')') { round--; if (round < 0) return false; }
            else if (ch == '[') square++;
            else if (ch == ']') { square--; if (square < 0) return false; }
        }
        return round == 0 && square == 0;
    }

    /** Validates a workbook sheet name against Excel's naming rules. */
    static String requireSheetName(String raw) {
        if (raw == null || raw.trim().isEmpty()) throw new IllegalArgumentException("The worksheet needs a name.");
        String name = raw.trim();
        if (name.length() > 31) throw new IllegalArgumentException("Worksheet names are limited to 31 characters.");
        if (!SHEET_NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("Worksheet names may use letters, digits, spaces and _ & ( ) ' - only.");
        }
        return name;
    }

    /** Parses an A1-style reference into {row, column}; throws on invalid input. */
    static int[] parseCellRef(String ref) {
        if (ref == null) throw new IllegalArgumentException("Choose a starting cell, for example B2.");
        Matcher matcher = CELL_REF.matcher(ref.trim().toUpperCase(Locale.ROOT));
        if (!matcher.matches()) throw new IllegalArgumentException("'" + ref.trim() + "' is not a cell reference like B2.");
        int column = columnIndex(matcher.group(1));
        int row = Integer.parseInt(matcher.group(2));
        if (row < 1 || row > 1048576) throw new IllegalArgumentException("Row " + row + " is outside the spreadsheet.");
        return new int[]{row, column};
    }

    /** A=1 ... Z=26, AA=27, and so on. */
    static int columnIndex(String letters) {
        if (letters == null || !COLUMN_LETTERS.matcher(letters).matches()) {
            throw new IllegalArgumentException("Invalid column letters: " + letters);
        }
        int index = 0;
        for (int i = 0; i < letters.length(); i++) index = index * 26 + (letters.charAt(i) - 'A' + 1);
        if (index < 1 || index > 16384) throw new IllegalArgumentException("Column " + letters + " is outside the spreadsheet.");
        return index;
    }

    /** 1 -> A, 27 -> AA. */
    static String columnName(int index) {
        if (index < 1 || index > 16384) throw new IllegalArgumentException("Column " + index + " is outside the spreadsheet.");
        StringBuilder name = new StringBuilder();
        int remaining = index;
        while (remaining > 0) {
            int digit = (remaining - 1) % 26;
            name.insert(0, (char) ('A' + digit));
            remaining = (remaining - 1) / 26;
        }
        return name.toString();
    }

    static String cellRef(int column, int row) {
        return columnName(column) + row;
    }

    String sheetName() { return sheetName; }

    String startRef() { return startRef; }

    int startRow() { return startRow; }

    int startColumn() { return startColumn; }

    KeyNav.Strategy strategy() { return strategy; }

    List<String> headings() { return headings; }

    List<List<Cell>> rows() { return rows; }

    int columns() { return headings.size(); }

    int rowCount() { return rows.size(); }

    /** Heading cells and all cells are immutable views, not copied for every progress update. */
    List<Cell> headingCells() { return headingCells; }
    List<Cell> allCells() { return flatCells; }
    int totalCharacters() { return characterCount; }

    /**
     * The movement between cells for the chosen strategy, in order. Returned so the
     * preview can show exactly which keys the app intends to press, and so tests can
     * pin the traversal down.
     *
     * Within a row: Tab. From the end of one data row to the start of the next:
     * Enter once, then Left across the row back to the first column.
     *
     * The heading row is special. The first data row begins one row below its first
     * heading, not below its last heading, so leaving the heading row is a single
     * Enter plus Left across the full width.
     */
    List<Move> traversal() {
        List<Move> moves = new ArrayList<>();
        for (List<Move> gap : gaps()) moves.addAll(gap);
        return moves;
    }

    /** Lazy gap view: a large plan does not allocate a list for every transition. */
    List<List<Move>> gaps() {
        final int count = allCells().size() - 1;
        final KeyNav.Step step = columns() > 1 ? strategy.betweenColumns() : null;
        if (columns() > 1 && step == null) throw new IllegalStateException("This strategy cannot move across columns.");
        final List<Move> across = step == null ? Collections.<Move>emptyList()
                : Collections.singletonList(new Move(step.key, step.times, "next cell in the row"));
        List<Move> transitions = new ArrayList<>();
        for (KeyNav.Step move : strategy.rowBreak(columns())) transitions.add(new Move(move.key, move.times, "next row"));
        final List<Move> down = Collections.unmodifiableList(transitions);
        return Collections.unmodifiableList(new java.util.AbstractList<List<Move>>() {
            @Override public int size() { return count; }
            @Override public List<Move> get(int index) {
                if (index < 0 || index >= count) throw new IndexOutOfBoundsException();
                if ((index + 1) % columns() != 0) return across;
                if (down.isEmpty()) throw new IllegalStateException("This strategy cannot move to the next row.");
                return down;
            }
        });
    }

    /** What the app says it will do, in words, before the user starts. */
    String navigationSummary() {
        return "Sheet \"" + sheetName + "\", starting at " + startRef + ": "
                + rowCount() + " data " + (rowCount() == 1 ? "row" : "rows") + " \u00d7 "
                + columns() + " " + (columns() == 1 ? "column" : "columns")
                + " plus a heading row. " + strategy.description();
    }

}
