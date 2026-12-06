package os.aios.core.automation;
import org.json.*;
import java.util.*;
/** Shared situation and authority-preserving continuation. No second task store. */
final class AssistantDecision {
 final AssistantScheduler s;
 AssistantDecision(AssistantScheduler scheduler){s=scheduler;}
 static boolean autonomous(JSONObject r){return r.has("followup")||r.has("decision_parent")||"event".equals(r.optJSONObject("trigger")==null?"":r.optJSONObject("trigger").optString("type"));}
 static JSONObject brief(JSONObject x,String...keys)throws Exception{JSONObject v=new JSONObject();for(String k:keys)if(x.has(k)){Object a=x.get(k);v.put(k,a instanceof String&&((String)a).length()>500?((String)a).substring(0,500):a);}return v;}
 JSONObject context(String thread)throws Exception{
  JSONArray tasks=new JSONArray(),recent=new JSONArray();boolean partial=false;int chars=0;
  JSONArray all=s.rows("assistant_rules","ORDER BY rowid DESC");
  for(int i=0;i<all.length();i++){JSONObject r=all.getJSONObject(i);if(r.optBoolean("deleted"))continue;
   JSONObject v=brief(r,"id","title","enabled","revision","next_at","instruction","decision_parent","decision_note");JSONObject f=r.optJSONObject("followup");
   if(f!=null)v.put("followup",brief(f,"goal","state","next_step","next_check_at","question","summary"));
   if(chars+v.toString().length()>9000||tasks.length()>=25){partial=true;continue;}tasks.put(v);chars+=v.toString().length();
  }
  JSONArray runs=s.rows("assistant_executions","ORDER BY rowid DESC LIMIT 20");for(int i=0;i<runs.length();i++){JSONObject e=runs.getJSONObject(i);JSONObject v=brief(e,"id","rule_id","state","updated_at","reply","pause_reason");if(chars+v.toString().length()>13000){partial=true;break;}recent.put(v);chars+=v.toString().length();}
  JSONObject own=s.internal("thread",new JSONObject().put("thread_id",thread));
  return new JSONObject().put("at",AssistantScheduler.now()).put("rules",tasks).put("executions",recent).put("partial",partial).put("current_execution",own.length()==0?new JSONObject():brief(own,"id","rule_id","state"));
 }
 boolean busy(JSONObject r,String execution)throws Exception{
  String root=r.optString("decision_parent",r.getString("id"));JSONArray active=s.rows("assistant_executions","WHERE state IN ('preparing','running','pausing','cancelling','reconciling','waiting_user','outcome_unknown')");
  for(int i=0;i<active.length();i++){JSONObject e=active.getJSONObject(i);if(e.getString("id").equals(execution))continue;JSONObject rule=e.getJSONObject("rule");if(root.equals(rule.optString("decision_parent",e.getString("rule_id"))))return true;}return false;
 }
 boolean parentValid(JSONObject r)throws Exception{
  if(!r.has("decision_parent"))return true;
  try{JSONObject p=s.rule(r.getString("decision_parent"));if(!p.optBoolean("enabled")||p.optBoolean("deleted")||p.getLong("revision")!=r.getLong("decision_parent_revision"))return false;
   new PolicyLedger(s.store).require(p.getString("authorization_id"),"scheduler.execute","",1);return true;
  }catch(Exception invalid){return false;}
 }
 JSONObject caller(JSONObject p)throws Exception{
  JSONObject e=s.internal("thread",new JSONObject().put("thread_id",p.optString("_caller_thread")));
  if(e.length()==0||!e.optString("state").equals("running")||e.optBoolean("unknown_write")||e.has("followup_report"))throw new SecurityException("decision_inactive");
  JSONObject r=s.rule(e.getString("rule_id"));if(e.getJSONObject("rule").getLong("revision")!=r.getLong("revision"))throw new SecurityException("decision_stale_execution");if(!autonomous(r)||!r.optBoolean("enabled")||r.optBoolean("deleted")||!parentValid(r))throw new SecurityException("decision_scope");
  new PolicyLedger(s.store).require(r.getString("authorization_id"),"scheduler.execute","",1);return r;
 }
 JSONObject call(String action,JSONObject p)throws Exception{
  if(action.equals("context"))return context(p.optString("_caller_thread"));
  if(action.equals("check")){JSONObject r=s.followups.require(p.getString("id"));JSONObject f=r.getJSONObject("followup");
   if(!r.optBoolean("enabled")||!Set.of("waiting","progress").contains(f.optString("state")))return new JSONObject().put("checked",false);
   s.followups.reconcile(r);s.wake();return new JSONObject().put("checked",true).put("state",f.optString("state"));}
  JSONObject parent=caller(p);
  // Followups already have their own conditional continuation; use report there.
  if(parent.has("followup"))throw new SecurityException("use_followup_report");
  String root=parent.optString("decision_parent",parent.getString("id"));JSONObject authority=s.rule(root);
  String key=p.getString("key");if(!key.matches("[A-Za-z0-9_-]{1,32}"))throw new IllegalArgumentException("decision_key");
  String id="decision:"+java.util.UUID.nameUUIDFromBytes((root+":"+key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
  JSONObject prior=null;try{prior=s.rule(id);}catch(IllegalArgumentException absent){}
  if(prior!=null&&(!root.equals(prior.optString("decision_parent"))||prior.optBoolean("deleted")||!prior.optBoolean("enabled")))throw new SecurityException("decision_cancelled");
  if(action.equals("cancel")){if(prior==null)return new JSONObject().put("cancelled",false);return s.call("rule.delete",new JSONObject().put("id",id).put("expected_revision",prior.getLong("revision")));}
  if(!action.equals("plan"))throw new IllegalArgumentException("decision_action");
  JSONArray inFlight=s.rows("assistant_executions","WHERE rule_id=? AND state NOT IN ('succeeded','failed','cancelled','expired')",id);for(int i=0;i<inFlight.length();i++)if(!p.optString("_caller_thread").equals(inFlight.getJSONObject(i).optString("thread_id")))throw new IllegalStateException("decision_plan_busy");
  {int outstanding=0;JSONArray rules=s.rows("assistant_rules","WHERE json_extract(doc,'$.decision_parent')=?",root);for(int i=0;i<rules.length();i++){JSONObject child=rules.getJSONObject(i);if(!id.equals(child.getString("id"))&&child.optBoolean("enabled")&&!child.optBoolean("deleted")&&(child.optLong("next_at")>0||s.rows("assistant_executions","WHERE rule_id=? AND state NOT IN ('succeeded','failed','cancelled','expired')",child.getString("id")).length()>0))outstanding++;}if(outstanding>=8)throw new IllegalStateException("decision_capacity");}
  long at=p.getLong("at");if(at<AssistantScheduler.now()+60000||at>AssistantScheduler.now()+366L*86400000)throw new IllegalArgumentException("decision_time");
  String note=p.getString("note");if(note.isBlank()||note.length()>2000)throw new IllegalArgumentException("decision_note");
  JSONObject def=new JSONObject(authority.toString());for(String k:new String[]{"followup","screen_context","subscription","last_trigger_at"})def.remove(k);
  def.put("id",id).put("screen_policy","recreate").put("context_mode","rule").put("repeat_policy","coalesce").put("queue_limit",1)
   .put("trigger",new JSONObject().put("type","time").put("schedule",new JSONObject().put("kind","once").put("at",at)));
  if(prior!=null)def.put("expected_revision",prior.getLong("revision"));
  if(prior!=null&&prior.optLong("next_at")==at&&note.equals(prior.optString("decision_note")))return brief(prior,"id","revision","next_at","decision_parent","decision_note");
  JSONObject saved=s.validate(def);saved.put("id",id).put("revision",prior==null?1:prior.getLong("revision")+1).put("enabled",true).put("deleted",false).put("created_at",prior==null?AssistantScheduler.now():prior.getLong("created_at")).put("effective_at",AssistantScheduler.now()).put("next_at",at);
  saved.put("decision_parent",root).put("decision_parent_revision",authority.getLong("revision")).put("decision_note",note).put("authorization_id",authority.getString("authorization_id"));s.saveRule(saved);s.wake();
  return brief(saved,"id","revision","next_at","decision_parent","decision_note");
 }
}
