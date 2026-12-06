package os.aios.core.automation;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.*;
import org.json.*;
import java.time.*;
import java.util.*;

/** A task-scoped scheduling policy over the existing assistant execution ledger.
 * All entry points run under AutomationService's monitor and SQLite transaction. */
final class ProactiveFollowups {
    final AssistantScheduler s;
    ProactiveFollowups(AssistantScheduler scheduler){s=scheduler;}
    static void schema(SQLiteDatabase db){db.execSQL("CREATE TABLE IF NOT EXISTS followup_settings(id INTEGER PRIMARY KEY,doc TEXT NOT NULL)");}
    static boolean is(JSONObject r){return r.optJSONObject("followup")!=null;}
    String message(int id){return s.context.getString(id);}
    IllegalArgumentException invalid(){return new IllegalArgumentException(message(os.aios.core.R.string.followup_invalid));}
    IllegalStateException conflict(){return new IllegalStateException(message(os.aios.core.R.string.followup_conflict));}
    String text(JSONObject p,String key,int max)throws Exception{String v=p.optString(key);if(v.isBlank()||v.length()>max)throw invalid();return v;}
    JSONObject config()throws Exception{
        try(Cursor c=s.db().rawQuery("SELECT doc FROM followup_settings WHERE id=1",null)){
            if(c.moveToFirst())return new JSONObject(c.getString(0));
        }
        return new JSONObject().put("enabled",true).put("interval_minutes",30).put("daily_runs",12).put("used_runs",0).put("revision",1).put("day",LocalDate.now().toString());
    }
    void saveConfig(JSONObject c){s.db().execSQL("INSERT OR REPLACE INTO followup_settings VALUES(1,?)",new Object[]{c.toString()});}
    JSONObject dayConfig()throws Exception{
        JSONObject c=config();String today=LocalDate.now().toString();
        // Clock rollback never refunds today's reservations.
        if(today.compareTo(c.optString("day"))>0){c.put("day",today).put("used_runs",0);saveConfig(c);}return c;
    }
    long interval()throws Exception{return config().getLong("interval_minutes")*60000;}
    JSONObject require(String id)throws Exception{JSONObject r=s.rule(id);if(!is(r))throw invalid();return r;}
    JSONObject condition(JSONObject p)throws Exception{
        String kind=p.optString("kind","time");if(!Set.of("time","network","assistant_execution","program_run").contains(kind))throw invalid();
        JSONObject out=new JSONObject().put("kind",kind);
        if(kind.equals("assistant_execution")){String id=text(p,"id",200);s.execution(id);out.put("id",id);}
        if(kind.equals("program_run")){String id=text(p,"id",300);if(s.store.run(id)==null)throw invalid();out.put("id",id);}
        return out;
    }
    JSONObject call(String action,JSONObject p)throws Exception{
        if(action.equals("status"))return dayConfig().put("timing","not_exact").put("budget_unit","assistant_executions").put("max_run_ms",600000);
        if(action.equals("list")){JSONArray out=new JSONArray(),all=s.rows("assistant_rules","ORDER BY rowid DESC");for(int i=0;i<all.length();i++)if(is(all.getJSONObject(i)))out.put(view(all.getJSONObject(i)));return new JSONObject().put("items",out);}
        if(action.equals("configure")){
            JSONObject c=config();if(p.getLong("expected_revision")!=c.getLong("revision"))throw conflict();
            int minutes=p.optInt("interval_minutes",c.getInt("interval_minutes")),runs=p.optInt("daily_runs",c.getInt("daily_runs"));
            if((minutes!=30&&minutes!=60)||runs<1||runs>48)throw invalid();
            c.put("enabled",p.optBoolean("enabled",c.getBoolean("enabled"))).put("interval_minutes",minutes).put("daily_runs",runs).put("revision",c.getLong("revision")+1);saveConfig(c);
            if(c.getBoolean("enabled"))resumeStopped(null,"followup_disabled");
            if(!c.getBoolean("enabled")){JSONArray all=s.rows("assistant_executions","WHERE state NOT IN ('succeeded','failed','cancelled','expired')");for(int i=0;i<all.length();i++){JSONObject e=all.getJSONObject(i);if(is(e.getJSONObject("rule")))s.stop(e,"followup_disabled");}}
            s.wake();return c;
        }
        if(action.equals("create")){
            String scopedProject=projectDefaults(p);
            String id=text(p,"id",100);if(!id.matches("[A-Za-z0-9_.:-]+"))throw invalid();
            JSONArray prior=s.rows("assistant_rules","WHERE id=?",id);if(prior.length()>0){JSONObject old=prior.getJSONObject(0);if(!is(old)||!old.getJSONObject("followup").optString("workspace_task_id").equals(p.optString("workspace_task_id")))throw conflict();return old;}
            JSONObject f=new JSONObject().put("goal",text(p,"goal",4000)).put("completion",text(p,"completion",2000))
                .put("source_quote",text(p,"source_quote",4000)).put("authorization_scope",text(p,"authorization_scope",2000))
                .put("source_thread",text(p,"_caller_thread",200)).put("source_turn",text(p,"_caller_turn",200)).put("next_step",text(p,"next_step",2000))
                .put("condition",condition(p.optJSONObject("condition")==null?new JSONObject():p.getJSONObject("condition")))
                .put("state","waiting").put("allow_night",p.optBoolean("allow_night",false)).put("failures",0);
            long next=p.optLong("next_check_at",AssistantScheduler.now()+interval());if(next<0)throw invalid();f.put("next_check_at",Math.max(AssistantScheduler.now(),next));
            JSONObject def=new JSONObject().put("id",id).put("title",text(p,"title",300)).put("instruction",f.getString("goal"))
                .put("trigger",new JSONObject().put("type","time").put("schedule",new JSONObject().put("kind","interval").put("minutes",30)))
                .put("capabilities",followupCapabilities(p.getJSONArray("capabilities"))).put("context_mode","rule").put("resource_mode",p.optString("resource_mode","headless"))
                .put("max_screens",p.optInt("max_screens",p.optString("resource_mode").equals("screen")?1:0)).put("screen_policy",p.optString("screen_policy","recreate"))
                .put("repeat_policy","coalesce").put("queue_limit",1).put("priority",0);
            if(!scopedProject.isEmpty())f.put("scoped_project",scopedProject);
            s.validate(def);
            if(p.has("workspace_task_id")){String task=text(p,"workspace_task_id",100);try(os.aios.core.workspace.WorkspaceStore workspace=new os.aios.core.workspace.WorkspaceStore(s.context)){workspace.plannerBind(task,id,f);}f.put("workspace_task_id",task);}
            JSONObject r=s.call("rule.create",def);r.put("followup",f).put("next_at",f.getLong("next_check_at"));s.saveRule(r);return r;
        }
        if(action.equals("report"))return report(p);
        JSONObject r=require(p.getString("id")),f=r.getJSONObject("followup");if(action.equals("get"))return view(r);
        if(r.getLong("revision")!=p.getLong("expected_revision")||r.optBoolean("deleted"))throw conflict();
        if(action.equals("resolve")){
            if(!f.optString("state").equals("attention"))throw conflict();String evidence=text(p,"evidence",4000);String outcome=p.optString("outcome");if(!Set.of("completed","cancelled").contains(outcome))throw invalid();
            JSONArray runs=active(r);for(int i=0;i<runs.length();i++){JSONObject e=runs.getJSONObject(i);if(e.optBoolean("unknown_write")||!e.optString("tool_inflight").isEmpty()||(!e.optBoolean("native_stopped")&&e.optBoolean("submitted"))||s.slots(e.getString("id")).length()>0)throw conflict();}
            for(int i=0;i<runs.length();i++){JSONObject e=runs.getJSONObject(i);e.put("state",outcome.equals("completed")?"succeeded":"cancelled").put("resolution_evidence",evidence).put("resolved_at",AssistantScheduler.now()).put("pending_result",false);s.save(e);}
            f.put("state",outcome).put("evidence",evidence).put("reason","");r.put("next_at",0).put("revision",r.getLong("revision")+1);releaseCompleted(r);s.saveRule(r);return r;
        }
        if(Set.of("pause","resume","cancel").contains(action)){
            if(action.equals("resume")&&!f.optString("state").equals("paused"))throw conflict();
            JSONObject result=s.call("rule."+(action.equals("cancel")?"delete":action),p);return result;
        }
        if(!r.optBoolean("enabled")||!config().getBoolean("enabled")||Set.of("completed","cancelled","outcome_unknown","attention").contains(f.optString("state")))throw conflict();
        if(action.equals("answer")){
            if(!f.optString("state").equals("needs_user"))throw conflict();f.put("answer",text(p,"answer",4000)).put("condition",new JSONObject().put("kind","time"));
        }else if(!action.equals("check")||f.optString("state").equals("needs_user"))throw invalid();
        if(active(r).length()>0)throw conflict();
        f.put("state","waiting").put("next_check_at",AssistantScheduler.now()).put("reason","");r.put("next_at",AssistantScheduler.now()).put("revision",r.getLong("revision")+1);s.saveRule(r);s.wake();return r;
    }
    JSONObject view(JSONObject r)throws Exception{r.put("projection_at",AssistantScheduler.now());JSONArray a=active(r);if(a.length()>0)r.put("active_execution",a.getJSONObject(0).optString("state"));return r;}
    JSONObject dependency(JSONObject f)throws Exception{
        JSONObject c=f.getJSONObject("condition"),out=new JSONObject();String kind=c.getString("kind");JSONObject receipt=null;
        if(kind.equals("assistant_execution"))receipt=s.execution(c.getString("id"));else if(kind.equals("program_run"))receipt=s.store.run(c.getString("id"));
        if(receipt!=null)for(String key:new String[]{"id","state","status","updated_at","finished_at","reply","error","result","unknown_write","resolution_evidence"})if(receipt.has(key)){Object value=receipt.get(key);if(value.toString().length()<=8000)out.put(key,value);else out.put(key+"_omitted",true);}
        return out;
    }
    JSONArray active(JSONObject r)throws Exception{return s.rows("assistant_executions","WHERE rule_id=? AND state NOT IN ('succeeded','failed','cancelled','expired')",r.getString("id"));}
    private String projectDefaults(JSONObject p)throws Exception{
        if(!p.has("workspace_task_id")||(!p.optBoolean("project_deliverable")&&p.has("goal")&&p.has("completion")&&p.has("source_quote")&&p.has("authorization_scope")&&p.has("next_step")&&p.has("id")&&p.has("capabilities")&&p.has("title")))return "";
        String request=text(p,"_user_request",12000);
        String taskId=text(p,"workspace_task_id",100);
        JSONObject task;
        try(os.aios.core.workspace.WorkspaceStore store=new os.aios.core.workspace.WorkspaceStore(s.context)){
            task=store.call("task.get",new JSONObject().put("id",taskId)).getJSONObject("data");
        }
        String project=text(task,"project_id",100),title=text(task,"title",300);
        String quote=request.substring(0,Math.min(1800,request.length()));
        String goal=task.optString("goal");if(goal.isBlank())goal=title;
        p.put("id","project-"+java.util.UUID.nameUUIDFromBytes(taskId.getBytes(java.nio.charset.StandardCharsets.UTF_8))).put("title",title);
        p.put("source_quote",quote).put("authorization_scope",quote);
        String instruction="Complete the delegated local deliverable for project "+project+". User request: "+quote+" Task: "+goal.substring(0,Math.min(goal.length(),700))+
            ". Save the actual deliverable via workspace action project.records.save with project_id="+project+", record_key=deliverable-"+taskId+", expected_revision=0 for first save, record={type,title,content,task_id:"+taskId+"}. Read it back using project.records.get. Finish with automation followup.report arguments state=completed, summary and evidence.";
        p.put("goal",instruction).put("next_step",goal.substring(0,Math.min(goal.length(),1500))).put("completion","Read back the project deliverable and submit its evidence.");
        p.put("capabilities",new JSONArray().put("workspace.project.records.get").put("workspace.project.records.list").put("workspace.project.records.save"));
        if(!p.has("next_check_at"))p.put("next_check_at",AssistantScheduler.now()+60000);
        return project;
    }
    private JSONArray followupCapabilities(JSONArray requested) throws Exception {
        JSONArray result=new JSONArray();
        for(int i=0;i<requested.length();i++){
            String capability=requested.getString(i);
            // The currently running followup already has its own receipt channel.
            if(capability.equals("followup.report")||capability.equals("automation.followup.report"))continue;
            if(Set.of("project.records.list","project.records.get","project.records.save").contains(capability))
                capability="workspace."+capability;
            result.put(capability);
        }
        return result;
    }
    JSONObject report(JSONObject p)throws Exception{
        JSONObject e=s.internal("thread",new JSONObject().put("thread_id",p.optString("_caller_thread")));
        if(e.length()==0||!e.optString("state").equals("running")||!is(e.getJSONObject("rule"))||e.has("followup_report"))throw conflict();
        JSONObject r=require(e.getString("rule_id"));if(!r.optBoolean("enabled")||!config().getBoolean("enabled"))throw conflict();new PolicyLedger(s.store).require(r.getString("authorization_id"),"scheduler.execute","",1);
        String state=p.optString("state");if(!Set.of("completed","waiting","progress","needs_user").contains(state))throw invalid();
        JSONObject report=new JSONObject().put("state",state).put("summary",text(p,"summary",4000)).put("evidence",text(p,"evidence",4000));
        if(!state.equals("completed"))report.put("next_step",text(p,"next_step",2000));
        if(state.equals("waiting")||state.equals("progress")){
            long min=state.equals("progress")?60000:interval();long due=p.optLong("next_check_at",AssistantScheduler.now()+min);
            if(due<0)throw invalid();report.put("next_check_at",Math.max(AssistantScheduler.now()+min,due)).put("condition",condition(p.optJSONObject("condition")==null?new JSONObject():p.getJSONObject("condition")));
        }
        if(state.equals("needs_user"))report.put("question",text(p,"question",2000));
        // Staged only. A native success and reconciled tool receipts must commit this report.
        e.put("followup_report",report);s.save(e);return new JSONObject().put("recorded",true);
    }
    boolean online(){try{ConnectivityManager c=s.context.getSystemService(ConnectivityManager.class);NetworkCapabilities n=c.getNetworkCapabilities(c.getActiveNetwork());return n!=null&&n.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);}catch(Exception unavailable){return false;}}
    boolean workspaceReady(JSONObject r)throws Exception{
        JSONObject f=r.optJSONObject("followup");if(f==null||!f.has("workspace_task_id"))return true;
        try(os.aios.core.workspace.WorkspaceStore workspace=new os.aios.core.workspace.WorkspaceStore(s.context)){return workspace.plannerExecution(f.getString("workspace_task_id"),r.getString("id")).optBoolean("runnable");}catch(IllegalArgumentException missing){return false;}
    }
    boolean ready(JSONObject f)throws Exception{
        JSONObject c=f.getJSONObject("condition");String kind=c.getString("kind");
        if(kind.equals("network"))return online();
        if(kind.equals("assistant_execution")){JSONObject e=s.execution(c.getString("id"));return AssistantScheduler.terminal(e.optString("state"))||e.optString("state").equals("outcome_unknown");}
        if(kind.equals("program_run")){JSONObject e=s.store.run(c.getString("id"));return e!=null&&!Set.of("running","queued").contains(e.optString("status"));}
        return true;
    }
    static long morning(long now){return Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).plusDays(1).toLocalDate().atTime(8,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();}
    void reconcile(JSONObject r)throws Exception{
        JSONObject f=r.getJSONObject("followup");
        if(f.has("workspace_task_id")&&r.optBoolean("enabled")&&!Set.of("completed","cancelled").contains(f.optString("state"))){
            try(os.aios.core.workspace.WorkspaceStore workspace=new os.aios.core.workspace.WorkspaceStore(s.context)){JSONObject task=workspace.plannerExecution(f.getString("workspace_task_id"),r.getString("id"));if(task.optString("lifecycle").equals("cancelled")||task.optString("status").equals("done")){s.call("rule.delete",new JSONObject().put("id",r.getString("id")).put("expected_revision",r.getLong("revision")));return;}}
            catch(IllegalArgumentException missing){s.call("rule.delete",new JSONObject().put("id",r.getString("id")).put("expected_revision",r.getLong("revision")));return;}
        }
        if(!r.optBoolean("enabled")||!Set.of("waiting","progress").contains(f.optString("state"))){r.put("next_at",0);s.saveRule(r);return;}
        long now=AssistantScheduler.now();JSONObject c=dayConfig();
        if(!workspaceReady(r)){JSONArray running=active(r);for(int i=0;i<running.length();i++)s.stop(running.getJSONObject(i),"workspace_waiting");defer(r,"workspace_waiting",now+interval());return;}
        if(!c.getBoolean("enabled")){r.put("next_at",0);s.saveRule(r);return;}
        resumeStopped(r.getString("id"),"workspace_waiting");
        if(active(r).length()>0){r.put("next_at",0);s.saveRule(r);return;}
        boolean conditionReady=ready(f);String kind=f.getJSONObject("condition").getString("kind");boolean becameReady=conditionReady&&!f.optBoolean("condition_ready");f.put("condition_ready",conditionReady);
        // Dependency/network completion can wake early; normal time checks respect the due date.
        if(now<f.getLong("next_check_at")&&(kind.equals("time")||!becameReady)){r.put("next_at",f.getLong("next_check_at"));s.saveRule(r);return;}
        f.put("last_checked_at",now);
        if(!conditionReady){defer(r,"condition",now+interval());return;}
        int hour=LocalTime.now().getHour();if(!f.optBoolean("allow_night")&&(hour<8||hour>=22)){
            long at=hour<8?LocalDate.now().atTime(8,0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli():morning(now);defer(r,"quiet",at);return;
        }
        if(c.getInt("used_runs")>=c.getInt("daily_runs")){defer(r,"budget",morning(now));return;}
        // Reserve before enqueueing. Lost/unknown attempts never refund this conservative run budget.
        long sequence=f.optLong("sequence")+1;JSONObject event=new JSONObject().put("id","followup:"+r.getString("id")+":"+sequence).put("type","automation.followup").put("time_ms",now).put("data",dependency(f));
        s.accept(r,event);
        if(s.rows("assistant_executions","WHERE rule_id=? AND event_id=?",r.getString("id"),event.getString("id")).length()==0){defer(r,"capacity",now+interval());return;}
        c.put("used_runs",c.getInt("used_runs")+1);saveConfig(c);f.put("sequence",sequence).put("reason","").put("next_check_at",now+interval());r.put("next_at",0);s.saveRule(r);
    }
    void defer(JSONObject r,String reason,long next)throws Exception{r.getJSONObject("followup").put("reason",reason).put("next_check_at",next);r.put("next_at",next);s.saveRule(r);}
    boolean dispatchable(JSONObject r)throws Exception{
        if(!is(r))return true;if(!workspaceReady(r))return false;JSONObject f=r.getJSONObject("followup");
        int hour=LocalTime.now().getHour();return r.optBoolean("enabled")&&config().getBoolean("enabled")&&Set.of("waiting","progress").contains(f.optString("state"))&&(f.optBoolean("allow_night")||(hour>=8&&hour<22));
    }
    void resumeStopped(String rule,String reason)throws Exception{
        JSONArray all=rule==null?s.rows("assistant_executions","WHERE state='paused'"):s.rows("assistant_executions","WHERE rule_id=? AND state='paused'",rule);
        for(int i=0;i<all.length();i++){JSONObject e=all.getJSONObject(i);if(!is(e.getJSONObject("rule"))||!e.optString("pause_reason").equals(reason)||e.optBoolean("unknown_write")||!e.optString("tool_inflight").isEmpty()||e.optBoolean("submitted"))continue;e.put("state","queued").put("pause_reason","");e.remove("followup_report");s.save(e);}
    }
    void manualStop(JSONObject e,String reason)throws Exception{
        if(!is(e.getJSONObject("rule"))||!Set.of("manual","cancel").contains(reason))return;
        JSONObject r=require(e.getString("rule_id"));if(r.optBoolean("deleted")||Set.of("completed","cancelled").contains(r.getJSONObject("followup").optString("state")))return;ruleControl(r,reason.equals("cancel")?"delete":"pause");r.put("enabled",false).put("revision",r.getLong("revision")+1);s.saveRule(r);
    }
    void ruleControl(JSONObject r,String action)throws Exception{
        if(!is(r))return;JSONObject f=r.getJSONObject("followup");
        if(action.equals("resume")){if(!f.optString("state").equals("paused"))throw conflict();f.put("state",f.optString("before_pause","waiting")).put("next_check_at",AssistantScheduler.now()+interval());resumeStopped(r.getString("id"),"rule_paused");resumeStopped(r.getString("id"),"manual");}
        else if(action.equals("delete"))f.put("state","cancelled");
        else if(!f.optString("state").equals("paused")){f.put("before_pause",f.optString("state")).put("state","paused");}
    }
    void releaseCompleted(JSONObject r)throws Exception{
        if(!Set.of("completed","cancelled").contains(r.getJSONObject("followup").optString("state")))return;
        JSONObject c=r.optJSONObject("screen_context");if(c==null)return;String owner=c.optString("owner");
        if(!owner.isEmpty()){s.db().execSQL("UPDATE assistant_slots SET phase='releasing' WHERE owner=? AND phase IN ('retained','idle')",new Object[]{owner});c.put("state","releasing").put("reason","followup_completed");}
    }
    void resolved(JSONObject e)throws Exception{
        if(!is(e.getJSONObject("rule")))return;JSONObject r=require(e.getString("rule_id")),f=r.getJSONObject("followup");
        if(!Set.of("outcome_unknown","attention").contains(f.optString("state")))return;
        f.put("state",e.optString("state").equals("succeeded")?"completed":"cancelled").put("evidence",e.optString("resolution_evidence")).put("reason","");r.put("next_at",0).put("revision",r.getLong("revision")+1);s.saveRule(r);
    }
    void finished(JSONObject e)throws Exception{
        if(!is(e.getJSONObject("rule"))||e.optBoolean("followup_committed"))return;
        String state=e.getString("state");if(!AssistantScheduler.terminal(state)&&!Set.of("outcome_unknown","paused").contains(state))return;
        JSONObject r=require(e.getString("rule_id")),f=r.getJSONObject("followup"),report=e.optJSONObject("followup_report");
        // Preemption continues the same execution. No occurrence or budget is duplicated.
        if(state.equals("paused")&&Set.of("preempted","followup_disabled","rule_paused","manual","workspace_waiting").contains(e.optString("pause_reason"))){e.remove("followup_report");e.put("pending_result",false);return;}
        boolean notify=false;
        if(!r.optBoolean("enabled")||Set.of("paused","cancelled").contains(f.optString("state"))){e.put("pending_result",false);if(f.optString("state").equals("paused")&&e.optBoolean("submitted"))f.put("before_pause","attention");}
        else if(state.equals("succeeded")&&report!=null){
            for(String k:new String[]{"state","summary","evidence","next_step","next_check_at","condition","question"})if(report.has(k))f.put(k,report.get(k));
            f.put("failures",0).put("reason","");if(!f.getJSONObject("condition").toString().equals(e.getJSONObject("rule").getJSONObject("followup").getJSONObject("condition").toString()))f.put("condition_ready",false);f.remove("answer");notify=Set.of("completed","needs_user").contains(report.getString("state"));
        }else if(Set.of("failed","expired").contains(state)&&!e.optBoolean("submitted")&&f.optInt("failures")<3){
            int failures=f.optInt("failures")+1;f.put("failures",failures).put("state","waiting").put("reason","retry").put("next_check_at",AssistantScheduler.now()+interval()*(1L<<failures));f.put("condition_ready",true);
        }else{
            // Uncertain effects or an unstructured model finish require inspection, never replay.
            f.put("state",state.equals("cancelled")?"cancelled":state.equals("outcome_unknown")?"outcome_unknown":"attention");
            f.put("reason",state.equals("succeeded")?"missing_report":state).put("failures",f.optInt("failures")+1);notify=!state.equals("cancelled");
        }
        String fingerprint=f.optString("state")+":"+f.optString("summary")+":"+f.optString("reason");
        if(fingerprint.equals(f.optString("last_notification")))notify=false;
        if(notify)f.put("last_notification",fingerprint);
        f.put("last_result_at",AssistantScheduler.now());r.put("next_at",Set.of("waiting","progress").contains(f.optString("state"))?f.optLong("next_check_at"):0).put("revision",r.getLong("revision")+1);
        releaseCompleted(r);s.saveRule(r);e.put("pending_result",notify).put("followup_committed",true).put("followup_state",f.optString("state"));
    }
}
