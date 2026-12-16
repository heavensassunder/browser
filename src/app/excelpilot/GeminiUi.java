package app.excelpilot;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Toast;

/** Optional BYO-key generation; no data is sent until the user confirms the prompt. */
final class GeminiUi {
    private final Activity activity;
    private final GeminiVault vault;
    private volatile GeminiClient active;
    GeminiUi(Activity activity) { this.activity = activity; this.vault = new GeminiVault(activity); }

    void settings() {
        LinearLayout form = new LinearLayout(activity); form.setOrientation(LinearLayout.VERTICAL);
        Spinner slot = new Spinner(activity);
        String[] names = new String[3];
        for (int i = 0; i < names.length; i++) names[i] = "Key slot " + (i + 1) + (vault.has(i) ? " (saved)" : " (empty)");
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); slot.setAdapter(adapter); slot.setSelection(vault.active()); form.addView(slot);
        EditText model = new EditText(activity); model.setSingleLine(); model.setHint("Gemini model ID"); model.setText(vault.model()); form.addView(model);
        EditText secret = new EditText(activity); secret.setSingleLine(); secret.setHint("New API key (leave blank to keep saved key)");
        secret.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD); form.addView(secret);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Gemini key settings")
                .setMessage("Keys are encrypted on this device. Select a slot manually; keys are never switched automatically. Leave the key blank to keep the selected saved key.")
                .setView(form).setNegativeButton("Cancel", null).setNeutralButton("Delete slot", null).setPositiveButton("Save selection", null).create();
        dialog.setOnDismissListener(d -> secret.setText(""));
        dialog.show(); dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            int selected = slot.getSelectedItemPosition();
            new AlertDialog.Builder(activity).setMessage("Delete the key in slot " + (selected + 1) + "?")
                    .setNegativeButton("Cancel", null).setPositiveButton("Delete", (d, w) -> { vault.forget(selected); dialog.dismiss(); }).show();
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int selected = slot.getSelectedItemPosition(); String key = secret.getText().toString().trim(); String modelId = model.getText().toString().trim();
            if ((!key.isEmpty() && !GeminiClient.validKey(key)) || (key.isEmpty() && !vault.has(selected))) { secret.setError("Enter a valid key or select a saved slot."); return; }
            if (!GeminiClient.validModel(modelId)) { model.setError("Enter a Gemini model ID, such as gemini-flash-latest."); return; }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            new Thread(() -> {
                try {
                    vault.save(selected, key, modelId);
                    activity.runOnUiThread(() -> { if (!activity.isDestroyed()) { dialog.dismiss(); Toast.makeText(activity, "Gemini slot selected.", Toast.LENGTH_SHORT).show(); } });
                } catch (Exception ex) {
                    activity.runOnUiThread(() -> { if (!activity.isDestroyed()) { dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true); secret.setError("Could not save securely on this device."); } });
                }
            }, "Encrypt Gemini key").start();
        });
    }

    interface Result { void accept(TableModel table); }
    void cancel() {
        GeminiClient pending = active;
        active = null;
        if (pending != null) pending.cancel();
    }
    void generate(Result result, String paceInput, boolean labMode, boolean breaks, boolean varied) {
        if (active != null) { Toast.makeText(activity, "A Gemini request is already running.", Toast.LENGTH_SHORT).show(); return; }
        if (!vault.has(vault.active())) { new AlertDialog.Builder(activity).setMessage("Add and select your own Gemini API key first.").setPositiveButton("Key settings", (d, w) -> settings()).setNegativeButton("Cancel", null).show(); return; }
        LinearLayout form = new LinearLayout(activity); form.setOrientation(LinearLayout.VERTICAL);
        EditText prompt = new EditText(activity); prompt.setHint("Describe the spreadsheet you want"); prompt.setMinLines(3); form.addView(prompt);
        EditText hours = new EditText(activity); hours.setSingleLine();
        hours.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        hours.setHint("Optional content length in hours, e.g. 2 or 5"); form.addView(hours);
        String reference = labMode ? "Lab Mode: estimates use a 2 CPS reference only; actual random typing and breaks are unpredictable."
                : "The length estimate uses your normal pace (" + paceInput + " CPS) and optional timing breaks. It does not change your pace or target-duration settings.";
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Draft with Gemini")
                .setMessage("Leave hours blank for one small draft. Enter hours to request multiple batches, up to 30 requests, until the estimated typing time is reached. "
                        + "This can take time, consume quota and incur charges. Your prompt is sent with each request; headings generated in the first batch are sent again for consistency. "
                        + "The existing table is not sent. Google may receive whatever you enter here. " + reference)
                .setView(form).setNegativeButton("Cancel", null).setPositiveButton("Send request", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = prompt.getText().toString();
            if (text.trim().isEmpty() || text.length() > 12000) { prompt.setError("Enter a request up to 12,000 characters."); return; }
            String duration = hours.getText().toString().trim(); double target = 0, pace = 2;
            if (!duration.isEmpty()) {
                try { target = Double.parseDouble(duration); }
                catch (NumberFormatException invalid) { hours.setError("Enter hours as a number, such as 2 or 5."); return; }
                if (!Double.isFinite(target) || target <= 0 || target > 12) { hours.setError("Choose a duration greater than 0 and at most 12 hours."); return; }
                if (!labMode) {
                    try { pace = Double.parseDouble(paceInput.trim()); }
                    catch (NumberFormatException invalid) { hours.setError("Set a valid normal typing pace in the workspace first."); return; }
                    if (!(pace >= 1 && pace <= 3.5)) { hours.setError("Set a normal pace from 1 to 3.5 CPS in the workspace first."); return; }
                }
            }
            int selected = vault.active(); String model = vault.model();
            dialog.dismiss(); request(text, selected, model, result, target, pace, labMode, breaks, varied);
        });
    }
    private static String duration(long millis) {
        long seconds = (millis + 999) / 1000;
        return (seconds / 3600) + "h " + ((seconds % 3600) / 60) + "m " + (seconds % 60) + "s";
    }
    private void request(String prompt, int slot, String model, Result result, double hours, double pace,
                         boolean labMode, boolean breaks, boolean varied) {
        GeminiClient client = new GeminiClient();
        active = client;
        AlertDialog waiting = new AlertDialog.Builder(activity).setTitle("Generating table")
                .setMessage("Sending your request to Gemini. No Excel input is sent.")
                .setNegativeButton(hours > 0 ? "Stop and review completed batches" : "Cancel request", null).setCancelable(false).create();
        waiting.show();
        waiting.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(v -> {
            client.cancel(); waiting.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            waiting.setMessage("Stopping the current request. Completed batches, if any, will be offered for review.");
        });
        new Thread(() -> {
            try {
                String key = vault.unlock(slot);
                GeminiSeries.Result series = null;
                TableModel table;
                if (hours > 0) {
                    series = GeminiSeries.run((headings, rows, batch) -> client.generateBatch(key, model, prompt, headings, rows, batch),
                            (long)Math.ceil(hours * 3600000), pace, !labMode && breaks, !labMode && varied,
                            (next, rows, estimated) -> activity.runOnUiThread(() -> {
                                if (active == client && waiting.isShowing() && !client.isCancelled())
                                    waiting.setMessage("Request " + next + " of " + GeminiSeries.MAX_REQUESTS + ". Completed " + rows + " rows; estimated active time " + duration(estimated) + ". No Excel input is sent.");
                            }), client::isCancelled);
                    table = series.table;
                } else table = client.generate(key, model, prompt);
                final GeminiSeries.Result completed = series;
                final TableModel completedTable = table;
                activity.runOnUiThread(() -> {
                    if (active != client || activity.isDestroyed() || !waiting.isShowing()) return;
                    active = null; waiting.dismiss();
                    if (completedTable == null || (completed == null && client.isCancelled())) { Toast.makeText(activity, "Stopped; no completed batch was available.", Toast.LENGTH_LONG).show(); return; }
                    String summary = completed == null ? "Gemini returned a draft."
                            : "Completed " + completedTable.values.size() + " rows in " + completed.requests + " requests. "
                            + "Estimated active time at the reference pace: " + duration(completed.estimatedMs) + ". "
                            + (completed.reached ? "The requested estimate was reached." : "The requested estimate was not reached. " + completed.reason)
                            + (labMode ? " Lab Mode's actual time is unpredictable." : "");
                    new AlertDialog.Builder(activity).setTitle("Replace the current table?")
                            .setMessage(summary + " Gemini may repeat rows, invent information or produce unsafe formulas. Review every cell. No input has been sent to Excel.")
                            .setNegativeButton("Keep current table", null).setPositiveButton("Use draft", (d, w) -> result.accept(completedTable)).show();
                });
            } catch (Exception failure) {
                activity.runOnUiThread(() -> {
                    if (active != client || activity.isDestroyed() || !waiting.isShowing()) return;
                    active = null; waiting.dismiss();
                    String message;
                    if (client.isCancelled()) message = "Request stopped. No completed batch was available.";
                    else if (failure instanceof GeminiClient.Failure) message = failure.getMessage();
                    else if (failure instanceof java.net.SocketTimeoutException) message = "Gemini took too long to respond. Check the connection and try a smaller request.";
                    else if (failure instanceof java.io.IOException) message = "Could not reach Gemini. Check your internet connection and try again.";
                    else message = "Could not open the selected key or read the response. Check key settings and try a smaller request.";
                    new AlertDialog.Builder(activity).setTitle("Gemini request failed").setMessage(message).setPositiveButton("OK", null).show();
                });
            }
        }, "Gemini table request").start();
    }
}
