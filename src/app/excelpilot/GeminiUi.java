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
    void generate(Result result) {
        if (active != null) { Toast.makeText(activity, "A Gemini request is already running.", Toast.LENGTH_SHORT).show(); return; }
        if (!vault.has(vault.active())) { new AlertDialog.Builder(activity).setMessage("Add and select your own Gemini API key first.").setPositiveButton("Key settings", (d, w) -> settings()).setNegativeButton("Cancel", null).show(); return; }
        EditText prompt = new EditText(activity); prompt.setHint("Describe the spreadsheet you want"); prompt.setMinLines(3);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Draft with Gemini")
                .setMessage("Only the text you enter here is sent to Google, using the selected key and model. Do not include confidential information unless you intend to share it. The current table is not sent. Charges and quotas may apply.")
                .setView(prompt).setNegativeButton("Cancel", null).setPositiveButton("Send request", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = prompt.getText().toString();
            if (text.trim().isEmpty() || text.length() > 12000) { prompt.setError("Enter a request up to 12,000 characters."); return; }
            int selected = vault.active(); String model = vault.model();
            dialog.dismiss(); request(text, selected, model, result);
        });
    }
    private void request(String prompt, int slot, String model, Result result) {
        GeminiClient client = new GeminiClient();
        active = client;
        AlertDialog waiting = new AlertDialog.Builder(activity).setTitle("Generating table")
                .setMessage("Sending your request to Gemini. No Excel input is sent.")
                .setNegativeButton("Cancel request", (d, w) -> cancel()).setCancelable(false).show();
        new Thread(() -> {
            try {
                String key = vault.unlock(slot);
                TableModel table = client.generate(key, model, prompt);
                activity.runOnUiThread(() -> {
                    if (active != client || activity.isDestroyed() || !waiting.isShowing()) return;
                    active = null;
                    waiting.dismiss();
                    new AlertDialog.Builder(activity).setTitle("Replace the current table?")
                            .setMessage("Gemini returned a draft. It may contain errors or unsafe formulas. Review every cell. No input has been sent to Excel.")
                            .setNegativeButton("Keep current table", null).setPositiveButton("Use draft", (d, w) -> result.accept(table)).show();
                });
            } catch (Exception failure) {
                activity.runOnUiThread(() -> {
                    if (active != client || activity.isDestroyed() || !waiting.isShowing()) return;
                    active = null;
                    waiting.dismiss();
                    // Network and parsing errors must never expose a key, prompt or response body.
                    String message;
                    if (failure instanceof GeminiClient.Failure) message = failure.getMessage();
                    else if (failure instanceof java.net.SocketTimeoutException) message = "Gemini took too long to respond. Check the connection and try a smaller request.";
                    else if (failure instanceof java.io.IOException) message = "Could not reach Gemini. Check your internet connection and try again.";
                    else message = "Could not open the selected key or read the response. Check key settings and try a smaller request.";
                    new AlertDialog.Builder(activity).setTitle("Gemini request failed").setMessage(message).setPositiveButton("OK", null).show();
                });
            }
        }, "Gemini table request").start();
    }
}
