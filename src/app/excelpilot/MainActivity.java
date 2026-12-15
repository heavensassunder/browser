package app.excelpilot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The launcher screen.
 *
 * Its first job is the navigation probe: a short, honest experiment the user runs
 * once on the real tablet-to-PC setup to find out whether real Tab and Enter key
 * events actually move the Excel selection. Multi-column entry stays locked until
 * that has been confirmed.
 */
public final class MainActivity extends Activity {

    private static final String STORE = "excelpilot.probe";
    private static final String KEY_TAB = "probe.tab";
    private static final String KEY_ENTER = "probe.enter";
    private static final String KEY_LEFT = "probe.left";
    private static final String KEY_TEXT = "probe.text";

    private NavigationProbe probe;
    private TextView status;
    private LinearLayout stepList;
    private TextView result;
    private Button prepareButton;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadProbe();
        showPlanScreen();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0E1218);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("ExcelPilot");
        title.setTextSize(24);
        title.setTextColor(0xFFFFFFFF);
        root.addView(title);

        TextView intro = new TextView(this);
        intro.setText("This app types a reviewed spreadsheet plan into the Excel window you focus "
                + "on your PC, using your Bluetooth Keyboard app, exactly like Keyloom.\n\n"
                + "It cannot see your PC screen, cannot confirm which cell is selected, and cannot "
                + "know whether Excel accepted a key.\n\n"
                + "Before anything else, run the probe below once. It answers one question: do real "
                + "Tab and Enter key events move the Excel selection through your setup?");
        intro.setTextSize(14);
        intro.setTextColor(0xFFC5D1E0);
        intro.setPadding(0, dp(12), 0, dp(16));
        root.addView(intro);

        status = new TextView(this);
        status.setTextSize(15);
        status.setTextColor(0xFF2ECC71);
        status.setPadding(0, 0, 0, dp(12));
        root.addView(status);

        stepList = new LinearLayout(this);
        stepList.setOrientation(LinearLayout.VERTICAL);
        root.addView(stepList);

        result = new TextView(this);
        result.setTextSize(14);
        result.setTextColor(0xFFF5C542);
        result.setPadding(0, dp(16), 0, dp(8));
        root.addView(result);

        prepareButton = new Button(this);
        prepareButton.setText("Go to the plan screen");
        prepareButton.setAllCaps(false);
        prepareButton.setOnClickListener(v -> showPlanScreen());
        root.addView(prepareButton, new LinearLayout.LayoutParams(-1, -2));

        Button settings = new Button(this);
        settings.setText("Enable ExcelPilot keyboard");
        settings.setAllCaps(false);
        settings.setOnClickListener(v -> openImeSettings());
        root.addView(settings, new LinearLayout.LayoutParams(-1, -2));

        Button reset = new Button(this);
        reset.setText("Clear probe answers");
        reset.setAllCaps(false);
        reset.setOnClickListener(v -> confirmReset());
        root.addView(reset, new LinearLayout.LayoutParams(-1, -2));

        Button workspace = new Button(this);
        workspace.setText("Back to workspace");
        workspace.setOnClickListener(v -> showPlanScreen());
        root.addView(workspace);
        scroll.addView(root);
        return scroll;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------------ probe

    private void loadProbe() {
        probe = new NavigationProbe();
        SharedPreferences store = getSharedPreferences(STORE, Context.MODE_PRIVATE);
        for (NavigationProbe.Signal signal : NavigationProbe.Signal.values()) {
            String saved = store.getString(keyFor(signal), null);
            if (saved == null) continue;
            try {
                probe.record(signal, NavigationProbe.Outcome.valueOf(saved));
            } catch (IllegalArgumentException ignored) {
                // An unreadable answer is treated as unanswered rather than guessed.
            }
        }
    }

    private static String keyFor(NavigationProbe.Signal signal) {
        switch (signal) {
            case KEY_TAB: return KEY_TAB;
            case KEY_ENTER: return KEY_ENTER;
            case KEY_LEFT: return KEY_LEFT;
            default: return KEY_TEXT;
        }
    }

    private void saveProbe() {
        SharedPreferences.Editor editor = getSharedPreferences(STORE, Context.MODE_PRIVATE).edit();
        for (NavigationProbe.Result entry : probe.results()) {
            editor.putString(keyFor(entry.signal), entry.outcome.name());
        }
        editor.apply();
    }

    private void resetProbe() {
        probe = new NavigationProbe();
        getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().clear().apply();
        PendingSpec.clear(this);
        setSequenceVerified(false);
        render();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("Clear probe answers?")
                .setMessage("This forgets whether your setup can move between cells. "
                        + "Any prepared plan will also be deleted.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> resetProbe())
                .show();
    }

    private void render() {
        stepList.removeAllViews();

        boolean confirmed = probe.confirmsKeyNavigation();
        status.setText(confirmed
                ? "Real Tab and Enter were confirmed. The first entry workflow uses one column."
                : "This first workflow supports one column only. Confirm Enter before preparing.");

        for (NavigationProbe.Step step : NavigationProbe.script()) {
            stepList.addView(stepCard(step));
        }

        result.setText(probe.summary());
        prepareButton.setEnabled(true);
    }

    private View stepCard(NavigationProbe.Step step) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        card.setPadding(pad, pad, pad, pad);
        card.setBackgroundColor(0xFF161D26);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, 0, 0, dp(8));
        card.setLayoutParams(params);

        TextView name = new TextView(this);
        name.setText(step.signal.label);
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(15);
        card.addView(name);

        TextView body = new TextView(this);
        body.setText(step.instruction + "\n\nExpect: " + step.expectation);
        body.setTextColor(0xFFB9C6D6);
        body.setTextSize(13);
        body.setPadding(0, dp(6), 0, dp(8));
        card.addView(body);

        NavigationProbe.Outcome current = probe.outcomeFor(step.signal);
        if (current != null) {
            TextView answered = new TextView(this);
            answered.setText("Reported: " + current.label);
            answered.setTextColor(0xFF2ECC71);
            answered.setTextSize(13);
            card.addView(answered);
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);

        Button send = new Button(this);
        send.setText("Send this step");
        send.setAllCaps(false);
        send.setOnClickListener(v -> sendStep(step));
        actions.addView(send, new LinearLayout.LayoutParams(0, -2, 1));

        Button report = new Button(this);
        report.setText(current == null ? "What happened?" : "Change answer");
        report.setAllCaps(false);
        report.setOnClickListener(v -> askOutcome(step.signal));
        actions.addView(report, new LinearLayout.LayoutParams(0, -2, 1));

        card.addView(actions);
        return card;
    }

    /**
     * Sends the probe step through the IME. The IME owns the input connection, so this
     * only nudges the user to the right place; the actual send happens in the keyboard
     * panel's own Start control.
     */
    private void sendStep(NavigationProbe.Step step) {
        new AlertDialog.Builder(this)
                .setTitle("Send " + step.signal.label)
                .setMessage("1. In your Bluetooth Keyboard app, focus the text field that reaches your PC.\n\n"
                        + "2. Switch the Android keyboard to ExcelPilot.\n\n"
                        + "3. On the PC, click the Excel cell where you want the test to start.\n\n"
                        + "4. In the ExcelPilot keyboard panel, press the matching probe button.\n\n"
                        + "Then come back here and record exactly what Excel did. "
                        + "This dialog never sends anything by itself.")
                .setPositiveButton("Got it", null)
                .show();
    }

    private void askOutcome(NavigationProbe.Signal signal) {
        NavigationProbe.Outcome[] outcomes = NavigationProbe.Outcome.values();
        String[] labels = new String[outcomes.length];
        for (int i = 0; i < outcomes.length; i++) {
            labels[i] = outcomes[i].label;
            if (signal == NavigationProbe.Signal.TEXT_MARKER && outcomes[i] == NavigationProbe.Outcome.MOVED) {
                labels[i] = "The selection moved (unexpected for text)";
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("What did Excel do?")
                .setItems(labels, (dialog, which) -> {
                    PendingSpec.clear(this);
                    setSequenceVerified(false);
                    probe.record(signal, outcomes[which]);
                    saveProbe();
                    render();
                    if (!probe.allReported()) {
                        Toast.makeText(this, "Recorded. Finish the remaining steps.",
                                Toast.LENGTH_SHORT).show();
                    } else if (probe.confirmsKeyNavigation()) {
                        Toast.makeText(this, "Tab and Enter confirmed. Probe recorded; the first entry workflow uses one column.",
                                Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "Navigation not confirmed. Entry stays single-column.",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------ plan screen

    private static final String KEY_SEQUENCE = "probe.sequence.v1";
    private boolean sequenceVerified() {
        return getSharedPreferences(STORE, MODE_PRIVATE).getBoolean(KEY_SEQUENCE, false);
    }
    private void setSequenceVerified(boolean verified) {
        getSharedPreferences(STORE, MODE_PRIVATE).edit().putBoolean(KEY_SEQUENCE, verified).apply();
    }

    private void showSequenceTest() {
        new AlertDialog.Builder(this).setTitle("Verify the two-column row transition")
                .setMessage("This is a manual test, not an automatic run. Use a disposable Excel sheet. "
                        + "The test overwrites cells. In the Bluetooth Keyboard app, switch to ExcelPilot "
                        + "and open its Navigation test buttons. Select B3 in Excel.\n\n"
                        + "Press TXT marker, Tab, TXT marker, Enter, then Left, in that exact order. "
                        + "After the final Left, the selection must be B4, and B3 and C3 must each contain probe. "
                        + "If it lands anywhere else or text is missing, do not confirm. "
                        + "This verifies the row-transition sequence for this setup, not Excel's future state.")
                .setNeutralButton("Not confirmed", (d, w) -> { setSequenceVerified(false); PendingSpec.clear(this); })
                .setNegativeButton("Close", null)
                .setPositiveButton("I tested it: B4", (d, w) -> {
                    setSequenceVerified(true);
                    Toast.makeText(this, "Sequence confirmed for this setup. Check it again after changing apps or devices.", Toast.LENGTH_LONG).show();
                }).show();
    }

    private void showPlanScreen() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16); form.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this); title.setText("ExcelPilot workspace"); title.setTextSize(24); form.addView(title);
        TextView intro = new TextView(this);
        intro.setText("Prepare a spreadsheet plan. Separate columns with | and put one row per line. "
                + "Use \\| for a literal |, and \\\\ for a literal backslash. For a formula use FORMULA:=...; "
                + "TEXT: escapes a literal FORMULA: prefix. No empty cells. Use your regular keyboard here, "
                + "then ExcelPilot in the Bluetooth app. This automation cannot see Excel or verify the selected range.");
        form.addView(intro);
        EditText sheet = field(form, "Worksheet name", "Sheet1", false);
        EditText startCell = field(form, "Starting cell", "A1", false);
        EditText heading = field(form, "Headings, separated by |", "", false);
        EditText rows = field(form, "Rows: one line per row, columns separated by |", "", true);
        EditText pace = field(form, "Typing pace: 1 to 3.5 characters per second", "2", false);
        Button templates = new Button(this); templates.setText("Choose a starter template"); form.addView(templates);
        templates.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Starter templates")
                .setItems(new String[]{"Expense", "Inventory", "Schedule", "Invoice"}, (d, which) -> {
                    String[] heads = {"Date|Description|Amount", "Item|Quantity|Unit price", "Date|Task|Owner", "Item|Quantity|Price"};
                    String[] examples = {"2026-01-01|Example expense|10", "Example item|1|10", "2026-01-01|Example task|Name", "Example item|1|10"};
                    new AlertDialog.Builder(this).setTitle("Replace the current headings and rows?")
                            .setMessage("This inserts example values. Edit or replace them before review.")
                            .setNegativeButton("Cancel", null).setPositiveButton("Replace", (dd, ww) -> {
                                heading.setText(heads[which]); rows.setText(examples[which]);
                            }).show();
                }).show());
        Button review = new Button(this); review.setText("Review plan"); form.addView(review);
        Button discard = new Button(this); discard.setText("Delete prepared plan");
        discard.setOnClickListener(v -> { PendingSpec.clear(this); Toast.makeText(this, "Prepared plan deleted.", Toast.LENGTH_SHORT).show(); }); form.addView(discard);
        Button history = new Button(this); history.setText("Run history"); form.addView(history);
        history.setOnClickListener(v -> {
            String log = SessionLog.read(this);
            new AlertDialog.Builder(this).setTitle("Local run history")
                    .setMessage((log.isEmpty() ? "No runs recorded." : log) + "\nMetadata only: no spreadsheet content is recorded.")
                    .setNegativeButton("Close", null).setPositiveButton("Delete history", (d, w) -> SessionLog.clear(this)).show();
        });
        Button settings = new Button(this); settings.setText("Navigation & keyboard settings"); form.addView(settings);
        settings.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Navigation & keyboard")
                .setItems(new String[]{"Verify multi-column row transition", "Individual key diagnostics", "Enable or switch keyboard"}, (d, which) -> {
                    if (which == 0) showSequenceTest();
                    else if (which == 1) { setContentView(buildUi()); loadProbe(); render(); }
                    else openImeSettings();
                }).show());
        scroll.addView(form); setContentView(scroll);
        review.setOnClickListener(v -> {
            try {
                if (probe.outcomeFor(NavigationProbe.Signal.KEY_ENTER) != NavigationProbe.Outcome.MOVED)
                    throw new IllegalArgumentException("Record a successful Enter key test in Navigation & keyboard settings first.");
                double speed;
                try { speed = Double.parseDouble(pace.getText().toString()); }
                catch (NumberFormatException invalid) { throw new IllegalArgumentException("Enter a typing pace from 1 to 3.5."); }
                if (!(speed >= EntrySession.MIN_CPS && speed <= EntrySession.MAX_CPS))
                    throw new IllegalArgumentException("Typing pace must be from 1 to 3.5 characters per second.");
                EntryPlan plan = PlanInput.build(sheet.getText().toString(), startCell.getText().toString(),
                        heading.getText().toString(), rows.getText().toString(), sequenceVerified());
                StringBuilder preview = new StringBuilder(plan.navigationSummary());
                preview.append("\nPace: ").append(speed).append(" characters per second.\n\nExact planned cells and actions:\n");
                List<EntryPlan.Cell> cells = plan.allCells(); List<List<EntryPlan.Move>> gaps = plan.gaps();
                for (int i = 0; i < cells.size(); i++) {
                    EntryPlan.Cell cell = cells.get(i);
                    preview.append(cell.ref).append(" [").append(cell.kind).append("]: ").append(cell.typed()).append("\n");
                    if (i < gaps.size()) for (EntryPlan.Move move : gaps.get(i)) preview.append("  → ").append(move).append("\n");
                }
                preview.append("  → Enter (commit last cell)\n\nManually select the worksheet and start cell. "
                        + "ExcelPilot cannot verify focus, target contents or acceptance. Existing values may be overwritten. "
                        + "Stop cannot undo. Formulas are not calculated by this app.\n\n"
                        + "Confirm stores the plan privately until deleted or the run ends. Nothing is sent until Start.");
                new AlertDialog.Builder(this).setTitle("Review and prepare").setMessage(preview.toString())
                        .setNegativeButton("Cancel", null).setPositiveButton("Confirm and prepare", (d, w) -> {
                            if (PendingSpec.save(this, plan, speed)) Toast.makeText(this,
                                    "Prepared. Focus the Bluetooth Keyboard field and Excel starting cell, then press Start.", Toast.LENGTH_LONG).show();
                            else Toast.makeText(this, "Could not save the plan; nothing new was prepared.", Toast.LENGTH_LONG).show();
                        }).show();
            } catch (IllegalArgumentException invalid) {
                new AlertDialog.Builder(this).setTitle("Check the plan").setMessage(invalid.getMessage()).setPositiveButton("OK", null).show();
            }
        });
    }

    private EditText field(LinearLayout parent, String hint, String initial, boolean multiline) {
        TextView label = new TextView(this);
        label.setText(hint);
        parent.addView(label);
        EditText input = new EditText(this);
        input.setHint(hint); input.setText(initial);
        if (multiline) input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        else input.setSingleLine(true);
        parent.addView(input, new LinearLayout.LayoutParams(-1, -2));
        return input;
    }

    private void openImeSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            Toast.makeText(this, "Pick ExcelPilot, then switch to it from the keyboard switcher.",
                    Toast.LENGTH_LONG).show();
        } catch (RuntimeException unavailable) {
            Intent intent = new Intent(Settings.ACTION_SETTINGS);
            try {
                startActivity(intent);
            } catch (RuntimeException failure) {
                Toast.makeText(this, "Open Settings > Languages & input > Keyboards manually.",
                        Toast.LENGTH_LONG).show();
            }
        }
        InputMethodManager manager = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (manager != null) {
            try {
                manager.showInputMethodPicker();
            } catch (RuntimeException ignored) {
                // Not fatal; the settings screen above is the reliable route.
            }
        }
    }
}
