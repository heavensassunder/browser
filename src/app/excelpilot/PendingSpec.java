package app.excelpilot;

import android.content.Context;
import android.util.AtomicFile;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Private, temporary hand-off. Atomic file avoids keeping a large plan in preferences. */
final class PendingSpec {
    private static final String STORE = "excelpilot", KEY = "reviewedPlan", FILE = "reviewed-plan.json", RUN = "activeRun", REV = "planRevision";
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private PendingSpec() {}
    static final class Prepared {
        final EntryPlan plan; final TimingProfile timing; final LabProfile lab; final String revision;
        Prepared(EntryPlan plan, TimingProfile timing, LabProfile lab, String revision) { this.plan = plan; this.timing = timing; this.lab = lab; this.revision = revision; }
    }
    private static AtomicFile file(Context context) { return new AtomicFile(new File(context.getFilesDir(), FILE)); }
    static synchronized boolean save(Context context, EntryPlan plan, TimingProfile timing, LabProfile lab) {
        if (timing == null || hasRun(context)) return false;
        AtomicFile target = file(context); FileOutputStream output = null;
        try {
            JSONObject object = new JSONObject();
            String revision = java.util.UUID.randomUUID().toString();
            object.put("planRevision", revision);
            object.put("sheet", plan.sheetName()); object.put("start", plan.startRef());
            object.put("intervalMs", timing.intervalMs); object.put("breaks", timing.breakEvery > 0); object.put("varied", timing.varied);
            object.put("labMode", lab != null);
            if (lab != null) object.put("labSeed", lab.seed).put("labTypos", lab.typoPercent)
                    .put("labPauseChance", lab.pauseChancePercent).put("labMaxPause", lab.maxPauseSeconds)
                    .put("labLeaveUncorrected", lab.leaveSomeUncorrected);
            JSONArray headings = new JSONArray(); for (String heading : plan.headings()) headings.put(heading);
            object.put("headings", headings);
            JSONArray rows = new JSONArray();
            for (List<EntryPlan.Cell> row : plan.rows()) {
                JSONArray cells = new JSONArray();
                for (EntryPlan.Cell c : row) cells.put(new JSONObject().put("kind", c.kind.name()).put("value", c.value));
                rows.put(cells);
            }
            object.put("rows", rows);
            byte[] data = object.toString().getBytes(StandardCharsets.UTF_8);
            if (data.length > MAX_BYTES) return false;
            output = target.startWrite(); output.write(data); target.finishWrite(output); output = null;
            return context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(KEY).putString(REV, revision).commit();
        } catch (Exception failure) { if (output != null) target.failWrite(output); return false; }
    }
    static boolean isReady(Context context) {
        File base = new File(context.getFilesDir(), FILE);
        return base.isFile() || new File(base.getPath() + ".bak").isFile()
                || context.getSharedPreferences(STORE, Context.MODE_PRIVATE).contains(KEY);
    }
    static synchronized boolean hasRun(Context context) {
        return context.getSharedPreferences(STORE, Context.MODE_PRIVATE).contains(RUN);
    }
    static synchronized String beginRun(Context context, String revision) {
        android.content.SharedPreferences prefs = context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
        if (prefs.contains(RUN) || !prefs.getString(REV, "").equals(revision)) return null;
        String token = java.util.UUID.randomUUID().toString();
        return prefs.edit().putString(RUN, token).commit() ? token : null;
    }
    static synchronized boolean ownsRun(Context context, String token) {
        return token != null && token.equals(context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(RUN, null));
    }
    static synchronized void finishRun(Context context, String token) { if (ownsRun(context, token)) clear(context); }
    static synchronized void clear(Context context) {
        file(context).delete();
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().remove(KEY).remove(REV).remove(RUN).commit();
    }
    private static JSONObject readObject(Context context) throws Exception {
        AtomicFile source = file(context);
        File base = new File(context.getFilesDir(), FILE);
        if (!base.isFile() && !new File(base.getPath() + ".bak").isFile()) {
            String legacy = context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY, null);
            return legacy == null ? null : new JSONObject(legacy);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (FileInputStream input = source.openRead()) {
            byte[] buffer = new byte[8192]; int n;
            while ((n = input.read(buffer)) != -1) {
                if (bytes.size() + n > MAX_BYTES) throw new java.io.IOException("Prepared plan is too large.");
                bytes.write(buffer, 0, n);
            }
        }
        return new JSONObject(bytes.toString("UTF-8"));
    }
    static synchronized Prepared read(Context context) {
        try {
            JSONObject object = readObject(context);
            if (object == null) return null;
            List<String> headings = new ArrayList<>();
            if (object.has("headings")) {
                JSONArray h = object.getJSONArray("headings");
                for (int i = 0; i < h.length(); i++) headings.add(h.getString(i));
            } else headings.add(object.getString("heading"));
            JSONArray input = object.getJSONArray("rows");
            List<List<String>> rows = new ArrayList<>(); List<List<EntryPlan.Kind>> kinds = new ArrayList<>();
            if (headings.size() < 1 || headings.size() > EntryPlan.MAX_COLUMNS || input.length() > EntryPlan.MAX_ROWS
                    || (long)headings.size() * (input.length() + 1) > EntryPlan.MAX_CELLS) return null;
            for (int i = 0; i < input.length(); i++) {
                JSONArray cells = input.optJSONArray(i);
                if (cells == null) cells = new JSONArray().put(input.getJSONObject(i));
                if (cells.length() != headings.size()) return null;
                List<String> values = new ArrayList<>(); List<EntryPlan.Kind> rowKinds = new ArrayList<>();
                for (int j = 0; j < cells.length(); j++) {
                    JSONObject cell = cells.getJSONObject(j); values.add(cell.getString("value"));
                    rowKinds.add(EntryPlan.Kind.valueOf(cell.getString("kind")));
                }
                rows.add(values); kinds.add(rowKinds);
            }
            EntryPlan plan = EntryPlan.build(object.getString("sheet"), object.getString("start"),
                    headings.size() > 1 ? KeyNav.REAL_KEYS : KeyNav.SINGLE_COLUMN, headings, rows, kinds);
            boolean isLab = object.optBoolean("labMode", false);
            LabProfile lab = isLab ? new LabProfile(object.getLong("labSeed"), object.getInt("labTypos"),
                    object.getInt("labPauseChance"), object.getInt("labMaxPause"), object.optBoolean("labLeaveUncorrected", false)) : null;
            TimingProfile timing = object.has("intervalMs")
                    ? TimingProfile.fromStored(plan, object.getInt("intervalMs"), object.optBoolean("breaks", false), object.optBoolean("varied", false))
                    : TimingProfile.forPace(plan, object.optDouble("pace", EntrySession.DEFAULT_CPS), false);
            return new Prepared(plan, timing, lab, object.optString("planRevision", ""));
        } catch (Exception invalid) { return null; }
    }
}
