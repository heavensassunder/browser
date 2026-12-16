package app.excelpilot;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

/** Explicitly approved HTTPS requests; no retries, key rotation, or code execution. */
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
    boolean isCancelled() { return cancelled; }
    TableModel generate(String key, String model, String prompt) throws Exception {
        String instruction = "Create a practical, small table for Excel, based on the user's request. "
                + "Return only a JSON object with keys headings and rows. Headings is an array of strings; "
                + "rows is an array of arrays. Each cell is an object with kind TEXT or FORMULA and a string value. "
                + "Example: {\"headings\":[\"Item\",\"Amount\"],\"rows\":[[{\"kind\":\"TEXT\",\"value\":\"Pen\"},{\"kind\":\"TEXT\",\"value\":\"5\"}]]}. "
                + "Every row has the same number of cells as headings. Do not include empty cells. "
                + "Only use FORMULA when the user requests a formula; formula values must start with =. "
                + "Maximum 12 columns, 100 data rows; no code or instructions.";
        return send(key, model, prompt, instruction);
    }
    TableModel generateBatch(String key, String model, String prompt, java.util.List<String> headings, int rowsSoFar, int batch) throws Exception {
        String instruction = "Create one batch of a longer Excel table from the request. "
                + "Return only JSON with headings and rows. Headings is an array of strings; rows is an array of arrays. "
                + "Use ordinary strings or numbers for text cells. Only if formulas are explicitly requested, use "
                + "a cell object with kind FORMULA and value starting with =. No code or instructions. "
                + "Use 1 to 12 columns and aim for 40 new data rows (at most 100). Every row must match the headings width. "
                + "Do not use blank cells, embedded line breaks or tabs. Values must be at most 2000 characters each. "
                + "Make distinct, realistic example rows without claiming they are factual. Do not repeat headings as a row.";
        String batchPrompt = prompt + "\n\nBatch " + batch + "; already generated " + rowsSoFar + " data rows. "
                + "Produce the next distinct rows rather than summarizing or stopping early. If the table includes a row or record number, start at " + (rowsSoFar + 1) + ".";
        if (headings != null) batchPrompt += " Use exactly these same headings, spelling and order: " + new JSONArray(headings).toString();
        return send(key, model, batchPrompt, instruction);
    }
    private TableModel send(String key, String model, String prompt, String instruction) throws Exception {
        if (!validKey(key) || !validModel(model)) throw new Failure("Check the selected Gemini key and model.");
        JSONObject body = requestBody(prompt, instruction);
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        HttpsURLConnection http = (HttpsURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent").openConnection();
        connection = http;
        try {
            if (cancelled) throw new Failure("Request cancelled.");
            http.setConnectTimeout(15000); http.setReadTimeout(300000); http.setInstanceFollowRedirects(false);
            http.setUseCaches(false); http.setRequestMethod("POST"); http.setDoOutput(true);
            http.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            http.setRequestProperty("x-goog-api-key", key); http.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = http.getOutputStream()) { out.write(bytes); }
            int status = http.getResponseCode();
            if (status != 200) {
                if (status == 400) throw new Failure("Gemini rejected the request (HTTP 400). Check the model ID and try a shorter prompt.");
                if (status == 404) throw new Failure("Gemini model not found (HTTP 404). Choose an available Gemini model in key settings.");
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
    static JSONObject requestBody(String prompt, String instruction) throws Exception {
        return new JSONObject().put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", instruction))))
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                        .put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))))
                .put("generationConfig", new JSONObject().put("maxOutputTokens", 8192));
    }

    static TableModel parseResponse(String raw) throws Exception {
        try {
            JSONObject response = new JSONObject(raw);
            JSONArray candidates = response.optJSONArray("candidates");
            JSONObject candidate = candidates == null ? null : candidates.optJSONObject(0);
            if (candidate == null) throw new Failure("Gemini returned no table. Try a different prompt or check content filtering.");
            String finish = candidate.optString("finishReason");
            if ("MAX_TOKENS".equals(finish)) throw new Failure("Gemini's response was cut short. Ask for a smaller table.");
            if (!"STOP".equals(finish)) throw new Failure("Gemini did not complete the draft. Try a smaller or different request.");
            JSONArray parts = candidate.getJSONObject("content").getJSONArray("parts");
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.getJSONObject(i);
                if (!part.optBoolean("thought", false) && part.opt("text") instanceof String) result.append(part.getString("text"));
            }
            String text = result.toString().trim();
            if (text.startsWith("```")) {
                int lineEnd = text.indexOf('\n');
                if (lineEnd < 0 || !text.endsWith("```")) throw new Failure("Gemini returned an incomplete table. Ask for a smaller table.");
                text = text.substring(lineEnd + 1, text.length() - 3).trim();
            }
            JSONObject data = new JSONObject(text);
            JSONArray rows = data.getJSONArray("rows");
            if (rows.length() == 0) throw new Failure("Gemini returned headings but no data rows. Ask for example rows.");
            // Some models return ordinary values instead of typed cell objects. Such values
            // are TEXT only; a leading '=' is rejected by normal plan validation, never promoted.
            for (int r = 0; r < rows.length(); r++) {
                JSONArray row = rows.getJSONArray(r);
                for (int c = 0; c < row.length(); c++) {
                    Object value = row.get(c);
                    if (value instanceof String || value instanceof Number || value instanceof Boolean)
                        row.put(c, new JSONObject().put("kind", "TEXT").put("value", value.toString()));
                }
            }
            TableModel table = TableJson.decode(data);
            table.build("Sheet1", "A1", true);
            return table;
        } catch (Failure known) { throw known; }
        catch (Exception malformed) {
            throw new Failure("Gemini returned a table that could not be validated. Try a smaller request and explicitly ask for formulas you need.");
        }
    }
}
