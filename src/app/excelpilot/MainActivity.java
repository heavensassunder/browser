package app.excelpilot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;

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
    private static final int PICK_WORKBOOK = 710, PICK_PDF = 711;
    private PdfImport pdfImport;
    private ScrollView workspaceScroll;
    private String workspaceSnapshot;
    private boolean workspaceActive, autosaveEnabled = true, autosaveWarned;
    private final android.os.Handler autosaveHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable autosaveTask = this::saveWorkingCopy;
    private GeminiUi gemini;
    private TableEditor editor;
    private EditText currentSheet, currentStart, currentPace, currentHours;
    private CheckBox currentBreaks, currentVaried, currentLabMode, currentLeaveTypos;
    private SeekBar currentTypos, currentLabPauses, currentLabMaxPause;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadProbe();
        gemini = new GeminiUi(this);
        showPlanScreen();
        if (WorkspaceStore.exists(this)) {
            try { loadWorkspace(new JSONObject(WorkspaceStore.read(this))); }
            catch (Exception problem) {
                autosaveEnabled = false;
                new AlertDialog.Builder(this).setTitle("Could not restore the automatic working copy")
                        .setMessage("The previous working copy was left untouched. Open a named draft if you have one. Automatic saving is disabled for this session to avoid overwriting it.")
                        .setPositiveButton("OK", null).show();
            }
        } else if (savedInstanceState != null) {
            String draft = savedInstanceState.getString("workspace");
            if (draft != null) try { loadWorkspace(new JSONObject(draft)); } catch (Exception ignored) { }
        }
    }

    @Override protected void onPause() {
        autosaveHandler.removeCallbacks(autosaveTask);
        if (workspaceActive) saveWorkingCopy();
        super.onPause();
    }

    @Override protected void onDestroy() {
        autosaveHandler.removeCallbacks(autosaveTask);
        if (gemini != null) gemini.cancel();
        if (pdfImport != null) pdfImport.cancel();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (editor != null && currentSheet != null) try {
            String snapshot = snapshotWorkspace().toString();
            // Avoid exceeding Android's activity-state Binder limit; named drafts are separate.
            if (snapshot.length() <= 100000) out.putString("workspace", snapshot);
        } catch (Exception ignored) { }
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
        setBackspaceVerified(false);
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
                    setBackspaceVerified(false);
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

    private boolean backspaceVerified() {
        return getSharedPreferences(STORE, MODE_PRIVATE).getBoolean("lab.backspace.v1", false);
    }
    private void setBackspaceVerified(boolean verified) {
        getSharedPreferences(STORE, MODE_PRIVATE).edit().putBoolean("lab.backspace.v1", verified).apply();
    }
    private void showBackspaceTest() {
        new AlertDialog.Builder(this).setTitle("Test Backspace for Lab Mode")
                .setMessage("Use a disposable empty Excel cell; this test changes it. In the Bluetooth Keyboard app, switch to ExcelPilot and open Navigation test. "
                        + "Press TXT MARKER to type probe, then press Test Backspace, then Enter. "
                        + "Inspect Excel: the cell must contain exactly prob, with only the final e removed. "
                        + "Only confirm if this exact sequence worked. ExcelPilot cannot see the result, and Backspace can delete data if focus is wrong.")
                .setNeutralButton("Not confirmed", (d, w) -> { setBackspaceVerified(false); PendingSpec.clear(this); })
                .setNegativeButton("Close", null)
                .setPositiveButton("Tested: cell says prob", (d, w) -> {
                    setBackspaceVerified(true);
                    Toast.makeText(this, "Backspace test recorded for this setup. Re-test after changing devices or apps.", Toast.LENGTH_LONG).show();
                }).show();
    }

    private void showPlanScreen() {
        workspaceActive = true;
        ScrollView scroll = new ScrollView(this);
        workspaceScroll = scroll;
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16); form.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this); title.setText("ExcelPilot workspace"); title.setTextSize(24); form.addView(title);
        TextView intro = new TextView(this);
        intro.setText("Build and review a table before paced entry. ExcelPilot cannot see Excel or verify the target range. Use your regular keyboard to edit, then switch to ExcelPilot in the Bluetooth app.");
        form.addView(intro);
        EditText sheet = field(form, "Worksheet name", "Sheet1", false);
        EditText startCell = field(form, "Starting cell", "A1", false);
        currentSheet = sheet; currentStart = startCell;
        editor = new TableEditor(this); form.addView(editor);
        CheckBox labMode = new CheckBox(this);
        labMode.setText("LAB MODE — synthetic random typing, pauses and temporary typos (test data only)");
        form.addView(labMode); currentLabMode = labMode;
        LinearLayout accurateControls = new LinearLayout(this); accurateControls.setOrientation(LinearLayout.VERTICAL);
        form.addView(accurateControls);
        EditText pace = field(accurateControls, "Typing pace: 1 to 3.5 characters per second", "2", false);
        currentPace = pace;
        EditText hours = field(accurateControls, "Optional target duration in hours (e.g. 1, 2 or 3); blank uses pace", "", false);
        currentHours = hours;
        CheckBox breaks = new CheckBox(this);
        breaks.setText("Optional timing breaks: pause 3 seconds after every 40 characters (no typos)");
        accurateControls.addView(breaks); currentBreaks = breaks;
        CheckBox varied = new CheckBox(this);
        varied.setText("Optional varied timing (alternating delays; no typos or corrections)");
        accurateControls.addView(varied); currentVaried = varied;
        LinearLayout labControls = new LinearLayout(this); labControls.setOrientation(LinearLayout.VERTICAL);
        TextView warning = new TextView(this);
        warning.setText("Lab Mode uses random timing up to 4 characters/second and overrides normal pace and duration settings. "
                + "By default temporary wrong letters are followed by Backspace and the correct letter; if stopped or a key is lost, errors can remain or other text can be deleted. "
                + "Never use important data. Formula cells are not given typos. Breaks are random, at most 3 minutes.");
        labControls.addView(warning);
        currentTypos = slider(labControls, "Typo chance per eligible letter", 10, 3, "%");
        CheckBox leaveTypos = new CheckBox(this);
        leaveTypos.setText("Optional: deliberately leave some typos uncorrected (wrong data, test only)");
        labControls.addView(leaveTypos); currentLeaveTypos = leaveTypos;
        currentLabPauses = slider(labControls, "Chance at each pause opportunity", 100, 50, "%");
        currentLabMaxPause = slider(labControls, "Maximum random pause", 180, 180, " seconds");
        Button testBackspace = new Button(this); testBackspace.setText("Test Backspace for Lab typos");
        testBackspace.setOnClickListener(v -> showBackspaceTest()); labControls.addView(testBackspace);
        labControls.setVisibility(View.GONE); form.addView(labControls);
        labMode.setOnCheckedChangeListener((button, checked) -> {
            labControls.setVisibility(checked ? View.VISIBLE : View.GONE);
            accurateControls.setVisibility(checked ? View.GONE : View.VISIBLE);
            scheduleAutosave();
        });
        Button templates = new Button(this); templates.setText("Choose a starter template"); form.addView(templates);
        templates.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Starter templates")
                .setItems(new String[]{"Expense", "Inventory", "Schedule", "Invoice"}, (d, which) -> {
                    new AlertDialog.Builder(this).setTitle("Replace the current table?")
                            .setMessage("Example values will be inserted. Edit them before review. The invoice total is an example formula and should be checked.")
                            .setNegativeButton("Cancel", null).setPositiveButton("Replace", (dd, ww) -> {
                                try { editor.setModel(template(which)); }
                                catch (IllegalArgumentException invalid) { Toast.makeText(this, invalid.getMessage(), Toast.LENGTH_LONG).show(); }
                            }).show();
                }).show());
        Button save = new Button(this); save.setText("Save draft"); form.addView(save);
        save.setOnClickListener(v -> saveDraft());
        TextView saveInfo = new TextView(this);
        saveInfo.setText("Your current working copy is saved automatically on this device. Named drafts are kept separately until you replace or delete them. Save named drafts for important work.");
        form.addView(saveInfo);
        Button drafts = new Button(this); drafts.setText("Open or delete drafts"); form.addView(drafts);
        drafts.setOnClickListener(v -> openDrafts());
        Button upload = new Button(this); upload.setText("Import Excel file (.xlsx)"); form.addView(upload);
        upload.setOnClickListener(v -> chooseWorkbook());
        Button pdf = new Button(this); pdf.setText("Import PDF (best effort)"); form.addView(pdf);
        pdf.setOnClickListener(v -> choosePdf());
        Button ai = new Button(this); ai.setText("Draft table with Gemini"); form.addView(ai);
        ai.setOnClickListener(v -> gemini.generate(table -> {
            editor.setModel(table);
            Toast.makeText(this, "Gemini draft added to the table above. Review and edit it before preparing.", Toast.LENGTH_LONG).show();
            scroll.post(() -> scroll.smoothScrollTo(0, editor.getTop()));
        }, pace.getText().toString(), labMode.isChecked(), breaks.isChecked(), varied.isChecked()));
        Button review = new Button(this); review.setText("Review plan"); form.addView(review);
        Button discard = new Button(this); discard.setText("Delete prepared plan");
        discard.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Discard prepared or interrupted run?")
                .setMessage("This removes the prepared plan and invalidates any paused keyboard session. It does not undo anything already sent to Excel. Your saved drafts and working copy are kept.")
                .setNegativeButton("Cancel", null).setPositiveButton("Discard", (d, w) -> {
                    PendingSpec.clear(this); Toast.makeText(this, "Prepared plan discarded. Check Excel before starting a new plan.", Toast.LENGTH_LONG).show();
                }).show()); form.addView(discard);
        Button tools = new Button(this); tools.setText("Connections, diagnostics & history"); form.addView(tools);
        tools.setOnClickListener(v -> { rememberWorkspace(); showToolsPage(); });
        scroll.addView(form); setContentView(scroll);
        review.setOnClickListener(v -> {
            try {
                if (PendingSpec.hasRun(this)) throw new IllegalArgumentException("A keyboard run is still active or was interrupted. Return to the Bluetooth app to resume or stop it. If the keyboard process ended, check Excel and use Delete prepared plan before preparing a new run.");
                if (probe.outcomeFor(NavigationProbe.Signal.KEY_ENTER) != NavigationProbe.Outcome.MOVED)
                    throw new IllegalArgumentException("Record a successful Enter key test in Navigation & keyboard settings first.");
                EntryPlan plan = editor.model().build(sheet.getText().toString(), startCell.getText().toString(), sequenceVerified());
                boolean useLab = labMode.isChecked();
                LabProfile lab = null;
                TimingProfile timing;
                StringBuilder preview = new StringBuilder(plan.navigationSummary());
                if (useLab) {
                    int typoPercent = currentTypos.getProgress();
                    if (typoPercent > 0 && !backspaceVerified())
                        throw new IllegalArgumentException("Test and confirm Backspace for Lab typos first, using the button in Lab Mode.");
                    lab = new LabProfile(new java.util.Random().nextLong(), typoPercent,
                            currentLabPauses.getProgress(), currentLabMaxPause.getProgress(), leaveTypos.isChecked());
                    timing = TimingProfile.forPace(plan, 2, false); // ignored by Lab Mode
                    preview.append("\n\nLAB MODE — SYNTHETIC TEST, NOT ACCURATE ENTRY\n")
                            .append("Random delays: maximum 4 characters per second. Typo chance: ").append(lab.typoPercent)
                            .append("% per eligible ASCII letter, random rather than an exact percentage; formulas are excluded. ")
                            .append(lab.leaveSomeUncorrected
                                    ? "Approximately 35% of simulated typos are deliberately left uncorrected; the rest are followed by Backspace and the correct letter. "
                                    : "Wrong letters are followed by Backspace and the correct letter. ")
                            .append("Random pause chance: ")
                            .append(lab.pauseChancePercent).append("% at opportunities every 250–600 characters, each up to ")
                            .append(lab.maxPauseSeconds).append(" seconds. The exact extra actions and pauses are random and not listed below. ")
                            .append("Pace and target duration fields are ignored in Lab Mode; finish time is unpredictable.\n\n")
                            .append("Use disposable test data. Stopping or a connection/Backspace failure can leave mistakes or delete other content. "
                                    + "The app cannot see whether corrections worked; verify every cell in Excel.");
                } else {
                    String durationInput = hours.getText().toString().trim();
                    try {
                        timing = durationInput.isEmpty()
                                ? TimingProfile.forPace(plan, Double.parseDouble(pace.getText().toString().trim()), breaks.isChecked(), varied.isChecked())
                                : TimingProfile.forDuration(plan, Double.parseDouble(durationInput), breaks.isChecked(), varied.isChecked());
                    } catch (NumberFormatException invalid) {
                        throw new IllegalArgumentException("Enter a valid pace or target duration in hours.");
                    }
                    preview.append("\nEstimated active entry time: ").append(formatDuration(timing.estimatedMs))
                            .append(" (plus countdown; manual pauses, screen lock, device delays and disconnections may extend or stop the run).")
                            .append("\nInterval: ").append(timing.intervalMs).append(" ms. Optional breaks: ")
                            .append(timing.breakEvery > 0 ? "3 seconds per 40 characters" : "off")
                            .append("; varied timing: ").append(timing.varied ? "on" : "off")
                            .append(". No typos are inserted.");
                }
                preview.append("\n\nKeep the keyboard visible and device awake.");
                showPlanReview(plan, preview.toString(), timing, lab);

            } catch (IllegalArgumentException invalid) {
                new AlertDialog.Builder(this).setTitle("Check the plan").setMessage(invalid.getMessage()).setPositiveButton("OK", null).show();
            }
        });
        if (workspaceSnapshot != null) {
            try { loadWorkspace(new JSONObject(workspaceSnapshot)); } catch (Exception ignored) { }
            workspaceSnapshot = null;
        }
        editor.setOnChange(this::scheduleAutosave);
        android.text.TextWatcher watcher = new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { scheduleAutosave(); }
            public void afterTextChanged(android.text.Editable s) {}
        };
        sheet.addTextChangedListener(watcher); startCell.addTextChangedListener(watcher);
        pace.addTextChangedListener(watcher); hours.addTextChangedListener(watcher);
        breaks.setOnCheckedChangeListener((b, checked) -> scheduleAutosave());
        varied.setOnCheckedChangeListener((b, checked) -> scheduleAutosave());
        leaveTypos.setOnCheckedChangeListener((b, checked) -> scheduleAutosave());
    }

    /** Separate page for connection and diagnostic tools; the editable workspace stays intact. */
    private void showToolsPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout form = new LinearLayout(this); form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16); form.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this); title.setText("Connections & tools"); title.setTextSize(24); form.addView(title);
        TextView description = new TextView(this);
        description.setText("Bluetooth remains the current typing route. Wi-Fi is a connection test only and cannot type yet."); form.addView(description);
        Button back = new Button(this); back.setText("Back to workspace"); back.setOnClickListener(v -> showPlanScreen()); form.addView(back);
        Button keys = new Button(this); keys.setText("Gemini key settings"); keys.setOnClickListener(v -> gemini.settings()); form.addView(keys);
        Button history = new Button(this); history.setText("Run history"); form.addView(history);
        history.setOnClickListener(v -> {
            String log = SessionLog.read(this);
            new AlertDialog.Builder(this).setTitle("Local run history")
                    .setMessage((log.isEmpty() ? "No runs recorded." : log) + "\nMetadata only: no spreadsheet content is recorded.")
                    .setNegativeButton("Close", null).setPositiveButton("Delete history", (d, w) -> SessionLog.clear(this)).show();
        });
        Button wifi = new Button(this); wifi.setText("Wi-Fi PC connection test (preview)"); form.addView(wifi);
        wifi.setOnClickListener(v -> startActivity(new Intent(this, WifiTestActivity.class)));
        Button settings = new Button(this); settings.setText("Navigation & keyboard settings"); form.addView(settings);
        settings.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Navigation & keyboard")
                .setItems(new String[]{"Verify multi-column row transition", "Individual key diagnostics", "Enable or switch keyboard", "Test Backspace for Lab typos"}, (d, which) -> {
                    if (which == 0) showSequenceTest();
                    else if (which == 1) { rememberWorkspace(); setContentView(buildUi()); loadProbe(); render(); }
                    else if (which == 2) openImeSettings();
                    else showBackspaceTest();
                }).show());
        scroll.addView(form); setContentView(scroll);
    }

    private void showPlanReview(EntryPlan plan, String intro, TimingProfile timing, LabProfile lab) {
        final int total = PlanReview.pageCount(plan);
        final int[] page = {0};
        final boolean[] opened = new boolean[total];
        AlertDialog review = new AlertDialog.Builder(this).setTitle("Review and prepare")
                .setMessage(PlanReview.page(plan, intro, 0)).setNegativeButton("Previous", null)
                .setPositiveButton("Next page", null).setNeutralButton("Finish review", null).create();
        review.show(); opened[0] = true;
        Runnable update = () -> {
            opened[page[0]] = true;
            review.setMessage(PlanReview.page(plan, intro, page[0]));
            review.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(page[0] > 0);
            review.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(page[0] + 1 < total);
        };
        review.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> { if (page[0] > 0) { page[0]--; update.run(); } });
        review.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> { if (page[0] + 1 < total) { page[0]++; update.run(); } });
        review.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            int count = 0; for (boolean seen : opened) if (seen) count++;
            String reminder = count < total ? "You opened " + count + " of " + total + " review pages. Return to inspect the rest, or explicitly confirm without opening them all.\n\n" : "";
            new AlertDialog.Builder(this).setTitle(lab != null ? "Confirm Lab Mode?" : "Confirm this plan?")
                    .setMessage(reminder + "The app cannot see Excel; existing values may be overwritten and Stop cannot undo changes. "
                            + "Confirm stores this plan on the device. Nothing is sent until you press Start.")
                    .setNegativeButton("Return to review", null)
                    .setPositiveButton("Confirm and prepare", (d, w) -> {
                        review.dismiss();
                        AlertDialog busy = new AlertDialog.Builder(this).setTitle("Preparing plan")
                                .setMessage("Saving the reviewed plan on this device…").setCancelable(false).show();
                        new Thread(() -> {
                            boolean saved = PendingSpec.save(this, plan, timing, lab);
                            runOnUiThread(() -> {
                                if (isDestroyed()) return;
                                busy.dismiss();
                                Toast.makeText(this, saved ? "Prepared. Focus the Bluetooth Keyboard field and Excel starting cell, then press Start."
                                        : "Could not save. Stop the keyboard run, or discard an interrupted run first; nothing new was prepared.", Toast.LENGTH_LONG).show();
                            });
                        }, "Save reviewed plan").start();
                    }).show();
        });
        update.run();
    }

    private void chooseWorkbook() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(intent, PICK_WORKBOOK);
        } catch (RuntimeException unavailable) {
            new AlertDialog.Builder(this).setMessage("Could not open the Android file picker on this device.")
                    .setPositiveButton("OK", null).show();
        }
    }

    private void choosePdf() {
        new AlertDialog.Builder(this).setTitle("Import a PDF offline")
                .setMessage("This creates a simple three-column table: PDF page, line number, and extracted text. "
                        + "It does NOT reconstruct the original table, merged cells, or formatting; reading order and text can be wrong or missing. "
                        + "Only PDFs with selectable text are supported, not scans or images. Up to 8 MiB and 100 pages. "
                        + "Review the result before preparing; nothing is sent automatically.")
                .setNegativeButton("Cancel", null).setPositiveButton("Choose PDF", (d, w) -> {
                    try {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivityForResult(intent, PICK_PDF);
                    } catch (RuntimeException unavailable) {
                        Toast.makeText(this, "Could not open the Android file picker.", Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    private void choosePdfPages(Uri uri) {
        LinearLayout fields = new LinearLayout(this); fields.setOrientation(LinearLayout.VERTICAL);
        int padding = dp(16); fields.setPadding(padding, 0, padding, 0);
        EditText first = new EditText(this); first.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        first.setHint("First page (leave both blank for all)"); fields.addView(first);
        EditText last = new EditText(this); last.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        last.setHint("Last page"); fields.addView(last);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Which PDF pages?")
                .setMessage("For a long document, import a few pages at a time. Leave both boxes blank for the whole PDF.")
                .setView(fields).setNegativeButton("Cancel", null).setPositiveButton("Extract", null).create();
        dialog.show(); dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String a = first.getText().toString().trim(), b = last.getText().toString().trim();
            int from = 0, to = 0;
            if (!a.isEmpty() || !b.isEmpty()) {
                try { from = Integer.parseInt(a); to = Integer.parseInt(b); }
                catch (NumberFormatException invalid) { first.setError("Enter both page numbers, or leave both blank."); return; }
                if (from < 1 || to < from || to > 100) { first.setError("Choose a valid range from page 1 to 100."); return; }
            }
            dialog.dismiss(); readPdf(uri, from, to);
        });
    }

    private void readPdf(Uri uri, int firstPage, int lastPage) {
        if (pdfImport != null) pdfImport.cancel();
        AlertDialog busy = new AlertDialog.Builder(this).setTitle("Reading PDF offline")
                .setMessage("Extracting selectable text on this device. Large PDFs can take a while.")
                .setNegativeButton("Cancel", null).setCancelable(false).create();
        final PdfImport importer = new PdfImport(this, new PdfImport.Callback() {
            public void success(TableModel table, int pages, int emptyPages, int protectedLines) {
                pdfImport = null;
                if (isDestroyed() || !busy.isShowing()) return;
                busy.dismiss();
                String warnings = emptyPages == 0 ? "" : "\n\n" + emptyPages + " page(s) had no selectable text and are missing (possibly scanned).";
                if (protectedLines > 0) warnings += "\n\n" + protectedLines + " line(s) beginning with formula-like characters were prefixed with 'Text: ' for safety.";
                new AlertDialog.Builder(MainActivity.this).setTitle("Load extracted PDF text?")
                        .setMessage("Extracted " + table.values.size() + " lines from " + pages + " selected pages into three columns: PDF page, line, and text. "
                                + "This is not the original table layout. Text order, columns, and content can be wrong or missing. "
                                + "Line breaks and control characters are converted to spaces. Excel may reinterpret values. "
                                + "Loading replaces the current editor table. Review carefully before preparing. "
                                + "Select your actual Excel worksheet and starting cell yourself." + warnings)
                        .setNegativeButton("Cancel", null).setPositiveButton("Load into editor", (d, w) -> {
                            editor.setModel(table); currentSheet.setText("PDF Import"); currentStart.setText("A1");
                            Toast.makeText(MainActivity.this, "PDF text loaded. Review the table before preparing.", Toast.LENGTH_LONG).show();
                            if (workspaceScroll != null) workspaceScroll.post(() -> workspaceScroll.smoothScrollTo(0, editor.getTop()));
                        }).show();
            }
            public void failure(String message) {
                pdfImport = null;
                if (isDestroyed() || !busy.isShowing()) return;
                busy.dismiss();
                new AlertDialog.Builder(MainActivity.this).setTitle("Could not import PDF").setMessage(message)
                        .setPositiveButton("OK", null).show();
            }
        });
        pdfImport = importer;
        busy.show();
        busy.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> { importer.cancel(); pdfImport = null; busy.dismiss(); });
        importer.start(uri, firstPage, lastPage);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == PICK_PDF) { choosePdfPages(uri); return; }
        if (requestCode != PICK_WORKBOOK) return;
        AlertDialog busy = new AlertDialog.Builder(this).setTitle("Reading workbook")
                .setMessage("Reading the selected file on this device. No file is uploaded to Gemini.")
                .setNegativeButton("Cancel", null).show();
        new Thread(() -> {
            try {
                XlsxImport.Workbook workbook = XlsxImport.open(() -> getContentResolver().openInputStream(uri));
                runOnUiThread(() -> {
                    if (isDestroyed() || !busy.isShowing()) return;
                    busy.dismiss(); chooseWorksheet(workbook);
                });
            } catch (Exception problem) { reportImportFailure(busy, problem); }
        }, "Read Excel workbook").start();
    }

    private void chooseWorksheet(XlsxImport.Workbook workbook) {
        String[] labels = new String[workbook.sheets.size()];
        for (int i = 0; i < labels.length; i++) {
            XlsxImport.Sheet sheet = workbook.sheets.get(i);
            labels[i] = sheet.name + (sheet.state != null && !sheet.state.equals("visible") ? " (hidden)" : "");
        }
        new AlertDialog.Builder(this).setTitle("Choose a worksheet")
                .setItems(labels, (d, index) -> readWorksheet(workbook, index)).setNegativeButton("Cancel", null).show();
    }

    private void readWorksheet(XlsxImport.Workbook workbook, int index) {
        AlertDialog busy = new AlertDialog.Builder(this).setTitle("Reading worksheet")
                .setMessage("Building a local table preview…").setNegativeButton("Cancel", null).show();
        new Thread(() -> {
            try {
                XlsxImport.Result result = workbook.readSheet(index);
                runOnUiThread(() -> {
                    if (isDestroyed() || !busy.isShowing()) return;
                    busy.dismiss();
                    String notes = "The first used row becomes headings. Suggested worksheet: " + result.sheetName
                            + "; suggested start: " + result.startRef + ". The existing editor table will be replaced.\n\n"
                            + (result.blankCells > 0 ? result.blankCells + " blank cells are shown as blanks; fill them before preparing. They will NOT clear existing Excel cells.\n\n" : "")
                            + (result.merged ? "This sheet contains merged cells. Merging is not recreated; inspect the layout carefully.\n\n" : "")
                            + "Only cell contents and ordinary formulas are imported, not formatting, charts, images, macros, or calculated results. "
                            + "Dates and currency may appear as raw numbers; review them. Formulas keep their original references, even if you change the start cell. "
                            + "Excel may reinterpret numbers and text, and formulas may reference external locations. The app cannot select or inspect Excel. "
                            + "Choose the worksheet and start cell yourself, then review everything before Start.";
                    new AlertDialog.Builder(this).setTitle("Import this worksheet?").setMessage(notes)
                            .setNegativeButton("Cancel", null).setPositiveButton("Load into editor", (d, w) -> {
                                editor.setModel(result.table); currentSheet.setText(result.sheetName); currentStart.setText(result.startRef);
                                Toast.makeText(this, "Worksheet loaded. Review and edit every cell.", Toast.LENGTH_LONG).show();
                                if (workspaceScroll != null) workspaceScroll.post(() -> workspaceScroll.smoothScrollTo(0, editor.getTop()));
                            }).show();
                });
            } catch (Exception problem) { reportImportFailure(busy, problem); }
        }, "Read Excel worksheet").start();
    }

    private void reportImportFailure(AlertDialog busy, Exception problem) {
        runOnUiThread(() -> {
            if (isDestroyed() || !busy.isShowing()) return;
            busy.dismiss();
            String detail = problem instanceof java.io.IOException || problem instanceof org.xml.sax.SAXException
                    ? problem.getMessage() : null;
            if (detail == null || detail.length() > 300) detail = "The file could not be read. Use an unencrypted .xlsx workbook.";
            new AlertDialog.Builder(this).setTitle("Could not import workbook").setMessage(detail)
                    .setPositiveButton("OK", null).show();
        });
    }

    private void scheduleAutosave() {
        if (!workspaceActive || !autosaveEnabled) return;
        autosaveHandler.removeCallbacks(autosaveTask);
        autosaveHandler.postDelayed(autosaveTask, 5000);
    }

    private void saveWorkingCopy() {
        if (!workspaceActive || !autosaveEnabled || editor == null || currentSheet == null) return;
        try {
            if (WorkspaceStore.save(this, snapshotWorkspace().toString())) { autosaveWarned = false; return; }
        } catch (Exception ignored) { }
        if (!autosaveWarned) {
            autosaveWarned = true;
            Toast.makeText(this, "Could not auto-save the working copy. Save a named draft and check storage.", Toast.LENGTH_LONG).show();
        }
    }

    private void rememberWorkspace() {
        saveWorkingCopy(); workspaceActive = false;
        try { workspaceSnapshot = snapshotWorkspace().toString(); }
        catch (Exception ignored) { workspaceSnapshot = null; }
    }

    private TableModel template(int index) {
        String[][] headings = {{"Date", "Description", "Amount"}, {"Item", "Quantity", "Unit price"},
                {"Date", "Task", "Owner"}, {"Item", "Quantity", "Price", "Total"}};
        String[][] values = {{"2026-01-01", "Example expense", "10"}, {"Example item", "1", "10"},
                {"2026-01-01", "Example task", "Name"}, {"Example item", "1", "10", "=1*10"}};
        TableModel table = new TableModel();
        while (table.headings.size() < headings[index].length) table.addColumn();
        for (int c = 0; c < headings[index].length; c++) {
            table.headings.set(c, headings[index][c]); table.values.get(0).set(c, values[index][c]);
        }
        if (index == 3) {
            int[] origin = EntryPlan.parseCellRef(currentStart.getText().toString());
            String quantity = EntryPlan.cellRef(origin[1] + 1, origin[0] + 1);
            String price = EntryPlan.cellRef(origin[1] + 2, origin[0] + 1);
            table.values.get(0).set(3, "=" + quantity + "*" + price);
            table.formulas.get(0).set(3, true);
        }
        return table;
    }

    private void saveDraft() {
        EditText name = new EditText(this); name.setSingleLine(true); name.setHint("Draft name");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Save local draft")
                .setMessage("Drafts contain your spreadsheet data in private app storage until deleted. They are not backed up by ExcelPilot.")
                .setView(name).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            if (n.isEmpty() || n.length() > 80) { name.setError("Enter a name of up to 80 characters."); return; }
            Runnable save = () -> {
                try {
                    JSONObject data = snapshotWorkspace();
                    if (data.toString().length() > 8000000 || !new DraftStore(this).save(n, data)) throw new Exception();
                    dialog.dismiss(); Toast.makeText(this, "Draft saved on this device.", Toast.LENGTH_SHORT).show();
                } catch (Exception error) { Toast.makeText(this, "Could not save the draft.", Toast.LENGTH_LONG).show(); }
            };
            if (new DraftStore(this).has(n)) new AlertDialog.Builder(this).setMessage("Replace the existing draft named " + n + "?")
                    .setNegativeButton("Cancel", null).setPositiveButton("Replace", (d, w) -> save.run()).show();
            else save.run();
        });
    }

    private void openDrafts() {
        DraftStore store = new DraftStore(this); List<String> names = store.names();
        if (names.isEmpty()) { Toast.makeText(this, "No saved drafts.", Toast.LENGTH_SHORT).show(); return; }
        new AlertDialog.Builder(this).setTitle("Saved drafts").setItems(names.toArray(new String[0]), (d, index) -> {
            String name = names.get(index);
            new AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"Open (replace current table)", "Delete"}, (dd, action) -> {
                if (action == 0) new AlertDialog.Builder(this).setMessage("Replace the current workspace with this draft? Save your changes first if needed.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Open", (ddd, w) -> {
                            try { loadWorkspace(store.load(name)); }
                            catch (Exception invalid) { Toast.makeText(this, "The draft could not be read.", Toast.LENGTH_LONG).show(); }
                        }).show();
                else new AlertDialog.Builder(this).setMessage("Delete this draft from the device?")
                        .setNegativeButton("Cancel", null).setPositiveButton("Delete", (ddd, w) -> store.delete(name)).show();
            }).show();
        }).show();
    }

    private void loadWorkspace(JSONObject data) throws Exception {
        TableModel table = TableJson.decode(data);
        editor.setModel(table);
        currentSheet.setText(data.optString("sheet", "Sheet1"));
        currentStart.setText(data.optString("start", "A1"));
        currentPace.setText(data.optString("pace", "2"));
        currentHours.setText(data.optString("durationHours", ""));
        currentBreaks.setChecked(data.optBoolean("timingBreaks", false));
        currentVaried.setChecked(data.optBoolean("timingVaried", false));
        currentLabMode.setChecked(data.optBoolean("labMode", false));
        currentTypos.setProgress(data.optInt("labTypos", 3));
        currentLabPauses.setProgress(data.optInt("labPauseChance", 50));
        currentLabMaxPause.setProgress(data.optInt("labMaxPause", 180));
        currentLeaveTypos.setChecked(data.optBoolean("labLeaveUncorrected", false));
    }

    private JSONObject snapshotWorkspace() throws Exception {
        return TableJson.encode(editor.model(), currentSheet.getText().toString(),
                currentStart.getText().toString(), currentPace.getText().toString())
                .put("durationHours", currentHours.getText().toString())
                .put("timingBreaks", currentBreaks.isChecked())
                .put("timingVaried", currentVaried.isChecked())
                .put("labMode", currentLabMode.isChecked()).put("labTypos", currentTypos.getProgress())
                .put("labPauseChance", currentLabPauses.getProgress()).put("labMaxPause", currentLabMaxPause.getProgress())
                .put("labLeaveUncorrected", currentLeaveTypos.isChecked());
    }

    private static String formatDuration(long millis) {
        long seconds = (millis + 999) / 1000;
        return (seconds / 3600) + "h " + ((seconds % 3600) / 60) + "m " + (seconds % 60) + "s";
    }

    private SeekBar slider(LinearLayout parent, String label, int max, int initial, String suffix) {
        TextView display = new TextView(this); parent.addView(display);
        SeekBar slider = new SeekBar(this); slider.setMax(max); slider.setProgress(initial); parent.addView(slider);
        display.setText(label + ": " + initial + suffix);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar view, int value, boolean fromUser) { display.setText(label + ": " + value + suffix); if (fromUser) scheduleAutosave(); }
            public void onStartTrackingTouch(SeekBar view) {}
            public void onStopTrackingTouch(SeekBar view) {}
        });
        return slider;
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
