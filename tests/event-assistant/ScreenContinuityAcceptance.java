package os.aios.core.automation;

import android.content.Context;
import org.json.*;
import java.util.UUID;

/** Isolated SQLite state-machine cases; no real displays or user rules are touched. */
final class ScreenContinuityAcceptance {
    int count;AssistantScheduler scheduler;AutomationStore store;
    void check(boolean ok,String label){if(!ok)throw new AssertionError(label);count++;}
    interface Action{void run()throws Exception;}
    void rejects(Action a,String label)throws Exception{try{a.run();}catch(Exception expected){count++;return;}throw new AssertionError(label);}
    JSONObject definition(String id,String policy)throws Exception{return new JSONObject().put("id",id).put("title",id).put("instruction","Observe and verify the original page.")
        .put("trigger",new JSONObject().put("type","time").put("schedule",new JSONObject().put("kind","once").put("at",System.currentTimeMillis()+3600000)))
        .put("capabilities",new JSONArray().put("ui.action")).put("resource_mode","screen").put("max_screens",2).put("screen_policy",policy);}
    JSONObject run(JSONObject rule,String event,String thread,String state)throws Exception{
        scheduler.accept(rule,new JSONObject().put("id",event).put("type","automation.time").put("time_ms",System.currentTimeMillis()).put("data",new JSONObject()));
        JSONArray rows=scheduler.rows("assistant_executions","WHERE rule_id=? ORDER BY rowid DESC",rule.getString("id"));JSONObject e=rows.getJSONObject(0);
        e.put("thread_id",thread).put("state",state).put("generation",1).put("native_stopped",false);scheduler.save(e);return e;
    }
    JSONObject screen(String id,String thread)throws Exception{return new JSONObject().put("session_id",id).put("thread_id",thread).put("mode","background").put("state","active").put("display_id",41).put("live_screen",true);}
    void allocate(String owner,String sid){store.database().execSQL("UPDATE assistant_slots SET owner=?,session_id=?,phase='allocated' WHERE id=1",new Object[]{owner,sid});}
    JSONObject finish(JSONObject e)throws Exception{return scheduler.internal("checkpoint",new JSONObject().put("id",e.getString("id")).put("generation",1).put("state","succeeded").put("native_stopped",true).put("park_screens",true));}
    static int run(Context context)throws Exception{return new ScreenContinuityAcceptance().execute(context);}
    int execute(Context context)throws Exception{
        String db="screen-continuity-"+UUID.randomUUID()+".db";
        try{
            store=new AutomationStore(context,db);scheduler=new AssistantScheduler(store,context,null);
            JSONObject legacy=definition("legacy","recreate");legacy.remove("screen_policy");
            check(scheduler.validate(legacy).getString("screen_policy").equals("recreate"),"legacy defaults recreate");
            check(scheduler.validate(definition("retain","retain")).getString("context_mode").equals("rule"),"retain binds rule context");
            rejects(()->scheduler.validate(definition("invalid","other")),"invalid policy");
            rejects(()->scheduler.validate(definition("headless","retain").put("resource_mode","headless").put("max_screens",0)),"headless cannot retain");
            rejects(()->scheduler.validate(definition("no-ui","retain").put("capabilities",new JSONArray().put("battery.read"))),"retention needs UI grant");
            JSONObject rule=scheduler.call("rule.create",definition("retained","retain"));
            JSONObject first=run(rule,"first","schedule-thread","running");allocate(first.getString("id"),"screen-one");
            scheduler.screens.sync(new JSONArray().put(screen("screen-one","schedule-thread")));
            check(scheduler.screens.lifecycle("screen-one").optBoolean("busy"),"active execution protects screen");
            first.put("state","waiting_user");scheduler.save(first);
            check(scheduler.screens.lifecycle("screen-one").optBoolean("busy"),"waiting user protects screen");
            first.put("state","running");scheduler.save(first);first=finish(first);
            check(first.getString("state").equals("succeeded")&&first.optBoolean("screens_retained"),"finish parks retained screen");
            check(scheduler.screens.lifecycle("screen-one").optBoolean("retain"),"retained screen has no idle expiry");
            check(scheduler.slots(first.getString("id")).length()==1,"retention counts against real quota");
            scheduler.screens.reclaimIdle();
            check(scheduler.slots(first.getString("id")).getJSONObject(0).getString("phase").equals("retained"),"resource pressure cannot reclaim retained slot");
            JSONObject second=run(scheduler.rule("retained"),"second","","queued");
            check(scheduler.screens.prepare(second,scheduler.rule("retained")),"next occurrence inherits");
            check(second.getString("thread_id").equals("schedule-thread"),"same scheduled thread");
            check(scheduler.slots(first.getString("id")).length()==0&&scheduler.slots(second.getString("id")).getJSONObject(0).getString("session_id").equals("screen-one"),"atomic slot transfer");
            second.put("state","running");scheduler.save(second);
            check(scheduler.screens.access(new JSONObject().put("session_id","screen-one").put("thread_id","schedule-thread").put("operation","tree")).optBoolean("allowed"),"owner can observe inherited page");
            check(!scheduler.screens.access(new JSONObject().put("session_id","screen-one").put("thread_id","other").put("operation","launch")).optBoolean("allowed"),"other conversation cannot replace page");
            scheduler.screens.sync(new JSONArray().put(screen("screen-one","schedule-thread").put("live_screen",false).put("display_id",-1)));
            check(scheduler.screens.context(scheduler.rule("retained")).getString("state").equals("lost"),"restart cannot pretend page survived");
            check(scheduler.execution(second.getString("id")).getString("state").equals("pausing"),"lost screen stops active execution");
            scheduler.internal("screen.release",new JSONObject().put("session_id","screen-one"));
            second=scheduler.execution(second.getString("id"));second.put("native_stopped",true).put("state","paused");scheduler.save(second);
            check(!scheduler.screens.prepare(second,scheduler.rule("retained")),"resume cannot bypass lost context");
            JSONObject reset=scheduler.call("rule.reset_screen",new JSONObject().put("id","retained").put("expected_revision",scheduler.rule("retained").getLong("revision")));
            check(!reset.has("screen_context"),"explicit reset clears already released loss");
            check(scheduler.screens.prepare(second,scheduler.rule("retained"))&&!second.has("screen_handoff"),"reset discards stale handoff IDs");
            // Seed a future task from an interactive page without granting access to another thread.
            JSONObject seed=scheduler.call("rule.create",definition("seed","retain"));allocate("user:interactive","seed-screen");
            scheduler.screens.sync(new JSONArray().put(screen("seed-screen","interactive")));
            rejects(()->scheduler.call("rule.bind_screen",new JSONObject().put("id","seed").put("expected_revision",1).put("_caller_thread","other").put("session_ids",new JSONArray().put("seed-screen"))),"seed owner required");
            seed=scheduler.call("rule.bind_screen",new JSONObject().put("id","seed").put("expected_revision",1).put("_caller_thread","interactive").put("session_ids",new JSONArray().put("seed-screen")));
            check(seed.getLong("revision")==2&&scheduler.screens.lifecycle("seed-screen").optBoolean("retain"),"seed binding durable");
            check(!scheduler.screens.access(new JSONObject().put("session_id","seed-screen").put("thread_id","interactive").put("operation","tap")).optBoolean("allowed"),"source conversation cannot mutate reserved page");
            rejects(()->scheduler.call("rule.reset_screen",new JSONObject().put("id","seed").put("expected_revision",1)),"stale reset rejected");
            scheduler.call("rule.pause",new JSONObject().put("id","seed").put("expected_revision",2));
            check(scheduler.screens.lifecycle("seed-screen").optBoolean("release"),"rule pause releases seed");
            scheduler.internal("screen.release",new JSONObject().put("session_id","seed-screen"));
            check(scheduler.screens.context(scheduler.rule("seed")).optString("state").equals("lost"),"pause release records lost context rather than promising restoration");
            JSONObject independent=scheduler.call("rule.create",definition("independent","recreate")),free=run(independent,"one","fresh-thread","running");
            allocate(free.getString("id"),"idle-screen");scheduler.screens.sync(new JSONArray().put(screen("idle-screen","fresh-thread")));free=finish(free);
            check(scheduler.screens.lifecycle("idle-screen").optBoolean("idle"),"independent completion starts idle lifecycle");
            check(!scheduler.screens.lifecycle("idle-screen").optBoolean("retain"),"independent completion does not retain");
            scheduler.screens.reclaimIdle();check(scheduler.screens.lifecycle("idle-screen").optBoolean("release"),"idle slot can be reclaimed under pressure");
            scheduler.internal("screen.release",new JSONObject().put("session_id","idle-screen"));
            JSONObject end=scheduler.call("rule.create",definition("release","retain")),last=run(end,"last","end-thread","running");allocate(last.getString("id"),"end-screen");
            scheduler.screens.sync(new JSONArray().put(screen("end-screen","end-thread")));
            scheduler.screens.releaseRetention(new JSONObject().put("thread_id","end-thread").put("retention","idle"));
            scheduler.internal("screen.release",new JSONObject().put("session_id","end-screen"));
            check(!scheduler.rule("release").has("screen_context"),"intentional completion is not context loss");
            return count;
        }finally{if(store!=null)store.close();context.deleteDatabase(db);}
    }
}
