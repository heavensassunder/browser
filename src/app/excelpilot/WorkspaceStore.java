package app.excelpilot;

import android.content.Context;
import android.util.AtomicFile;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** A separate automatic working copy. Named drafts are never touched here. */
final class WorkspaceStore {
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    private WorkspaceStore() {}
    private static AtomicFile file(Context context) { return new AtomicFile(new File(context.getFilesDir(), "workspace-autosave.json")); }
    static boolean exists(Context context) {
        File base = new File(context.getFilesDir(), "workspace-autosave.json");
        return base.isFile() || new File(base.getPath() + ".bak").isFile();
    }
    static boolean save(Context context, String data) {
        AtomicFile target = file(context); FileOutputStream output = null;
        try {
            byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_BYTES) return false;
            output = target.startWrite(); output.write(bytes); target.finishWrite(output); output = null;
            return true;
        } catch (Exception failure) { if (output != null) target.failWrite(output); return false; }
    }
    static String read(Context context) throws Exception {
        try (FileInputStream in = file(context).openRead()) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n;
            while ((n = in.read(buffer)) != -1) {
                if (bytes.size() + n > MAX_BYTES) throw new java.io.IOException("Saved workspace is too large.");
                bytes.write(buffer, 0, n);
            }
            return bytes.toString("UTF-8");
        }
    }
}
