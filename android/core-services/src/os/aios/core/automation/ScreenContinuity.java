package os.aios.core.automation;

import org.json.*;
import java.util.*;

/** Screen holds live in the existing rule/slot transaction, never in model-supplied state. */
final class ScreenContinuity {
    final AssistantScheduler s;
    final Map<String,JSONObject> live=new HashMap<>();
    ScreenContinuity(AssistantScheduler scheduler){s=scheduler;}
    static boolean retains(JSONObject rule){return "retain".equals(rule.optString("screen_policy","recreate"));}
    static void validate(android.content.Context context,JSONObject rule)throws Exception{
        String policy=rule.optString("screen_policy","recreate");
        if(!Set.of("recreate","retain").contains(policy))throw new IllegalArgumentException(context.getString(os.aios.core.R.string.invalid_screen_policy));
        rule.put("screen_policy",policy);
        if(retains(rule)){
            if(!rule.optString("resource_mode").equals("screen"))throw new IllegalArgumentException(context.getString(os.aios.core.R.string.screen_retention_requires_screen_mode));
            boolean ui=false;JSONArray caps=rule.getJSONArray("capabilities");
            for(int i=0;i<caps.length();i++)if(caps.getString(i).equals("ui.action"))ui=true;
            if(!ui)throw new IllegalArgumentException(context.getString(os.aios.core.R.string.screen_retention_requires_ui_capability));
            rule.put("context_mode","rule");
        }
        rule.remove("screen_context");rule.remove("_caller_thread");
    }
    JSONObject context(JSONObject rule){JSONObject c=rule.optJSONObject("screen_context");return c==null?new JSONObject():c;}
    JSONArray ids(JSONObject c){JSONArray a=c.optJSONArray("session_ids");return a==null?new JSONArray():a;}
    boolean contains(JSONObject c,String sid){JSONArray a=ids(c);for(int i=0;i<a.length();i++)if(sid.equals(a.optString(i)))return true;return false;}
    JSONObject contextRule(String sid)throws Exception{
        JSONArray rules=s.rows("assistant_rules","ORDER BY rowid");
        for(int i=0;i<rules.length();i++){JSONObject r=rules.getJSONObject(i);if(contains(context(r),sid))return r;}
        return null;
    }
    JSONObject slot(String sid)throws Exception{
        JSONArray all=s.status().getJSONArray("slots");for(int i=0;i<all.length();i++)if(sid.equals(all.getJSONObject(i).optString("session_id")))return all.getJSONObject(i);return null;
    }
    void lost(JSONObject rule,String reason)throws Exception{
        JSONObject c=context(rule);if(c.length()==0)return;
        c.put("state","lost").put("reason",reason);rule.put("screen_context",c);s.saveRule(rule);
    }
    void reset(JSONObject rule,String reason)throws Exception{
        JSONObject c=context(rule);JSONArray original=ids(c),a=new JSONArray();for(int i=0;i<original.length();i++){JSONObject sl=slot(original.getString(i));if(sl!=null&&c.optString("owner").equals(sl.optString("owner")))a.put(original.getString(i));}c.put("session_ids",a);
        for(int i=0;i<a.length();i++)s.db().execSQL("UPDATE assistant_slots SET phase='releasing' WHERE session_id=?",new Object[]{a.getString(i)});
        if(a.length()==0){if(Set.of("explicit_reset","policy_changed","rule_deleted").contains(reason))rule.remove("screen_context");else if(c.length()>0){c.put("state","lost").put("reason",reason);rule.put("screen_context",c);}s.saveRule(rule);return;}
        c.put("state","releasing").put("reason",reason);rule.put("screen_context",c);s.saveRule(rule);
        String owner=c.optString("owner");
        if(!owner.isEmpty()&&!owner.startsWith("user:")){JSONObject e=s.execution(owner);if(!e.optString("state").equals("cancelling")&&!AssistantScheduler.terminal(e.optString("state")))s.stop(e,reason);}
    }
    void edited(JSONObject previous,JSONObject rule)throws Exception{
        if(previous==null)return;
        JSONObject c=context(previous);if(c.length()==0)return;
        rule.put("screen_context",c);
        if(retains(rule)&&ids(c).length()>rule.getInt("max_screens"))throw new IllegalArgumentException(s.context.getString(os.aios.core.R.string.screen_binding_capacity));
        if(!retains(rule))reset(rule,"policy_changed");
    }
    JSONObject bind(JSONObject p)throws Exception{
        JSONObject rule=s.rule(p.getString("id"));
        if(rule.getLong("revision")!=p.getLong("expected_revision"))throw new IllegalStateException(s.context.getString(os.aios.core.R.string.screen_rule_revision_conflict));
        String thread=p.optString("_caller_thread");
        if(thread.isEmpty()||!retains(rule)||!rule.optBoolean("enabled")||rule.optBoolean("deleted"))throw new IllegalStateException(s.context.getString(os.aios.core.R.string.screen_binding_not_available));
        if(context(rule).length()>0||s.rows("assistant_executions","WHERE rule_id=? AND state NOT IN ('succeeded','failed','cancelled','expired')",rule.getString("id")).length()>0)throw new IllegalStateException(s.context.getString(os.aios.core.R.string.screen_rule_busy));
        JSONArray a=p.getJSONArray("session_ids");Set<String> seen=new HashSet<>();
        if(a.length()==0||a.length()>rule.getInt("max_screens"))throw new IllegalArgumentException(s.context.getString(os.aios.core.R.string.screen_binding_capacity));
        for(int i=0;i<a.length();i++){
            String sid=a.getString(i);JSONObject view=live.get(sid),slot=slot(sid);
            if(!seen.add(sid)||view==null||!view.optString("state").equals("active")||view.optBoolean("mirror_user_control")||!thread.equals(view.optString("thread_id"))||slot==null||!slot.optString("owner").equals("user:"+thread)||contextRule(sid)!=null)throw new SecurityException(s.context.getString(os.aios.core.R.string.screen_binding_owner_or_state_changed));
        }
        JSONObject c=new JSONObject().put("state","retained").put("session_ids",new JSONArray(a.toString())).put("source_thread",thread).put("thread_id","").put("owner","user:"+thread);
        rule.put("screen_context",c);rule.put("revision",rule.getLong("revision")+1);s.saveRule(rule);
        for(String sid:seen)s.db().execSQL("UPDATE assistant_slots SET phase='retained' WHERE session_id=?",new Object[]{sid});
        s.wake();return rule;
    }
    JSONObject resetRequest(JSONObject p)throws Exception{
        JSONObject r=s.rule(p.getString("id"));if(r.getLong("revision")!=p.getLong("expected_revision"))throw new IllegalStateException(s.context.getString(os.aios.core.R.string.screen_rule_revision_conflict));
        if(s.rows("assistant_executions","WHERE rule_id=? AND state IN ('preparing','running','pausing','cancelling','reconciling','waiting_user','outcome_unknown')",r.getString("id")).length()>0)throw new IllegalStateException(s.context.getString(os.aios.core.R.string.screen_stop_execution_first));
        reset(r,"explicit_reset");r.put("revision",r.getLong("revision")+1);s.saveRule(r);s.wake();return r;
    }
    // Only fresh Agent snapshots are accepted, including paused slots after a service restart.
    void sync(JSONArray sessions)throws Exception{
        live.clear();for(int i=0;i<sessions.length();i++){JSONObject v=sessions.getJSONObject(i);if(v.optString("mode").equals("background"))live.put(v.getString("session_id"),v);}
        JSONArray running=s.rows("assistant_executions","WHERE state IN ('preparing','running','waiting_user') ORDER BY rowid");
        for(int i=0;i<running.length();i++){
            JSONObject e=running.getJSONObject(i),r=s.rule(e.getString("rule_id"));if(!protectedExecution(e)||!retains(r))continue;
            JSONObject c=context(r);if(c.length()>0&&!c.optString("state").equals("in_use"))continue;
            JSONArray a=ids(c);Set<String> existing=new HashSet<>();for(int j=0;j<a.length();j++)existing.add(a.getString(j));
            JSONArray slots=s.slots(e.getString("id"));
            for(int j=0;j<slots.length();j++){String sid=slots.getJSONObject(j).optString("session_id");JSONObject v=live.get(sid);if(v!=null&&v.optBoolean("live_screen")&&existing.add(sid))a.put(sid);}
            if(a.length()>0){c.put("state","in_use").put("session_ids",a).put("thread_id",e.optString("thread_id")).put("owner",e.getString("id"));r.put("screen_context",c);s.saveRule(r);}
        }
        JSONArray rules=s.rows("assistant_rules","ORDER BY rowid");
        for(int i=0;i<rules.length();i++){
            JSONObject r=rules.getJSONObject(i),c=context(r);if(c.length()==0)continue;
            if(!r.optBoolean("enabled")||r.optBoolean("deleted")||!retains(r)){if(!c.optString("state").equals("releasing")&&(!c.optString("state").equals("lost")||ids(c).length()>0))reset(r,r.optBoolean("deleted")?"rule_deleted":"rule_paused");continue;}
            if(!Set.of("retained","in_use").contains(c.optString("state")))continue;
            try{new PolicyLedger(s.store).require(r.getString("authorization_id"),"ui.action","",1);}
            catch(SecurityException revoked){reset(r,"authorization_revoked");continue;}
            JSONArray a=ids(c);for(int j=0;j<a.length();j++){
                String sid=a.getString(j);JSONObject v=live.get(sid),slot=slot(sid);
                boolean valid=v!=null&&v.optInt("display_id",-1)>0&&v.optBoolean("live_screen")&&!v.optBoolean("mirror_user_control")&&slot!=null&&c.optString("owner").equals(slot.optString("owner"));
                if(valid){String thread=v.optString("thread_id");valid=thread.equals(c.optString("thread_id"))||thread.equals(c.optString("source_thread"));}
                if(!valid){lost(r,"screen_context_lost");String owner=c.optString("owner");if(!owner.startsWith("user:")&&!owner.isEmpty()){JSONObject e=s.execution(owner);if(!AssistantScheduler.terminal(e.optString("state")))s.stop(e,"screen_context_lost");}break;}
            }
        }
    }
    boolean prepare(JSONObject e,JSONObject r)throws Exception{
        JSONObject c=context(r);String state=c.optString("state");
        if(state.equals("lost")){e.put("state","paused").put("pause_reason","screen_context_lost");s.save(e);return false;}
        if(state.equals("releasing"))return false;
        if(!retains(e.getJSONObject("rule"))||c.length()==0) {
            e.remove("screen_handoff");s.save(e);
            JSONArray older=s.rows("assistant_executions","WHERE rule_id=? AND id<>?",e.getString("rule_id"),e.getString("id"));boolean waiting=false;
            for(int i=0;i<older.length();i++){JSONObject old=older.getJSONObject(i);if(!AssistantScheduler.terminal(old.optString("state")))continue;JSONArray slots=s.slots(old.getString("id"));for(int j=0;j<slots.length();j++){JSONObject slot=slots.getJSONObject(j);if(slot.optString("phase").equals("idle")){s.db().execSQL("UPDATE assistant_slots SET phase='releasing' WHERE id=?",new Object[]{slot.getInt("id")});waiting=true;}else if(slot.optString("phase").equals("releasing"))waiting=true;}}
            return !waiting;
        }
        if(c.length()==0)return true;
        if(!state.equals("retained")&&!state.equals("in_use"))return false;
        String owner=c.optString("owner"),id=e.getString("id");
        if(state.equals("in_use")&&!owner.equals(id))return false;
        JSONArray a=ids(c);for(int i=0;i<a.length();i++){JSONObject sl=slot(a.getString(i));if(sl==null||!owner.equals(sl.optString("owner"))||!live.containsKey(a.getString(i))){lost(r,"screen_context_lost");return false;}}
        for(int i=0;i<a.length();i++)s.db().execSQL("UPDATE assistant_slots SET owner=?,phase='allocated',generation=generation+1 WHERE session_id=?",new Object[]{id,a.getString(i)});
        c.put("owner",id).put("state","in_use");r.put("screen_context",c);s.saveRule(r);
        if(!c.optString("thread_id").isEmpty())e.put("thread_id",c.getString("thread_id"));
        e.put("screen_handoff",new JSONObject(c.toString()));s.save(e);return true;
    }
    void park(JSONObject e)throws Exception{
        if(!e.optBoolean("native_stopped")||!e.optString("tool_inflight").isEmpty()||e.optBoolean("unknown_write"))throw new IllegalStateException(s.context.getString(os.aios.core.R.string.screen_execution_not_stopped));
        JSONObject r=s.rule(e.getString("rule_id"));JSONArray owned=s.slots(e.getString("id")),a=new JSONArray();
        boolean retain=retains(e.getJSONObject("rule"))&&retains(r)&&r.optBoolean("enabled")&&!r.optBoolean("deleted")&&!e.optBoolean("screen_retention_released")&&!Set.of("lost","releasing").contains(context(r).optString("state"));
        for(int i=0;i<owned.length();i++){String sid=owned.getJSONObject(i).optString("session_id");if(sid.isEmpty())continue;a.put(sid);}
        if(retain)for(int i=0;i<a.length();i++){JSONObject view=live.get(a.getString(i));if(view==null||!view.optBoolean("live_screen")||view.optBoolean("mirror_user_control")){
            r.put("screen_context",new JSONObject().put("state","lost").put("reason","screen_context_lost").put("session_ids",a).put("thread_id",e.optString("thread_id")).put("owner",e.getString("id")));s.saveRule(r);
            e.put("state","paused").put("pause_reason","screen_context_lost").put("submitted",false).put("turn_id","").put("error",s.context.getString(os.aios.core.R.string.screen_context_lost));
            s.db().execSQL("UPDATE assistant_slots SET phase='releasing' WHERE owner=?",new Object[]{e.getString("id")});return;
        }}
        if(retain&&a.length()>0){r.put("screen_context",new JSONObject().put("state","retained").put("session_ids",a).put("thread_id",e.getString("thread_id")).put("owner",e.getString("id")));s.saveRule(r);}
        else if(context(r).optString("owner").equals(e.getString("id"))&&!Set.of("lost","releasing").contains(context(r).optString("state"))){r.remove("screen_context");s.saveRule(r);}
        s.db().execSQL("UPDATE assistant_slots SET phase=? WHERE owner=? AND session_id<>''",new Object[]{context(r).optString("state").equals("releasing")?"releasing":retain?"retained":"idle",e.getString("id")});
        s.db().execSQL("UPDATE assistant_slots SET owner='',phase='free' WHERE owner=? AND session_id=''",new Object[]{e.getString("id")});
        e.put("screens_parked_at",AssistantScheduler.now()).put("screens_retained",retain&&a.length()>0);
    }
    boolean protectedExecution(JSONObject e){return retains(e.optJSONObject("rule")==null?new JSONObject():e.optJSONObject("rule"))&&!e.optBoolean("screen_retention_released");}
    JSONObject lifecycle(String sid)throws Exception{
        JSONObject sl=slot(sid);if(sl==null)return new JSONObject().put("scheduled",false);
        String owner=sl.optString("owner");
        JSONObject execution=owner.startsWith("user:")?null:s.execution(owner);
        if(execution!=null&&!AssistantScheduler.terminal(execution.optString("state"))&&!execution.optBoolean("native_stopped"))return new JSONObject().put("scheduled",true).put("busy",true);
        if(sl.optString("phase").equals("releasing"))return new JSONObject().put("scheduled",true).put("release",true);
        JSONObject r=contextRule(sid);if(r!=null){JSONObject c=context(r);String st=c.optString("state");
            if(st.equals("releasing"))return new JSONObject().put("scheduled",true).put("release",true);
            if(st.equals("lost"))return new JSONObject().put("scheduled",true).put("retain",true).put("lost",true);
            if(sl.optString("owner").startsWith("user:"))return new JSONObject().put("scheduled",true).put("retain",true).put("bound",true);
        }
        if(sl.optString("phase").equals("releasing"))return new JSONObject().put("scheduled",true).put("release",true);
        if(owner.startsWith("user:"))return new JSONObject().put("scheduled",false);
        JSONObject e=s.execution(owner);boolean stopped=AssistantScheduler.terminal(e.optString("state"))&&e.optBoolean("native_stopped");
        return new JSONObject().put("scheduled",true).put("busy",!stopped).put("retain",sl.optString("phase").equals("retained")).put("idle",stopped&&sl.optString("phase").equals("idle"));
    }
    JSONObject access(JSONObject p)throws Exception{
        String sid=p.getString("session_id"),op=p.optString("operation");JSONObject r=contextRule(sid);
        if(r==null||Set.of("list","status","close").contains(op))return new JSONObject().put("allowed",true);
        JSONObject c=context(r);if(!c.optString("state").equals("in_use")||!p.optString("thread_id").equals(c.optString("thread_id")))return new JSONObject().put("allowed",false).put("state",c.optString("state").equals("lost")?"screen_context_lost":"screen_reserved_for_schedule");
        return new JSONObject().put("allowed",true);
    }
    void takenOver(JSONObject r,String sid)throws Exception{
        JSONObject c=context(r);JSONArray remaining=new JSONArray(),a=ids(c);
        for(int i=0;i<a.length();i++)if(!sid.equals(a.getString(i)))remaining.put(a.getString(i));
        c.put("session_ids",remaining).put("state","lost").put("reason","user_takeover");r.put("screen_context",c);s.saveRule(r);
    }
    void released(String sid)throws Exception{
        JSONObject r=contextRule(sid);
        if(r==null){
            JSONObject sl=slot(sid);
            if(sl==null||sl.optString("owner").startsWith("user:"))return;
            JSONObject e=s.execution(sl.getString("owner"));if(!protectedExecution(e))return;
            r=s.rule(e.getString("rule_id"));
            r.put("screen_context",new JSONObject().put("state","lost").put("session_ids",new JSONArray().put(sid)).put("thread_id",e.optString("thread_id")).put("owner",e.getString("id")));
        }
        JSONObject c=context(r);
        boolean intentional=c.optString("state").equals("releasing");
        String owner=c.optString("owner");
        if(!intentional&&!owner.isEmpty()&&!owner.startsWith("user:"))intentional=s.execution(owner).optBoolean("screen_retention_released");
        if(!intentional){lost(r,"screen_context_lost");if(!owner.isEmpty()&&!owner.startsWith("user:"))s.stop(s.execution(owner),"screen_context_lost");return;}
        JSONArray keep=new JSONArray(),a=ids(c);for(int i=0;i<a.length();i++)if(!sid.equals(a.getString(i)))keep.put(a.getString(i));
        if(keep.length()==0){
            if(c.optString("state").equals("releasing")&&!Set.of("explicit_reset","policy_changed","rule_deleted").contains(c.optString("reason")))
                c.put("session_ids",keep).put("state","lost");
            else r.remove("screen_context");
        }else c.put("session_ids",keep);s.saveRule(r);
    }
    JSONObject releaseRetention(JSONObject p)throws Exception{
        JSONObject e=s.internal("thread",p);if(e.length()==0)return new JSONObject().put("scheduled",false);
        if(!e.optString("state").equals("running"))throw new IllegalStateException(s.context.getString(os.aios.core.R.string.screen_execution_not_running));
        if(p.getString("retention").equals("retain")){if(!retains(e.getJSONObject("rule")))throw new SecurityException(s.context.getString(os.aios.core.R.string.screen_retention_not_in_rule));e.put("screen_retention_released",false);}
        else e.put("screen_retention_released",true);
        s.save(e);return new JSONObject().put("scheduled",true).put("retention",p.getString("retention"));
    }
    void threadBound(JSONObject e)throws Exception{
        JSONObject r=s.rule(e.getString("rule_id")),c=context(r);if(!c.optString("owner").equals(e.getString("id")))return;
        c.put("thread_id",e.getString("thread_id"));r.put("screen_context",c);s.saveRule(r);
    }
    void reclaimIdle(){
        s.db().execSQL("UPDATE assistant_slots SET phase='releasing' WHERE phase='idle'");
    }
    void disableAll()throws Exception{JSONArray rules=s.rows("assistant_rules","ORDER BY rowid");for(int i=0;i<rules.length();i++){JSONObject r=rules.getJSONObject(i);if(ids(context(r)).length()>0&&!context(r).optString("state").equals("releasing"))reset(r,"authorization_disabled");}s.db().execSQL("UPDATE assistant_slots SET phase='releasing' WHERE phase IN ('retained','idle')");}
}
