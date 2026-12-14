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

    static boolean save(Context context, EntryPlan plan) {
        try {
            JSONObject object = new JSONObject();
            object.put("sheet", plan.sheetName());
            object.put("start", plan.startRef());
            object.put("heading", plan.headings().get(0));
            JSONArray rows = new JSONArray();
            for (List<EntryPlan.Cell> row : plan.rows()) {
                JSONObject cell = new JSONObject();
                cell.put("kind", row.get(0).kind.name());
                cell.put("value", row.get(0).value);
                rows.put(cell);
            }
            object.put("rows", rows);
            return context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit()
                    .putString(KEY, object.toString()).commit();
        } catch (Exception failure) { return false; }
    }

    static boolean isReady(Context context) { return load(context) != null; }
    static int pace(Context context) { return EntrySession.DEFAULT_CPS; }
    static void clear(Context context) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(KEY).commit();
    }

    static EntryPlan load(Context context) {
        String json = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY, null);
        if (json == null) return null;
        try {
            JSONObject object = new JSONObject(json);
            JSONArray input = object.getJSONArray("rows");
            List<List<String>> rows = new ArrayList<>();
            List<List<EntryPlan.Kind>> kinds = new ArrayList<>();
            for (int i = 0; i < input.length(); i++) {
                JSONObject cell = input.getJSONObject(i);
                rows.add(Collections.singletonList(cell.getString("value")));
                kinds.add(Collections.singletonList(EntryPlan.Kind.valueOf(cell.getString("kind"))));
            }
            return EntryPlan.build(object.getString("sheet"), object.getString("start"),
                    KeyNav.SINGLE_COLUMN, Collections.singletonList(object.getString("heading")), rows, kinds);
        } catch (Exception invalid) { return null; }
    }
}
