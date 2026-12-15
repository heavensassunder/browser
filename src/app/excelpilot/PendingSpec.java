package app.excelpilot;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Private, temporary hand-off of an explicitly reviewed plan to the IME. */
final class PendingSpec {
    private static final String STORE = "excelpilot";
    private static final String KEY = "reviewedPlan";
    private PendingSpec() {}

    static boolean save(Context context, EntryPlan plan, double pace) {
        if (!(pace >= EntrySession.MIN_CPS && pace <= EntrySession.MAX_CPS)) return false;
        try {
            JSONObject object = new JSONObject();
            object.put("sheet", plan.sheetName()); object.put("start", plan.startRef());
            object.put("pace", pace);
            JSONArray headings = new JSONArray();
            for (String heading : plan.headings()) headings.put(heading);
            object.put("headings", headings);
            JSONArray rows = new JSONArray();
            for (List<EntryPlan.Cell> row : plan.rows()) {
                JSONArray cells = new JSONArray();
                for (EntryPlan.Cell c : row) {
                    JSONObject cell = new JSONObject(); cell.put("kind", c.kind.name()); cell.put("value", c.value); cells.put(cell);
                }
                rows.put(cells);
            }
            object.put("rows", rows);
            return context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().putString(KEY, object.toString()).commit();
        } catch (Exception failure) { return false; }
    }
    static boolean isReady(Context context) { return load(context) != null; }
    static void clear(Context context) { context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(KEY).commit(); }
    static double pace(Context context) {
        try {
            String data = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY, "{}");
            double pace = new JSONObject(data).optDouble("pace", EntrySession.DEFAULT_CPS);
            return pace >= EntrySession.MIN_CPS && pace <= EntrySession.MAX_CPS ? pace : EntrySession.DEFAULT_CPS;
        } catch (Exception e) { return EntrySession.DEFAULT_CPS; }
    }
    static EntryPlan load(Context context) {
        String json = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY, null);
        if (json == null) return null;
        try {
            JSONObject object = new JSONObject(json);
            List<String> headings = new ArrayList<>();
            if (object.has("headings")) {
                JSONArray h = object.getJSONArray("headings");
                for (int i = 0; i < h.length(); i++) headings.add(h.getString(i));
            } else headings.add(object.getString("heading")); // upgrade an already-prepared single-column plan
            JSONArray input = object.getJSONArray("rows");
            List<List<String>> rows = new ArrayList<>(); List<List<EntryPlan.Kind>> kinds = new ArrayList<>();
            for (int i = 0; i < input.length(); i++) {
                JSONArray cells = input.optJSONArray(i);
                if (cells == null) cells = new JSONArray().put(input.getJSONObject(i));
                List<String> values = new ArrayList<>(); List<EntryPlan.Kind> rowKinds = new ArrayList<>();
                for (int j = 0; j < cells.length(); j++) {
                    JSONObject cell = cells.getJSONObject(j); values.add(cell.getString("value"));
                    rowKinds.add(EntryPlan.Kind.valueOf(cell.getString("kind")));
                }
                rows.add(values); kinds.add(rowKinds);
            }
            return EntryPlan.build(object.getString("sheet"), object.getString("start"),
                    headings.size() > 1 ? KeyNav.REAL_KEYS : KeyNav.SINGLE_COLUMN, headings, rows, kinds);
        } catch (Exception invalid) { return null; }
    }
}
