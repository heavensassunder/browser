package app.excelpilot;

import android.content.Context;
import android.content.SharedPreferences;
import java.text.DateFormat;
import java.util.Date;

/** Local, deletable metadata only; never records sheet names, cell refs or values. */
final class SessionLog {
    private static final String STORE = "excelpilot.log";
    private static final String KEY = "history";
    private SessionLog() {}
    static void record(Context context, EntrySession.Progress progress) {
        SharedPreferences prefs = context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
        String previous = prefs.getString(KEY, "");
        String line = DateFormat.getDateTimeInstance().format(new Date()) + " — " + progress.phase.name()
                + ": " + progress.charactersSent + "/" + progress.charactersTotal + " characters accepted by Android.\n";
        String history = line + previous;
        if (history.length() > 8000) history = history.substring(0, 8000);
        prefs.edit().putString(KEY, history).apply();
    }
    static String read(Context context) {
        return context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getString(KEY, "");
    }
    static void clear(Context context) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().clear().apply();
    }
}
