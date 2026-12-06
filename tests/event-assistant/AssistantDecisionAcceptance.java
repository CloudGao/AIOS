package os.aios.core.automation;
import android.content.Context;import org.json.*;import java.util.*;
final class AssistantDecisionAcceptance {
 int count;AssistantScheduler s;AutomationStore store;
 interface Op{void run()throws Exception;}
 void check(boolean b,String label){if(!b)throw new AssertionError(label);count++;}
 void rejects(Op op,String label)throws Exception{try{op.run();}catch(Exception good){count++;return;}throw new AssertionError(label);}
 JSONObject create(String id,boolean event)throws Exception{JSONObject r=s.call("rule.create",new JSONObject().put("id",id).put("title",id).put("instruction","Observe battery").put("capabilities",new JSONArray().put("battery.read")).put("trigger",new JSONObject().put("type","time").put("schedule",new JSONObject().put("kind","once").put("at",System.currentTimeMillis()+3600000))));if(event){r.put("trigger",new JSONObject().put("type","event").put("topic","context.test"));s.saveRule(r);}return r;}
 void running(JSONObject r,String thread)throws Exception{JSONObject e=new JSONObject().put("id",thread).put("rule_id",r.getString("id")).put("rule",new JSONObject(r.toString())).put("thread_id",thread).put("state","running");s.db().execSQL("INSERT INTO assistant_executions(id,rule_id,event_id,thread_id,state,doc) VALUES(?,?,?,?,?,?)",new Object[]{thread,r.getString("id"),thread,thread,"running",e.toString()});}
 JSONObject plan(String thread,String key,long at)throws Exception{return s.call("decision.plan",new JSONObject().put("_caller_thread",thread).put("key",key).put("at",at).put("note","Inspect result later"));}
 static int run(Context c)throws Exception{return new AssistantDecisionAcceptance().execute(c);}
 int execute(Context c)throws Exception{String name="decision-acceptance-"+UUID.randomUUID()+".db";try{store=new AutomationStore(c,name);s=new AssistantScheduler(store,c,null);long at=System.currentTimeMillis()+3600000;
 JSONObject root=create("root",true);running(root,"event-thread");
 rejects(()->plan("unknown","x",at),"unknown caller cannot plan");
 JSONObject child=plan("event-thread","next",at),saved=s.rule(child.getString("id"));
 check(s.decision.busy(saved,"future-child"),"root and continuation serialize");check(!s.decision.busy(root,"event-thread"),"current execution excludes itself");
 check(saved.getString("authorization_id").equals(root.getString("authorization_id")),"inherits original grant");
 check(saved.getJSONArray("capabilities").toString().equals(root.getJSONArray("capabilities").toString()),"preserves scope");
 check(plan("event-thread","next",at).getLong("revision")==child.getLong("revision"),"same plan idempotent");
 check(plan("event-thread","next",at+60000).getString("id").equals(child.getString("id")),"stable continuation identity");
 rejects(()->plan("event-thread","bad key",at),"key validation");rejects(()->plan("event-thread","soon",System.currentTimeMillis()),"no spin wake");
 JSONObject explicit=create("explicit",false);running(explicit,"explicit-thread");rejects(()->plan("explicit-thread","x",at),"explicit jobs excluded");
 JSONObject e=s.execution("event-thread");e.put("unknown_write",true);s.save(e);rejects(()->plan("event-thread","x",at),"unknown outcome stops decisions");e.remove("unknown_write");e.put("followup_report",new JSONObject());s.save(e);rejects(()->plan("event-thread","x",at),"final receipt closes decisions");e.remove("followup_report");s.save(e);
 s.call("decision.cancel",new JSONObject().put("_caller_thread","event-thread").put("key","next"));rejects(()->plan("event-thread","next",at),"cancelled plan cannot resurrect");
 JSONObject other=plan("event-thread","other",at);check(s.decision.parentValid(s.rule(other.getString("id"))),"valid lineage");
 root.put("revision",root.getLong("revision")+1);s.saveRule(root);check(!s.decision.parentValid(s.rule(other.getString("id"))),"parent revision invalidates continuation");rejects(()->plan("event-thread","new",at),"old execution cannot use changed grant");
 JSONObject self=create("self-root",true);running(self,"self-root-thread");JSONObject future=plan("self-root-thread","next",at);JSONObject own=s.rule(future.getString("id"));own.put("next_at",0);s.saveRule(own);running(own,"self-next-thread");check(plan("self-next-thread","next",at+60000).getString("id").equals(own.getString("id")),"current continuation may schedule its next occurrence");
 JSONObject revoked=create("revoked",true);running(revoked,"revoked-thread");JSONObject dependent=plan("revoked-thread","child",at);new PolicyLedger(store).revoke(revoked.getString("authorization_id"));check(!s.decision.parentValid(s.rule(dependent.getString("id"))),"revocation invalidates child");rejects(()->plan("revoked-thread","other",at),"revocation blocks continuation");
 JSONObject bounded=create("bounded",true);running(bounded,"bounded-thread");for(int i=0;i<8;i++)plan("bounded-thread","key"+i,at);rejects(()->plan("bounded-thread","ninth",at),"bounded pending continuations");
 JSONObject summary=s.call("decision.context",new JSONObject().put("_caller_thread","event-thread"));check(summary.getJSONObject("current_execution").getString("id").equals("event-thread"),"current execution in shared situation");check(summary.toString().length()<15000,"bounded context");
 return count;}finally{if(store!=null)store.close();c.deleteDatabase(name);}}
}
