package app.excelpilot;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

/** One explicitly approved HTTPS request, no retries, rotation, or generated-code execution. */
final class GeminiClient {
    static final class Failure extends Exception {
        private static final long serialVersionUID = 1L;
        Failure(String message) { super(message); }
    }
    private volatile HttpsURLConnection connection;
    private volatile boolean cancelled;
    static boolean validModel(String value) { return value != null && value.matches("gemini-[a-zA-Z0-9][a-zA-Z0-9_.-]{0,99}"); }
    static boolean validKey(String value) { return value != null && value.matches("[a-zA-Z0-9_.-]{12,512}"); }
    void cancel() { cancelled = true; HttpsURLConnection c = connection; if (c != null) new Thread(c::disconnect).start(); }
    TableModel generate(String key, String model, String prompt) throws Exception {
        if (!validKey(key) || !validModel(model)) throw new Failure("Check the selected Gemini key and model.");
        String instruction = "Create a small spreadsheet table. Return ONLY a JSON object with headings (array of strings) and rows (array of arrays). "
                + "Every row cell is an object with kind TEXT or FORMULA and value string. No empty cells. "
                + "Use FORMULA only for explicit requested formulas and include the initial =. "
                + "No markdown, no code, no additional keys. Maximum 12 columns and 100 rows.";
        JSONObject body = new JSONObject().put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", instruction))))
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                        .put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))))
                .put("generationConfig", new JSONObject().put("responseMimeType", "application/json").put("maxOutputTokens", 8192));
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection http = (HttpsURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent").openConnection();
        connection = http;
        try {
            if (cancelled) throw new Failure("Request cancelled.");
            http.setConnectTimeout(15000); http.setReadTimeout(90000); http.setInstanceFollowRedirects(false);
            http.setUseCaches(false); http.setRequestMethod("POST"); http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            http.setRequestProperty("x-goog-api-key", key); http.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = http.getOutputStream()) { out.write(bytes); }
            int status = http.getResponseCode();
            if (status != 200) {
                if (status == 429) throw new Failure("Gemini rate limit reached. Wait for the quota to reset; no key was switched.");
                if (status == 401 || status == 403) throw new Failure("Gemini access denied. Check the selected key and project permissions.");
                throw new Failure("Gemini request failed (HTTP " + status + "). Check your model and connection.");
            }
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (InputStream in = http.getInputStream()) {
                byte[] chunk = new byte[8192]; int n;
                while ((n = in.read(chunk)) != -1) {
                    if (cancelled) throw new Failure("Request cancelled.");
                    if (buffer.size() + n > 1024 * 1024) throw new Failure("Gemini response was too large.");
                    buffer.write(chunk, 0, n);
                }
            }
            return parseResponse(buffer.toString("UTF-8"));
        } finally { connection = null; http.disconnect(); }
    }
    static TableModel parseResponse(String raw) throws Exception {
        JSONObject response = new JSONObject(raw);
        JSONObject candidate = response.getJSONArray("candidates").getJSONObject(0);
        if (!"STOP".equals(candidate.optString("finishReason"))) throw new Failure("Gemini did not finish the draft. Try a smaller request.");
        JSONArray parts = candidate.getJSONObject("content").getJSONArray("parts"); StringBuilder result = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.getJSONObject(i);
            if (!part.optBoolean("thought", false) && part.opt("text") instanceof String) result.append(part.getString("text"));
        }
        TableModel table = TableJson.decode(new JSONObject(result.toString()));
        table.build("Sheet1", "A1", true);
        return table;
    }

}
