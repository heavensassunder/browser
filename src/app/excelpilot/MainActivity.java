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
        setContentView(buildUi());
        loadProbe();
        render();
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
        prepareButton.setOnClickListener(v -> explainPlanScreen());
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
        render();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this)
                .setTitle("Clear probe answers?")
                .setMessage("This forgets whether your setup can move between cells. "
                        + "Multi-column entry will be locked again until you re-run the probe.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> resetProbe())
                .show();
    }

    private void render() {
        stepList.removeAllViews();

        boolean confirmed = probe.confirmsKeyNavigation();
        status.setText(confirmed
                ? "Real Tab and Enter were confirmed on this setup."
                : "Multi-column entry is locked until Tab and Enter are confirmed.");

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
                        + "4. In the ExcelPilot keyboard panel, press Send probe step.\n\n"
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
                    probe.record(signal, outcomes[which]);
                    saveProbe();
                    render();
                    if (!probe.allReported()) {
                        Toast.makeText(this, "Recorded. Finish the remaining steps.",
                                Toast.LENGTH_SHORT).show();
                    } else if (probe.confirmsKeyNavigation()) {
                        Toast.makeText(this, "Tab and Enter confirmed. Multi-column entry unlocked.",
                                Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "Navigation not confirmed. Entry stays single-column.",
                                Toast.LENGTH_LONG).show();
                    }
                })
                .show();
    }

    // ------------------------------------------------------------------ plan screen

    private void explainPlanScreen() {
        new AlertDialog.Builder(this)
                .setTitle("Plan screen")
                .setMessage("The plan screen is the next step to build: choose a template or enter rows, "
                        + "review the exact cells and formulas, set the starting cell, then press Prepare.\n\n"
                        + "It is deliberately not wired yet. Until the probe confirms Tab and Enter, "
                        + "multi-column plans cannot be prepared at all.")
                .setPositiveButton("OK", null)
                .show();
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
