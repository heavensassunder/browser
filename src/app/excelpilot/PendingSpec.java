package app.excelpilot;

import android.content.Context;

/**
 * The reviewed plan handed from the activity to the keyboard panel.
 *
 * Deliberately a tiny, explicit store: the IME can only run a plan that the user
 * already reviewed and confirmed in the activity. It never invents one.
 */
final class PendingSpec {

    private static final String STORE = "excelpilot";
    private static final String KEY_READY = "planReady";
    private static final String KEY_PACE = "pace";

    private PendingSpec() {}

    /** True once the user has reviewed and confirmed a plan. */
    static boolean isReady(Context context) {
        return context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getBoolean(KEY_READY, false);
    }

    static void markReady(Context context, int pace) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_READY, true).putInt(KEY_PACE, pace).apply();
    }

    /** Remove the prepared plan; call this after a run ends or is cancelled. */
    static void clear(Context context) {
        context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit()
                .remove(KEY_READY).remove(KEY_PACE).apply();
    }

    static int pace(Context context) {
        return context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getInt(KEY_PACE, EntrySession.DEFAULT_CPS);
    }

    /**
     * Loads the prepared plan.
     *
     * LOAD-POINT: the reviewed plan currently lives only in memory during the
     * activity session. Persisting the confirmed spec here (as plain, validated
     * JSON) is the next step; returning null is the honest answer until then.
     */
    static EntryPlan load(Context context) {
        return null;
    }
}
