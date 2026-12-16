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

    static boolean save(Context context, EntryPlan plan, TimingProfile timing, LabProfile lab) {
        if (timing == null) return false;
        try {
            JSONObject object = new JSONObject();
            object.put("sheet", plan.sheetName()); object.put("start", plan.startRef());
            object.put("intervalMs", timing.intervalMs);
            object.put("breaks", timing.breakEvery > 0);
            object.put("varied", timing.varied);
            object.put("labMode", lab != null);
            if (lab != null) object.put("labSeed", lab.seed).put("labTypos", lab.typoPercent)
                    .put("labPauseChance", lab.pauseChancePercent).put("labMaxPause", lab.maxPauseSeconds)
                    .put("labLeaveUncorrected", lab.leaveSomeUncorrected);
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
    static boolean isLab(Context context) {
        try { return new JSONObject(context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY, "{}"))
                .optBoolean("labMode", false); } catch (Exception invalid) { return false; }
    }
    static LabProfile lab(Context context) {
        try {
            JSONObject data = new JSONObject(context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY, "{}"));
            if (!data.getBoolean("labMode")) return null;
            return new LabProfile(data.getLong("labSeed"), data.getInt("labTypos"),
                    data.getInt("labPauseChance"), data.getInt("labMaxPause"), data.optBoolean("labLeaveUncorrected", false));
        } catch (Exception invalid) { return null; }
    }
    static TimingProfile timing(Context context, EntryPlan plan) {
        try {
            String data = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY, "{}");
            JSONObject object = new JSONObject(data);
            if (object.has("intervalMs")) return TimingProfile.fromStored(plan, object.getInt("intervalMs"), object.optBoolean("breaks", false), object.optBoolean("varied", false));
            return TimingProfile.forPace(plan, object.optDouble("pace", EntrySession.DEFAULT_CPS), false);
        } catch (Exception e) { return null; }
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
