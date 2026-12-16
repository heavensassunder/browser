package app.excelpilot;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Versioned data format for local drafts and AI-generated tables. Never executable code. */
final class TableJson {
    private TableJson() {}
    static JSONObject encode(TableModel table, String sheet, String start, String pace) throws JSONException {
        JSONObject obj = new JSONObject().put("version", 1).put("sheet", sheet).put("start", start).put("pace", pace);
        JSONArray headings = new JSONArray(); for (String h : table.headings) headings.put(h);
        JSONArray rows = new JSONArray();
        for (int r = 0; r < table.values.size(); r++) {
            JSONArray row = new JSONArray();
            for (int c = 0; c < table.headings.size(); c++) row.put(new JSONObject()
                    .put("kind", table.formulas.get(r).get(c) ? "FORMULA" : "TEXT")
                    .put("value", table.values.get(r).get(c)));
            rows.put(row);
        }
        return obj.put("headings", headings).put("rows", rows);
    }
    static TableModel decode(JSONObject obj) throws JSONException {
        JSONArray heads = obj.getJSONArray("headings"), rows = obj.getJSONArray("rows");
        if (heads.length() < 1 || heads.length() > TableModel.MAX_UI_COLUMNS || rows.length() > TableModel.MAX_UI_ROWS
                || (long)heads.length() * (rows.length() + 1) > EntryPlan.MAX_CELLS)
            throw new JSONException("Table dimensions exceed the editor limits.");
        TableModel table = new TableModel(); table.removeRow();
        while (table.headings.size() < heads.length()) table.addColumn();
        for (int c = 0; c < heads.length(); c++) {
            if (!(heads.get(c) instanceof String)) throw new JSONException("Heading must be text.");
            String heading = heads.getString(c);
            table.headings.set(c, heading);
        }
        for (int r = 0; r < rows.length(); r++) {
            JSONArray row = rows.getJSONArray(r);
            if (row.length() != heads.length()) throw new JSONException("Row width does not match headings.");
            table.addRow();
            for (int c = 0; c < row.length(); c++) {
                JSONObject cell = row.getJSONObject(c);
                if (!(cell.get("value") instanceof String) || !(cell.get("kind") instanceof String))
                    throw new JSONException("Invalid cell value or kind.");
                String kind = cell.getString("kind");
                if (!kind.equals("TEXT") && !kind.equals("FORMULA")) throw new JSONException("Unknown cell kind.");
                String value = cell.getString("value");
                table.values.get(r).set(c, value);
                table.formulas.get(r).set(c, kind.equals("FORMULA"));
            }
        }
        return table;
    }
}
