package app.excelpilot;

import android.content.Context;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.app.AlertDialog;

/** Paged table editor: only a small window of a potentially large table has Android views. */
final class TableEditor extends LinearLayout {
    private static final int ROW_PAGE = 20, COLUMN_PAGE = 6;
    private TableModel table = new TableModel();
    private final LinearLayout grid;
    private final TextView pageLabel;
    private int firstRow, firstColumn;
    private Runnable onChange;
    void setOnChange(Runnable listener) { onChange = listener; }
    private void changed() { if (onChange != null) onChange.run(); }
    TableEditor(Context context) {
        super(context); setOrientation(VERTICAL);
        TextView help = new TextView(context);
        help.setText("Use the page buttons to view all rows and columns. The small fx box is ONLY for an Excel formula beginning with =. Leave it unchecked for ordinary words and numbers. Blank cells must be filled before entry.");
        addView(help);
        LinearLayout actions = new LinearLayout(context); actions.setOrientation(HORIZONTAL);
        addAction(actions, "+ Row", () -> { table.addRow(); firstRow = pageStart(table.values.size() - 1, ROW_PAGE); render(); });
        addAction(actions, "− Row", () -> confirmRemove("last data row", () -> { table.removeRow(); clamp(); render(); }));
        addAction(actions, "+ Column", () -> { table.addColumn(); firstColumn = pageStart(table.headings.size() - 1, COLUMN_PAGE); render(); });
        addAction(actions, "− Column", () -> confirmRemove("last column", () -> { table.removeColumn(); clamp(); render(); }));
        addView(actions);
        LinearLayout paging = new LinearLayout(context); paging.setOrientation(HORIZONTAL);
        addAction(paging, "‹ Rows", () -> { firstRow = Math.max(0, firstRow - ROW_PAGE); render(); });
        addAction(paging, "Rows ›", () -> { if (firstRow + ROW_PAGE < table.values.size()) firstRow += ROW_PAGE; render(); });
        addAction(paging, "‹ Cols", () -> { firstColumn = Math.max(0, firstColumn - COLUMN_PAGE); render(); });
        addAction(paging, "Cols ›", () -> { if (firstColumn + COLUMN_PAGE < table.headings.size()) firstColumn += COLUMN_PAGE; render(); });
        addView(paging);
        pageLabel = new TextView(context); addView(pageLabel);
        HorizontalScrollView horizontal = new HorizontalScrollView(context);
        grid = new LinearLayout(context); grid.setOrientation(VERTICAL); horizontal.addView(grid); addView(horizontal);
        render();
    }
    private static int pageStart(int index, int size) { return Math.max(0, index) / size * size; }
    private void clamp() {
        firstRow = Math.min(firstRow, pageStart(table.values.size() - 1, ROW_PAGE));
        firstColumn = Math.min(firstColumn, pageStart(table.headings.size() - 1, COLUMN_PAGE));
    }
    TableModel model() { return table; }
    void setModel(TableModel model) { table = model; firstRow = firstColumn = 0; render(); changed(); }
    private void confirmRemove(String what, Runnable action) {
        new AlertDialog.Builder(getContext()).setTitle("Remove " + what + "?")
                .setMessage("Its values will be removed from this editor.").setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (d, w) -> run(action)).show();
    }
    private void addAction(LinearLayout parent, String title, Runnable action) {
        Button button = new Button(getContext()); button.setText(title); button.setAllCaps(false); button.setTextSize(12);
        button.setOnClickListener(v -> run(action)); parent.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
    }
    private void run(Runnable action) {
        try { action.run(); changed(); } catch (IllegalArgumentException ex) { Toast.makeText(getContext(), ex.getMessage(), Toast.LENGTH_LONG).show(); }
    }
    private int width() { return (int)(180 * getResources().getDisplayMetrics().density); }
    private void render() {
        grid.removeAllViews(); clamp();
        int columnEnd = Math.min(table.headings.size(), firstColumn + COLUMN_PAGE);
        int rowEnd = Math.min(table.values.size(), firstRow + ROW_PAGE);
        pageLabel.setText("Columns " + (firstColumn + 1) + "–" + columnEnd + " of " + table.headings.size()
                + "; data rows " + (table.values.isEmpty() ? "0" : (firstRow + 1) + "–" + rowEnd) + " of " + table.values.size());
        LinearLayout head = new LinearLayout(getContext()); head.setOrientation(HORIZONTAL);
        for (int c = firstColumn; c < columnEnd; c++) {
            final int col = c; EditText input = input(table.headings.get(c), "Heading " + (c + 1));
            input.addTextChangedListener(watcher(text -> table.headings.set(col, text)));
            head.addView(input, new LinearLayout.LayoutParams(width(), -2));
        }
        grid.addView(head);
        for (int r = firstRow; r < rowEnd; r++) {
            final int row = r;
            LinearLayout line = new LinearLayout(getContext()); line.setOrientation(HORIZONTAL);
            for (int c = firstColumn; c < columnEnd; c++) {
                final int col = c;
                LinearLayout cell = new LinearLayout(getContext()); cell.setOrientation(VERTICAL);
                EditText input = input(table.values.get(r).get(c), "Row " + (r + 1) + ", col " + (c + 1));
                input.addTextChangedListener(watcher(text -> table.values.get(row).set(col, text))); cell.addView(input);
                CheckBox formula = new CheckBox(getContext()); formula.setText("fx");
                formula.setContentDescription("Formula flag for row " + (r + 1) + ", column " + (c + 1));
                formula.setChecked(table.formulas.get(r).get(c));
                formula.setOnCheckedChangeListener((b, checked) -> { table.formulas.get(row).set(col, checked); changed(); }); cell.addView(formula);
                line.addView(cell, new LinearLayout.LayoutParams(width(), -2));
            }
            grid.addView(line);
        }
    }
    private EditText input(String value, String hint) {
        EditText input = new EditText(getContext()); input.setSingleLine(true); input.setHint(hint); input.setText(value);
        input.setTextSize(14); return input;
    }
    interface Change { void accept(String text); }
    private TextWatcher watcher(Change change) {
        return new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { change.accept(s.toString()); changed(); }
            public void afterTextChanged(Editable s) {}
        };
    }
}
