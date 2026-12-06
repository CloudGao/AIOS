package os.aios.core.workspace;
import android.content.Context;
import org.json.*;
import java.util.*;
/** Prepared for unified acceptance; isolated database only. Not executed during implementation. */
public final class PlannerAcceptance {
    interface Operation{void run()throws Exception;}
    int checks;WorkspaceStore store;
    JSONObject call(String op,JSONObject p)throws Exception{
        // Calendar/provider integration belongs to a separate opt-in fixture: never read user calendars here.
        if(op.startsWith("schedule.")){android.database.sqlite.SQLiteDatabase db=store.getWritableDatabase();db.beginTransaction();try{JSONObject result=store.execute(db,op,p);db.setTransactionSuccessful();return result;}finally{db.endTransaction();}}
        return store.call(op,p).getJSONObject("data");
    }
    JSONObject args(Object...values)throws Exception{JSONObject p=new JSONObject();for(int i=0;i<values.length;i+=2)p.put((String)values[i],values[i+1]);return p;}
    void check(boolean value,String label){if(!value)throw new AssertionError(label);checks++;}
    void rejects(Operation op,String label)throws Exception{try{op.run();}catch(Exception expected){checks++;return;}throw new AssertionError(label);}
    JSONObject get(String id)throws Exception{return call("task.get",args("id",id));}
    static int run(Context context)throws Exception{return new PlannerAcceptance().execute(context);}
    int execute(Context context)throws Exception{
        String database="planner-acceptance-"+UUID.randomUUID()+".db";
        try{store=new WorkspaceStore(context,database);
            JSONObject project=call("project.create",args("title","Project","category","work","goal","Deliver","completion","Verified"));String projectId=project.getString("id");
            JSONObject a=call("task.create",args("title","A","project_id",projectId,"executor","ai","tags",new JSONArray().put("work").put("work"))),b=call("task.create",args("title","B"));String aid=a.getString("id"),bid=b.getString("id");
            check(get(aid).getJSONArray("tags").length()==1,"tags normalized");
            call("dependency.link",args("id",aid,"expected_revision",get(aid).getLong("revision"),"prerequisite_id",bid));check(get(aid).getBoolean("blocked"),"incomplete prerequisite blocks execution");
            rejects(()->call("dependency.link",args("id",bid,"expected_revision",get(bid).getLong("revision"),"prerequisite_id",aid)),"cycle refused");
            rejects(()->call("dependency.link",args("id",projectId,"expected_revision",get(projectId).getLong("revision"),"prerequisite_id",aid)),"project membership cycle refused");
            call("task.update",args("id",bid,"expected_revision",get(bid).getLong("revision"),"status","done"));check(!get(aid).getBoolean("blocked"),"completion releases dependency");
            call("task.update",args("id",projectId,"expected_revision",get(projectId).getLong("revision"),"lifecycle","paused"));check(get(aid).getBoolean("blocked"),"project pause blocks child");
            call("task.update",args("id",projectId,"expected_revision",get(projectId).getLong("revision"),"lifecycle","active"));
            JSONObject followup=args("source_thread","thread","source_turn","turn","authorization_scope","read only");store.plannerBind(aid,"rule",followup);check(store.plannerExecution(aid,"rule").getBoolean("runnable"),"bound AI task is ready");
            store.plannerReceipt(aid,"other",args("state","completed"),"foreign");check(!get(aid).getString("status").equals("done"),"foreign receipt rejected");
            store.plannerReceipt(aid,"rule",args("state","completed","summary","done","evidence","verified"),"receipt");long revision=get(aid).getLong("revision");store.plannerReceipt(aid,"rule",args("state","completed"),"receipt");check(get(aid).getLong("revision")==revision,"receipt idempotency");check(get(aid).getString("status").equals("done"),"verified receipt marks completion");
            JSONObject task=call("task.create",args("title","Personal task"));String tid=task.getString("id");
            rejects(()->store.plannerBind(tid,"unauthorized",followup),"user responsibility cannot become AI execution by linking");
            JSONObject block=call("schedule.upsert",args("task_id",tid,"start_at",2000000000000L,"end_at",2000003600000L,"timezone","Asia/Hong_Kong","fixed",true));
            rejects(()->call("schedule.upsert",args("id",block.getString("id"),"expected_revision",block.getLong("revision"),"task_id",tid,"start_at",2000000000000L,"end_at",2000003600000L,"origin","ai")),"automatic planner respects manual block");
            rejects(()->call("schedule.upsert",args("task_id",tid,"start_at",2L,"end_at",1L)),"negative duration refused");
            rejects(()->call("schedule.upsert",args("task_id",tid,"start_at",1L,"end_at",86400001L,"all_day",true)),"all day uses UTC boundaries");
            rejects(()->call("task.update",args("id",tid,"expected_revision",0,"goal","stale")),"optimistic revision enforced");
            call("task.update",args("id",tid,"expected_revision",get(tid).getLong("revision"),"review_at",2000000000000L,"goal","Keep original"));
            store.close();store=new WorkspaceStore(context,database);check(get(tid).getString("goal").equals("Keep original"),"restart retains planning state");
            return checks;
        }finally{if(store!=null)store.close();context.deleteDatabase(database);}
    }
}
