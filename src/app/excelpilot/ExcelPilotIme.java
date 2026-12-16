package app.excelpilot;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.InputConnection;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * The keyboard panel: the only place that touches an {@link InputConnection}.
 *
 * Two jobs, deliberately kept apart:
 *  1. the navigation probe — send one real key event (or one bit of text) per press,
 *     so the user can observe Excel;
 *  2. running a reviewed plan — paced entry with Pause/Resume/Stop.
 *
 * The important detail: navigation is always a full KeyEvent down/up pair. A '\t' or
 * '\n' character is never used as a substitute for the Tab or Enter key.
 */
public final class ExcelPilotIme extends InputMethodService {

    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView status;
    private LinearLayout probeRow;
    private ProgressBar progressBar;
    private TimingProfile currentTiming;
    private LabProfile currentLab;
    private Button start;
    private Button pause;
    private Button stop;
    private EntrySession session;
    private volatile InputConnection connection;
    private boolean ownEditor;
    private boolean loading;
    private int inputEpoch, loadToken;

    @Override public View onCreateInputView() {
        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(10 * density);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(pad, pad, pad, pad);
        panel.setBackgroundColor(0xFF11161D);

        status = new TextView(this);
        status.setTextColor(0xFFDCE6F2);
        status.setTextSize(13);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(status);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        panel.addView(progressBar, new LinearLayout.LayoutParams(-1, -2));

        // Probe controls: one press per step, nothing automatic.
        probeRow = new LinearLayout(this);
        probeRow.setOrientation(LinearLayout.HORIZONTAL);
        for (NavigationProbe.Signal signal : NavigationProbe.Signal.values()) {
            Button probeButton = button(signal.name().replace("KEY_", "").replace("TEXT_", "TXT "));
            probeButton.setContentDescription(signal.label);
            probeButton.setOnClickListener(v -> sendProbe(signal));
            probeRow.addView(probeButton, weight());
        }
        probeRow.setVisibility(View.GONE);
        Button backspaceProbe = button("Test Backspace (disposable cell only)");
        backspaceProbe.setVisibility(View.GONE);
        backspaceProbe.setOnClickListener(v -> sendBackspaceProbe());
        Button toggleProbe = button("Navigation test");
        toggleProbe.setOnClickListener(v -> {
            int visibility = probeRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE;
            probeRow.setVisibility(visibility); backspaceProbe.setVisibility(visibility);
        });
        panel.addView(toggleProbe, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(probeRow, new LinearLayout.LayoutParams(-1, -2));
        panel.addView(backspaceProbe, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        start = button("Start");
        pause = button("Pause");
        stop = button("Stop");
        row.addView(start, weight());
        row.addView(pause, weight());
        row.addView(stop, weight());
        panel.addView(row, new LinearLayout.LayoutParams(-1, -2));

        start.setOnClickListener(v -> onStart());
        pause.setOnClickListener(v -> onPauseResume());
        stop.setOnClickListener(v -> onStop());
        setControls(PendingSpec.isReady(this), false, false);
        status.setText(defaultMessage() + (PendingSpec.isReady(this) ? "\n\nReviewed plan ready. Select the correct Excel cell, then press Start." : ""));
        return panel;
    }

    private String defaultMessage() {
        return "ExcelPilot. Nothing is sent until you press a button.\n\n"
                + "Open Navigation test for the individual test buttons.";
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMargins(3, 0, 3, 0);
        return params;
    }

    private Button button(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setMinHeight(Math.round(44 * getResources().getDisplayMetrics().density));
        button.setTextSize(11);
        return button;
    }

    private void setControls(boolean startEnabled, boolean pauseEnabled, boolean stopEnabled) {
        start.setEnabled(startEnabled);
        pause.setEnabled(pauseEnabled);
        stop.setEnabled(stopEnabled);
    }

    private void setKeepScreenOn(boolean enabled) {
        if (getWindow() == null || getWindow().getWindow() == null) return;
        if (enabled) getWindow().getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // ------------------------------------------------------------------ probe

    /**
     * Sends exactly one probe step and reports what the Android side accepted.
     * This says nothing about what Excel did; only the user can see that.
     */
    private void sendProbe(NavigationProbe.Signal signal) {
        if (ownEditor) { status.setText("Switch to the Bluetooth Keyboard app before sending anything."); return; }
        if (session != null) {
            status.setText("A plan is running. Stop it before probing.");
            return;
        }
        InputConnection current = getCurrentInputConnection();
        if (current == null) {
            status.setText("No focused text field. Focus the Bluetooth Keyboard app's field first.");
            return;
        }

        boolean accepted;
        if (signal.isKeyEvent()) {
            int code = signal.key.androidKeyCode();
            boolean down = current.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            boolean up = current.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
            accepted = down && up;
        } else {
            accepted = current.commitText("probe", 1);
        }

        String sent = signal.isKeyEvent()
                ? "Sent a real " + signal.label + "."
                : "Committed the text 'probe'.";
        status.setText(sent + (accepted
                ? "\n\nAndroid accepted it. Look at Excel and record what happened in the app.\n\n"
                : "\n\nAndroid reported a rejection. Check Excel; a partial key event may have arrived.\n\n")
                + "Note: acceptance here does not prove Excel moved.");
    }

    private void sendBackspaceProbe() {
        if (ownEditor || session != null) { status.setText("Switch to the Bluetooth Keyboard app and stop any running plan first."); return; }
        InputConnection current = getCurrentInputConnection();
        if (current == null) { status.setText("No focused Bluetooth Keyboard field."); return; }
        boolean down = current.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyNav.Key.BACKSPACE.androidKeyCode()));
        boolean up = current.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyNav.Key.BACKSPACE.androidKeyCode()));
        status.setText((down && up ? "Android accepted Backspace." : "Android reported rejection; part of the event may have arrived.")
                + " Inspect the disposable Excel cell. This app cannot verify what changed.");
    }

    // ------------------------------------------------------------------ plan run

    private void onStart() {
        if (ownEditor) { status.setText("Switch to the Bluetooth Keyboard app before starting."); return; }
        connection = getCurrentInputConnection();
        if (connection == null) {
            status.setText("No focused text field. Focus the Bluetooth Keyboard app's field and try again.");
            return;
        }
        if (!PendingSpec.isReady(this)) {
            status.setText("No reviewed plan is prepared.\n\n"
                    + "Open ExcelPilot, review a plan, then press Prepare. "
                    + "Nothing will be sent from here.");
            return;
        }
        if (loading || session != null) return;
        loading = true;
        final int token = ++loadToken, epoch = inputEpoch;
        setControls(false, false, false);
        status.setText("Loading the reviewed plan. Nothing has been sent.");
        new Thread(() -> {
            PendingSpec.Prepared prepared = PendingSpec.read(this);
            main.post(() -> {
                if (token != loadToken) return;
                loading = false;
                if (epoch != inputEpoch || ownEditor || connection == null || getCurrentInputConnection() == null) {
                    status.setText("The focused field changed while loading. Focus the Bluetooth Keyboard field and try again.");
                    setControls(!ownEditor && connection != null && PendingSpec.isReady(this), false, false);
                    return;
                }
                startPrepared(prepared);
            });
        }, "Load reviewed plan").start();
    }

    private void startPrepared(PendingSpec.Prepared prepared) {
        if (prepared == null) {
            status.setText("The prepared plan could not be loaded, so nothing was sent.");
            setControls(!ownEditor && PendingSpec.isReady(this), false, false);
            return;
        }
        EntryPlan plan = prepared.plan;
        if (plan.columns() > 1 && !getSharedPreferences("excelpilot.probe", MODE_PRIVATE)
                .getBoolean("probe.sequence.v1", false)) {
            status.setText("Multi-column row transition is not confirmed. Nothing was sent; verify it in the app settings.");
            setControls(true, false, false); return;
        }
        currentLab = prepared.lab;
        if (currentLab != null && currentLab.typoPercent > 0
                && !getSharedPreferences("excelpilot.probe", MODE_PRIVATE).getBoolean("lab.backspace.v1", false)) {
            status.setText("Test and confirm Backspace in Lab settings before starting typos. Nothing was sent."); setControls(true, false, false); return;
        }
        currentTiming = currentLab == null ? prepared.timing : null;
        if (currentLab == null && currentTiming == null) { status.setText("Prepared timing is invalid; review and prepare again. Nothing was sent."); setControls(true, false, false); return; }
        session = currentLab == null
                ? new EntrySession(plan, currentTiming, new Bridge(), progress -> main.post(() -> render(progress)))
                : new EntrySession(plan, currentLab, new Bridge(), progress -> main.post(() -> render(progress)));
        session.start();
        setKeepScreenOn(true);
        setControls(false, true, true);
        new Thread(session, "ExcelPilot entry").start();
    }

    private void onPauseResume() {
        if (session == null) return;
        if (session.phase() == EntrySession.Phase.PAUSED) {
            session.resume();
            pause.setText("Pause");
        } else {
            session.pause();
            pause.setText("Resume");
        }
    }

    private void onStop() {
        if (session == null) return;
        session.stop();
        setControls(false, false, false);
    }

    private void render(EntrySession.Progress progress) {
        if (status == null) return;
        StringBuilder text = new StringBuilder(progress.message);
        text.append('\n').append(progress.charactersSent).append('/').append(progress.charactersTotal)
                .append(" intended characters accepted by Android");
        if (currentLab != null) {
            text.append("\nLAB MODE: random timing (maximum 4 CPS), ").append(currentLab.typoPercent)
                    .append("% typo chance; pauses up to ").append(currentLab.maxPauseSeconds).append(" seconds.")
                    .append(currentLab.leaveSomeUncorrected ? " Some typos are intentionally uncorrected." : " Typos are attempted to be corrected.");
        } else if (currentTiming != null) {
            text.append("\nInterval: ").append(currentTiming.intervalMs).append(" ms baseline; breaks ")
                    .append(currentTiming.breakEvery > 0 ? "on" : "off").append("; varied timing ")
                    .append(currentTiming.varied ? "on" : "off");
        }
        if (progressBar != null) progressBar.setProgress(progress.charactersTotal == 0 ? 0 :
                (int)(100L * progress.charactersSent / progress.charactersTotal));
        boolean finished = progress.phase == EntrySession.Phase.COMPLETE
                || progress.phase == EntrySession.Phase.STOPPED
                || progress.phase == EntrySession.Phase.FAILED;
        if (finished) {
            text.append("\n\nAndroid acceptance does not prove Excel received the entry. Stopping cannot undo it.");
            if (currentLab != null && currentLab.leaveSomeUncorrected && currentLab.typoPercent > 0)
                text.append("\nLab Mode can deliberately leave typos. Inspect every cell.");
            if (progress.phase != EntrySession.Phase.COMPLETE) {
                if (currentLab != null && currentLab.typoPercent > 0)
                    text.append("\nA simulated typo may remain in the current cell. Inspect and fix it manually.");
                if (!progress.currentRef.isEmpty()) text.append("\nLast cell in progress: ").append(progress.currentRef).append(" (not verified).");
                text.append("\nInspect Excel, including the current cell. Choose your own restart point and prepare a new plan; automatic resume could duplicate or overwrite values.");
            }
            SessionLog.record(this, progress);
            setKeepScreenOn(false);
            setControls(false, false, false);
            session = null;
            pause.setText("Pause");
            PendingSpec.clear(this);
        }
        status.setText(text);
    }

    /** The Android side of {@link EntrySession.Output}. */
    private final class Bridge implements EntrySession.Output {
        @Override public boolean type(String text) {
            InputConnection current = connection;
            return current != null && current.commitText(text, 1);
        }

        @Override public boolean press(KeyNav.Key key) {
            InputConnection current = connection;
            if (current == null) return false;
            int code = key.androidKeyCode();
            boolean down = current.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
            boolean up = current.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
            return down && up;
        }
    }

    // ------------------------------------------------------------------ lifecycle

    @Override public void onStartInput(android.view.inputmethod.EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        inputEpoch++;
        connection = getCurrentInputConnection();
        ownEditor = info != null && getPackageName().equals(info.packageName);
    }

    @Override public void onStartInputView(android.view.inputmethod.EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (session == null && !loading && start != null) {
            boolean ready = PendingSpec.isReady(this);
            if (progressBar != null) progressBar.setProgress(0);
            setControls(ready && !ownEditor, false, false);
            status.setText(defaultMessage() + (ready ? "\n\nReviewed plan ready. Select the correct Excel cell, then press Start." : ""));
        }
    }

    @Override public void onFinishInput() {
        inputEpoch++;
        connection = null;
        super.onFinishInput();
    }

    @Override public void onFinishInputView(boolean finishingInput) {
        loadToken++; loading = false;
        if (session != null) session.stop();
        super.onFinishInputView(finishingInput);
    }

    @Override public void onDestroy() {
        loadToken++; loading = false;
        if (session != null) session.stop();
        setKeepScreenOn(false);
        connection = null;
        super.onDestroy();
    }
}
