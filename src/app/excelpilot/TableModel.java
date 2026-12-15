package app.excelpilot;

import java.util.ArrayList;
import java.util.List;

/** Editable table state; incomplete drafts are allowed until review. */
final class TableModel {
    static final int MAX_UI_COLUMNS = 12;
    static final int MAX_UI_ROWS = 100;
    final List<String> headings = new ArrayList<>();
    final List<List<String>> values = new ArrayList<>();
    final List<List<Boolean>> formulas = new ArrayList<>();

    TableModel() { addColumn(); addRow(); }
    void addColumn() {
        if (headings.size() >= MAX_UI_COLUMNS) throw new IllegalArgumentException("Maximum 12 columns in the table editor.");
        headings.add("");
        for (int r = 0; r < values.size(); r++) { values.get(r).add(""); formulas.get(r).add(false); }
    }
    void removeColumn() {
        if (headings.size() <= 1) throw new IllegalArgumentException("Keep at least one column.");
        int c = headings.size() - 1; headings.remove(c);
        for (int r = 0; r < values.size(); r++) { values.get(r).remove(c); formulas.get(r).remove(c); }
    }
    void addRow() {
        if (values.size() >= MAX_UI_ROWS) throw new IllegalArgumentException("Maximum 100 data rows in the table editor.");
        List<String> row = new ArrayList<>(); List<Boolean> kinds = new ArrayList<>();
        for (int c = 0; c < headings.size(); c++) { row.add(""); kinds.add(false); }
        values.add(row); formulas.add(kinds);
    }
    void removeRow() {
        if (values.isEmpty()) throw new IllegalArgumentException("No data row to remove.");
        values.remove(values.size() - 1); formulas.remove(formulas.size() - 1);
    }
    EntryPlan build(String sheet, String start, boolean multiVerified) {
        if (headings.size() > 1 && !multiVerified) throw new IllegalArgumentException("Verify the multi-column row transition in navigation settings first.");
        for (String value : headings) if (value.trim().isEmpty()) throw new IllegalArgumentException("Every heading must be filled in.");
        List<List<EntryPlan.Kind>> kinds = new ArrayList<>();
        for (int r = 0; r < values.size(); r++) {
            List<EntryPlan.Kind> rowKinds = new ArrayList<>();
            for (int c = 0; c < headings.size(); c++) {
                if (values.get(r).get(c).trim().isEmpty()) throw new IllegalArgumentException("Empty cells are not supported (row " + (r + 1) + ", column " + (c + 1) + ").");
                rowKinds.add(formulas.get(r).get(c) ? EntryPlan.Kind.FORMULA : EntryPlan.Kind.TEXT);
            }
            kinds.add(rowKinds);
        }
        return EntryPlan.build(sheet, start, headings.size() > 1 ? KeyNav.REAL_KEYS : KeyNav.SINGLE_COLUMN, headings, values, kinds);
    }
}
