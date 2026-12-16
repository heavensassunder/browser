package app.excelpilot;

/** Only Android's explicit same-editor restart may continue without a focus-loss pause. */
final class FocusTransition {
    private FocusTransition() {}
    static boolean isSameEditorRestart(boolean restarting, boolean viewActive,
                                       String oldPackage, int oldField, boolean hadConnection,
                                       String newPackage, int newField, boolean hasConnection) {
        return restarting && viewActive && hadConnection && hasConnection
                && oldPackage != null && !oldPackage.isEmpty()
                && oldPackage.equals(newPackage) && oldField == newField;
    }
}
