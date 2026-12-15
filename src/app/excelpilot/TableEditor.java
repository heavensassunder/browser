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

/** Spreadsheet-like form: each cell is edited independently, including its formula flag. */
final class TableEditor extends LinearLayout {
    private TableModel table = new TableModel();
    private final LinearLayout grid;
    TableEditor(Context context) {
        super(context); setOrientation(VERTICAL);
        TextView help = new TextView(context);
        help.setText("Table editor: swipe sideways for more columns. Tick Formula only for an explicit Excel formula beginning with =. Empty cells are not supported.");
        addView(help);
        LinearLayout actions = new LinearLayout(context); actions.setOrientation(HORIZONTAL);
        addAction(actions, "+ Row", () -> { table.addRow(); render(); });
        addAction(actions, "− Row", () -> confirmRemove("last data row", () -> { table.removeRow(); render(); }));
        addAction(actions, "+ Column", () -> { table.addColumn(); render(); });
        addAction(actions, "− Column", () -> confirmRemove("last column", () -> { table.removeColumn(); render(); }));
        addView(actions);
        HorizontalScrollView horizontal = new HorizontalScrollView(context);
        grid = new LinearLayout(context); grid.setOrientation(VERTICAL); horizontal.addView(grid); addView(horizontal);
        render();
    }
    TableModel model() { return table; }
    void setModel(TableModel model) { table = model; render(); }
    private void confirmRemove(String what, Runnable action) {
        new AlertDialog.Builder(getContext()).setTitle("Remove " + what + "?")
                .setMessage("Its values will be removed from this editor.").setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (d, w) -> run(action)).show();
    }
    private void addAction(LinearLayout parent, String title, Runnable action) {
        Button button = new Button(getContext()); button.setText(title); button.setAllCaps(false);
        button.setOnClickListener(v -> run(action)); parent.addView(button);
    }
    private void run(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException ex) { Toast.makeText(getContext(), ex.getMessage(), Toast.LENGTH_LONG).show(); }
    }
    private int width() { return (int)(180 * getResources().getDisplayMetrics().density); }
    private void render() {
        grid.removeAllViews();
        LinearLayout head = new LinearLayout(getContext()); head.setOrientation(HORIZONTAL);
        for (int c = 0; c < table.headings.size(); c++) {
            final int col = c; EditText input = input(table.headings.get(c), "Heading " + (c + 1));
            input.addTextChangedListener(watcher(text -> table.headings.set(col, text)));
            head.addView(input, new LinearLayout.LayoutParams(width(), -2));
        }
        grid.addView(head);
        for (int r = 0; r < table.values.size(); r++) {
            final int row = r;
            LinearLayout line = new LinearLayout(getContext()); line.setOrientation(HORIZONTAL);
            for (int c = 0; c < table.headings.size(); c++) {
                final int col = c;
                LinearLayout cell = new LinearLayout(getContext()); cell.setOrientation(VERTICAL);
                EditText input = input(table.values.get(r).get(c), "Row " + (r + 1) + ", col " + (c + 1));
                input.addTextChangedListener(watcher(text -> table.values.get(row).set(col, text))); cell.addView(input);
                CheckBox formula = new CheckBox(getContext()); formula.setText("Formula");
                formula.setChecked(table.formulas.get(r).get(c));
                formula.setOnCheckedChangeListener((b, checked) -> table.formulas.get(row).set(col, checked)); cell.addView(formula);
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
            public void onTextChanged(CharSequence s, int start, int before, int count) { change.accept(s.toString()); }
            public void afterTextChanged(Editable s) {}
        };
    }
}
