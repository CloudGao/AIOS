package os.aios.core.automation;

import android.content.Context;
import org.json.*;
import java.util.*;

/** Prepared only: production policy + isolated SQLite. No account, model or user tasks. */
final class ProactiveFollowupAcceptance {
    int count;AssistantScheduler s;AutomationStore store;
    interface Op{void run()throws Exception;}
    void check(boolean ok,String name){if(!ok)throw new AssertionError(name);count++;}
    void rejects(Op op,String name)throws Exception{try{op.run();}catch(Exception expected){count++;return;}throw new AssertionError(name);}
    JSONObject definition(String id)throws Exception{return new JSONObject().put("id",id).put("title",id).put("goal","Read the requested result").put("completion","Verify saved evidence")
        .put("source_quote","Continue after the operation finishes").put("authorization_scope","Read only").put("next_step","Read the result")
        .put("_caller_thread","source-thread").put("_caller_turn","source-turn").put("allow_night",true).put("next_check_at",System.currentTimeMillis()-1).put("capabilities",new JSONArray().put("battery.read"));}
    JSONObject create(String id)throws Exception{return s.call("followup.create",definition(id));}
    JSONObject get(String id)throws Exception{return s.rule(id);}
    JSONObject f(String id)throws Exception{return get(id).getJSONObject("followup");}
    JSONObject run(String id)throws Exception{s.followups.reconcile(get(id));JSONArray all=s.rows("assistant_executions","WHERE rule_id=? ORDER BY rowid DESC",id);JSONObject e=all.getJSONObject(0);e.put("state","running").put("generation",1).put("thread_id","run-"+id).put("turn_id","turn-"+id).put("submitted",true);s.save(e);return e;}
    JSONObject report(String id,String state)throws Exception{return s.call("followup.report",new JSONObject().put("_caller_thread","run-"+id).put("state",state).put("summary","Verified summary").put("evidence","Readback receipt").put("next_step","Read again").put("question","Choose the next date"));}
    JSONObject finish(JSONObject e,String state)throws Exception{return s.internal("checkpoint",new JSONObject().put("id",e.getString("id")).put("generation",e.getInt("generation")).put("state",state).put("native_stopped",true).put("pending_result",true));}
    JSONObject control(String id,String action)throws Exception{return s.call("followup."+action,new JSONObject().put("id",id).put("expected_revision",get(id).getLong("revision")));}
    static int run(Context context)throws Exception{return new ProactiveFollowupAcceptance().execute(context);}
    int execute(Context context)throws Exception{
        String database="followup-acceptance-"+UUID.randomUUID()+".db";
        try{
            store=new AutomationStore(context,database);s=new AssistantScheduler(store,context,null);
            check(s.followups.config().getInt("interval_minutes")==30,"default half hour");check(s.followups.config().getInt("daily_runs")==12,"separate daily execution budget");
            JSONObject first=create("complete");check(create("complete").getLong("revision")==first.getLong("revision"),"idempotent create");
            rejects(()->s.call("followup.create",definition("no-source").put("_caller_turn","")),"real source turn required");
            rejects(()->s.call("followup.create",definition("grant").put("capabilities",new JSONArray().put("automation.rule.create"))),"cannot grant rule mutation");
            JSONObject e=run("complete");s.followups.reconcile(get("complete"));check(s.rows("assistant_executions","WHERE rule_id=?","complete").length()==1,"duplicate wake cannot create another execution");
            check(s.followups.config().getInt("used_runs")==1,"reserve exactly one execution");
            rejects(()->s.call("followup.report",new JSONObject().put("_caller_thread","other").put("state","completed")),"receipt requires real owning thread");
            report("complete","completed");check(f("complete").getString("state").equals("waiting"),"report staged until native success");
            rejects(()->s.internal("guard",new JSONObject().put("thread_id","run-complete").put("capability","battery.read")),"no tools after final report");
            JSONObject done=finish(e,"succeeded");check(f("complete").getString("state").equals("completed"),"native success commits verified receipt");check(done.optBoolean("pending_result"),"completion outbox");
            s.followups.reconcile(get("complete"));check(s.rows("assistant_executions","WHERE rule_id=?","complete").length()==1,"completed work never repeats");
            rejects(()->control("complete","resume"),"cannot resume completed work");
            create("wait");JSONObject waiting=run("wait");report("wait","waiting");check(!finish(waiting,"succeeded").optBoolean("pending_result"),"unchanged wait is silent");check(f("wait").getLong("next_check_at")>System.currentTimeMillis(),"waiting schedules future check");
            s.followups.reconcile(get("wait"));check(s.rows("assistant_executions","WHERE rule_id=?","wait").length()==1,"no model occurrence before due");
            create("question");JSONObject question=run("question");report("question","needs_user");finish(question,"succeeded");check(f("question").getString("state").equals("needs_user"),"question persists");
            rejects(()->control("question","check"),"check cannot bypass question");
            s.call("followup.answer",new JSONObject().put("id","question").put("expected_revision",get("question").getLong("revision")).put("answer","Tomorrow"));check(f("question").getString("answer").equals("Tomorrow"),"answer persists and becomes eligible");
            create("missing");finish(run("missing"),"succeeded");check(f("missing").getString("state").equals("attention"),"missing structured receipt is not completion");
            control("missing","pause");control("missing","resume");check(f("missing").getString("state").equals("attention"),"pause resume cannot bypass inspection");
            create("unknown");JSONObject unknown=run("unknown");unknown.put("unknown_write",true);s.save(unknown);finish(unknown,"outcome_unknown");s.followups.reconcile(get("unknown"));check(f("unknown").getString("state").equals("outcome_unknown"),"uncertain effects never replay");
            create("cancel");JSONObject cancel=run("cancel");control("cancel","cancel");finish(s.execution(cancel.getString("id")),"cancelled");check(f("cancel").getString("state").equals("cancelled"),"cancel wins late completion");
            create("paused");JSONObject paused=run("paused");control("paused","pause");s.internal("checkpoint",new JSONObject().put("id",paused.getString("id")).put("generation",1).put("state","paused").put("native_stopped",true).put("submitted",false).put("turn_id",""));control("paused","resume");check(s.execution(paused.getString("id")).getString("state").equals("queued"),"explicit resume continues old execution");
            create("preempt");JSONObject preempt=run("preempt");s.stop(preempt,"preempted");s.internal("checkpoint",new JSONObject().put("id",preempt.getString("id")).put("generation",1).put("state","paused").put("native_stopped",true).put("submitted",false));check(!s.execution(preempt.getString("id")).optBoolean("followup_committed"),"preemption not committed as final result");
            create("dependency");JSONObject dependency=get("dependency");dependency.getJSONObject("followup").put("condition",new JSONObject().put("kind","assistant_execution").put("id",paused.getString("id")));s.saveRule(dependency);s.followups.reconcile(get("dependency"));check(s.rows("assistant_executions","WHERE rule_id=?","dependency").length()==0,"unfinished dependency uses no model");
            JSONObject blocked=get("dependency");blocked.getJSONObject("followup").put("condition",new JSONObject().put("kind","assistant_execution").put("id",done.getString("id")));s.saveRule(blocked);s.followups.reconcile(get("dependency"));check(s.rows("assistant_executions","WHERE rule_id=?","dependency").length()==1,"terminal dependency wakes early");
            JSONObject config=s.followups.config();config.put("used_runs",config.getInt("daily_runs"));s.followups.saveConfig(config);create("budget");s.followups.reconcile(get("budget"));check(s.rows("assistant_executions","WHERE rule_id=?","budget").length()==0&&f("budget").optString("reason").equals("budget"),"budget stops admission");
            config=s.followups.config();config.put("day","2999-01-01");s.followups.saveConfig(config);check(s.followups.dayConfig().getInt("used_runs")==config.getInt("used_runs"),"clock rollback does not refund");
            rejects(()->s.call("followup.configure",new JSONObject().put("expected_revision",1).put("interval_minutes",15)),"unsupported interval rejected");
            s.call("followup.configure",new JSONObject().put("expected_revision",1).put("interval_minutes",60));check(s.followups.interval()==3600000,"hourly option");
            rejects(()->s.call("followup.configure",new JSONObject().put("expected_revision",1).put("enabled",false)),"configuration revision conflict");
            store.close();store=new AutomationStore(context,database);s=new AssistantScheduler(store,context,null);check(f("complete").optString("state").equals("completed")&&s.followups.config().getInt("interval_minutes")==60,"restart retains tasks and policy");
            return count;
        }finally{if(store!=null)store.close();context.deleteDatabase(database);}
    }
}
