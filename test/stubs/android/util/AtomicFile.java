package android.util;
import java.io.*;
/** Small test double, not Android's implementation. */
public class AtomicFile {
    private final File base, backup;
    public AtomicFile(File base) { this.base=base; this.backup=new File(base.getPath()+".bak"); }
    public FileOutputStream startWrite() throws IOException {
        if (base.exists() && !base.renameTo(backup)) throw new IOException("backup");
        return new FileOutputStream(base);
    }
    public void finishWrite(FileOutputStream stream) throws IOException { stream.close(); backup.delete(); }
    public void failWrite(FileOutputStream stream) { try {stream.close();} catch (IOException ignored) {} base.delete(); backup.renameTo(base); }
    public FileInputStream openRead() throws IOException { if(backup.exists()){base.delete();backup.renameTo(base);} return new FileInputStream(base); }
    public void delete() { base.delete(); backup.delete(); }
}
