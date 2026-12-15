package app.excelpilot;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;

/** Named drafts contain spreadsheet contents, private to this app until deleted. */
final class DraftStore {
    private final SharedPreferences prefs;
    DraftStore(Context context) { prefs = context.getSharedPreferences("excelpilot.drafts", Context.MODE_PRIVATE); }
    List<String> names() { List<String> names = new ArrayList<>(prefs.getAll().keySet()); Collections.sort(names); return names; }
    boolean has(String name) { return prefs.contains(name); }
    boolean save(String name, JSONObject draft) { return prefs.edit().putString(name, draft.toString()).commit(); }
    JSONObject load(String name) throws Exception { return new JSONObject(prefs.getString(name, "")); }
    void delete(String name) { prefs.edit().remove(name).apply(); }
}
