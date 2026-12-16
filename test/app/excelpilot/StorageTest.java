package app.excelpilot;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.nio.file.Files;
import java.util.*;

/** Storage and run-marker tests with simple Android API doubles, not instrumentation. */
public class StorageTest {
    static class Prefs implements SharedPreferences {
        final Map<String,String> values = new HashMap<>();
        public boolean contains(String k) { return values.containsKey(k); }
        public String getString(String k,String d) { return values.containsKey(k)?values.get(k):d; }
        public Editor edit() { return new Editor() {
            final Map<String,String> writes=new HashMap<>(); final List<String> removals=new ArrayList<>();
            public Editor putString(String k,String v){writes.put(k,v); return this;}
            public Editor remove(String k){removals.add(k); return this;}
            public boolean commit(){ for(String k:removals)values.remove(k);values.putAll(writes);return true; }
            public void apply(){commit();}
        }; }
    }
    static class Ctx extends Context {
        final File dir; final Map<String,Prefs> prefs=new HashMap<>();
        Ctx(File dir){this.dir=dir;}
        public File getFilesDir(){return dir;}
        public SharedPreferences getSharedPreferences(String n,int m){return prefs.computeIfAbsent(n,k->new Prefs());}
    }
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args) throws Exception {
        Ctx ctx=new Ctx(Files.createTempDirectory("excelpilot-storage-").toFile());
        ctx.getSharedPreferences("excelpilot.drafts",0).edit().putString("named draft","untouched").commit();
        check(!WorkspaceStore.exists(ctx),"no initial working copy");
        check(WorkspaceStore.save(ctx,"{\"working\":1}"),"save working copy");
        check(WorkspaceStore.exists(ctx) && WorkspaceStore.read(ctx).equals("{\"working\":1}"),"restore working copy");
        File base = new File(ctx.dir, "workspace-autosave.json"), backup = new File(ctx.dir, "workspace-autosave.json.bak");
        check(base.renameTo(backup), "simulate interrupted atomic write");
        Files.write(base.toPath(), "partial".getBytes("UTF-8"));
        check(WorkspaceStore.exists(ctx) && WorkspaceStore.read(ctx).equals("{\"working\":1}"), "previous working copy survives interrupted write");
        check(ctx.getSharedPreferences("excelpilot.drafts",0).contains("named draft"),"named draft is separate");
        EntryPlan plan=EntryPlan.build("S","A1",KeyNav.SINGLE_COLUMN,Arrays.asList("Heading"),Arrays.asList(Arrays.asList("value")),Arrays.asList(Arrays.asList(EntryPlan.Kind.TEXT)));
        TimingProfile timing=TimingProfile.forPace(plan,2,false);
        check(PendingSpec.save(ctx,plan,timing,null),"prepare plan");
        PendingSpec.Prepared prepared=PendingSpec.read(ctx);
        check(prepared!=null,"read prepared plan");
        check(PendingSpec.beginRun(ctx,"old-revision")==null,"stale plan cannot start");
        String token=PendingSpec.beginRun(ctx,prepared.revision);
        check(token!=null && PendingSpec.hasRun(ctx) && PendingSpec.ownsRun(ctx,token),"run marker is persisted");
        check(!PendingSpec.save(ctx,plan,timing,null),"cannot replace running plan");
        check(PendingSpec.beginRun(ctx,prepared.revision)==null,"cannot start twice");
        PendingSpec.finishRun(ctx,"wrong-token");
        check(PendingSpec.isReady(ctx) && PendingSpec.hasRun(ctx),"other session cannot clear plan");
        PendingSpec.clear(ctx); // explicit discard
        check(!PendingSpec.ownsRun(ctx,token) && !PendingSpec.isReady(ctx),"discard invalidates old session");
        check(PendingSpec.save(ctx,plan,timing,null),"prepare after discard");
        PendingSpec.finishRun(ctx,token);
        check(PendingSpec.isReady(ctx),"old session cannot delete new plan");
        check(ctx.getSharedPreferences("excelpilot.drafts",0).contains("named draft"),"run cleanup does not delete drafts");
        System.out.println("Passed: working-copy storage and interrupted-run ownership");
    }
}
