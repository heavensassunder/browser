package app.excelpilot;

import org.json.JSONArray;
import org.json.JSONObject;

/** Optional JVM JSON tests: run with a real org.json implementation via test-json.sh. */
public final class JsonTest {
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private static void reject(String json) throws Exception {
        try { GeminiClient.parseResponse(response(json)); }
        catch (Exception expected) { return; }
        throw new AssertionError("Invalid Gemini output was accepted: " + json);
    }
    private static String response(String text) throws Exception {
        return new JSONObject().put("candidates", new JSONArray().put(new JSONObject().put("finishReason", "STOP")
                .put("content", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", text)))))).toString();
    }
    public static void main(String[] args) throws Exception {
        TableModel table = new TableModel(); table.headings.set(0, "Item"); table.values.get(0).set(0, "A | B");
        table.addColumn(); table.headings.set(1, "Total"); table.values.get(0).set(1, "=2*5"); table.formulas.get(0).set(1, true);
        JSONObject saved = TableJson.encode(table, "Sheet1", "B2", "2.5");
        TableModel loaded = TableJson.decode(new JSONObject(saved.toString()));
        check(loaded.values.get(0).get(0).equals("A | B"), "draft roundtrip preserves text");
        check(loaded.formulas.get(0).get(1), "draft roundtrip preserves formula kind");
        TableModel generated = GeminiClient.parseResponse(response(saved.toString()));
        check(generated.build("Sheet1", "A1", true).rows().get(0).get(1).value.equals("=2*5"), "Gemini formula validated");
        reject("{\"headings\":[\"H\"],\"rows\":[[{\"kind\":\"TEXT\",\"value\":\"=1+2\"}]]}");
        reject("{\"headings\":[\"H\"],\"rows\":[[{\"kind\":\"CODE\",\"value\":\"abc\"}]]}");
        reject("{\"headings\":[\"H\",\"B\"],\"rows\":[[{\"kind\":\"TEXT\",\"value\":\"x\"}]]}");
        reject("{\"headings\":[\"H\"],\"rows\":[[{\"kind\":\"TEXT\",\"value\":3}]]}");
        reject("not json");
        reject("{\"headings\":[\"H\"],\"rows\":[]}");
        reject("{\"headings\":[\"H\"],\"rows\":[[\"=1+2\"]]}");
        TableModel flexible = GeminiClient.parseResponse(response("```json\n{\"headings\":[\"Item\",\"Count\"],\"rows\":[[\"Pen\",3]]}\n```"));
        check(flexible.values.get(0).get(0).equals("Pen") && flexible.values.get(0).get(1).equals("3"), "fenced plain-cell response supported");
        check(!flexible.formulas.get(0).get(1), "plain values are never promoted to formulas");
        JSONObject request = GeminiClient.requestBody("test", "instruction");
        check(!request.getJSONObject("generationConfig").has("responseMimeType"), "request remains compatible with Keyloom's endpoint format");
        JSONObject truncated = new JSONObject(response(saved.toString()));
        truncated.getJSONArray("candidates").getJSONObject(0).put("finishReason", "MAX_TOKENS");
        try { GeminiClient.parseResponse(truncated.toString()); throw new AssertionError("Truncated AI response accepted"); }
        catch (GeminiClient.Failure expected) { }
        JSONObject oversized = new JSONObject(saved.toString());
        StringBuilder tooLong = new StringBuilder(); for (int i = 0; i < EntryPlan.MAX_CELL_CHARS + 1; i++) tooLong.append('x');
        oversized.getJSONArray("rows").getJSONArray(0).getJSONObject(0).put("value", tooLong.toString());
        reject(oversized.toString());
        check(!GeminiClient.validModel("gemini-x/../attack"), "model path injection rejected");
        check(!GeminiClient.validKey("bad key"), "malformed key rejected");
        System.out.println("Passed: draft JSON, Gemini JSON validation, malformed responses, key/model validation");
    }
}
