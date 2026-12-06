package os.aios.automation;

import android.app.*;
import android.widget.*;
import org.json.*;
import java.text.*;
import java.util.*;
import os.aios.core.AiosUi;
import os.aios.core.AiosTheme;

/** Embedded in the workspace automation surface; no second executor or lifecycle. */
final class FollowupPanel {
    final AssistantRulePanel host;final Activity a;
    FollowupPanel(AssistantRulePanel panel){host=panel;a=panel.activity;}
    void run(AssistantRulePanel.Job job,java.util.function.Consumer<JSONObject> done){
        int generation=host.viewGeneration;host.work.execute(()->{try{JSONObject result=job.run();a.runOnUiThread(()->{if(!host.closed&&!a.isDestroyed()&&generation==host.viewGeneration)done.accept(result);});}
        catch(Exception failure){android.util.Log.w("AIOSFollowup","Follow-up action failed",failure);a.runOnUiThread(()->{if(!host.closed&&!a.isDestroyed()&&generation==host.viewGeneration)new AlertDialog.Builder(a).setTitle(R.string.followup_error).setMessage(R.string.followup_error_hint).setPositiveButton(R.string.followup_back,null).show();});}});
    }
    JSONObject call(String action,JSONObject p)throws Exception{return host.call("followup."+action,p);}
    void show(){
        host.viewGeneration++;host.editorSnapshot=()->{android.os.Bundle b=new android.os.Bundle();b.putBoolean("followup_page",true);return b;};
        host.parent.removeAllViews();host.parent.addView(AiosUi.toolbar(a,a.getString(R.string.followup_title),host::show,AiosUi.iconButton(a,"refresh",a.getString(R.string.followup_refresh),this::show)));
        host.secondary(a.getString(R.string.followup_hint));
        run(()->new JSONObject().put("config",call("status",new JSONObject())).put("tasks",call("list",new JSONObject())),result->{
            JSONObject c=result.optJSONObject("config");
            host.parent.addView(AiosUi.switchRow(a,a.getString(R.string.followup_enabled),null,c.optBoolean("enabled"),on->configure(c,"enabled",on)));
            host.parent.addView(new AiosUi.Choice(a,new String[]{a.getString(R.string.followup_30),a.getString(R.string.followup_60)},c.optInt("interval_minutes")==60?1:0,index->{if((index==0?30:60)!=c.optInt("interval_minutes"))configure(c,"interval_minutes",index==0?30:60);}).view);
            NumberFormat numbers=NumberFormat.getIntegerInstance();host.secondary(a.getString(R.string.followup_budget,numbers.format(c.optInt("used_runs")),numbers.format(c.optInt("daily_runs"))));host.secondary(a.getString(R.string.followup_budget_hint));
            host.button(a.getString(R.string.followup_budget_edit),()->new AlertDialog.Builder(a).setTitle(R.string.followup_budget_edit).setItems(new String[]{numbers.format(6),numbers.format(12),numbers.format(24),numbers.format(48)},(dialog,index)->configure(c,"daily_runs",new int[]{6,12,24,48}[index])).setNegativeButton(R.string.followup_back,null).show());
            JSONArray rows=result.optJSONObject("tasks").optJSONArray("items");if(rows==null||rows.length()==0){host.secondary(a.getString(R.string.followup_empty));return;}
            LinearLayout list=host.group();for(int i=0;i<rows.length();i++){JSONObject r=rows.optJSONObject(i),f=r.optJSONObject("followup");list.addView(AiosUi.statusRow(a,AiosTheme.accent(a),r.optString("title"),label(r.optString("active_execution",f.optString("state"))),null,i==0,i==rows.length()-1,()->run(()->call("get",new JSONObject().put("id",r.getString("id"))),this::detail)));}
        });
    }
    void configure(JSONObject c,String key,Object value){run(()->call("configure",new JSONObject().put("expected_revision",c.getLong("revision")).put(key,value)),ignored->show());}
    String label(String state){int id=switch(state){case "queued","waiting_resource"->R.string.followup_queued;case "preparing","running","pausing","cancelling","reconciling"->R.string.followup_running;case "waiting_user"->R.string.followup_needs_user;case "waiting"->R.string.followup_waiting;case "progress"->R.string.followup_progress;case "needs_user"->R.string.followup_needs_user;case "completed"->R.string.followup_completed;case "paused"->R.string.followup_paused;case "cancelled"->R.string.followup_cancelled;case "outcome_unknown"->R.string.followup_outcome_unknown;default->R.string.followup_attention;};return a.getString(id);}
    String date(long millis){return millis<=0?a.getString(R.string.followup_none):DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(millis));}
    void mutate(JSONObject r,String action){run(()->call(action,new JSONObject().put("id",r.getString("id")).put("expected_revision",r.getLong("revision"))),this::detail);}
    void detail(JSONObject r){detail(r,"");}
    void detail(JSONObject r,String draft){
        host.viewGeneration++;host.editorSnapshot=()->{android.os.Bundle b=new android.os.Bundle();b.putBoolean("followup_page",true);b.putString("followup_id",r.optString("id"));return b;};
        host.parent.removeAllViews();JSONObject f=r.optJSONObject("followup");String state=f.optString("state");
        host.parent.addView(AiosUi.toolbar(a,r.optString("title"),this::show,AiosUi.iconButton(a,"refresh",a.getString(R.string.followup_refresh),()->run(()->call("get",new JSONObject().put("id",r.getString("id"))),this::detail))));
        host.heading(label(r.optString("active_execution",state)));host.text(a.getString(R.string.followup_goal,f.optString("goal")));host.secondary(a.getString(R.string.followup_completion,f.optString("completion")));host.secondary(a.getString(R.string.followup_scope,f.optString("authorization_scope")));host.text(a.getString(R.string.followup_next,f.optString("next_step")));
        if(!f.optString("summary").isBlank())host.text(f.optString("summary"));if(!f.optString("evidence").isBlank())host.secondary(f.optString("evidence"));
        host.secondary(a.getString(R.string.followup_last,date(f.optLong("last_checked_at"))));host.secondary(a.getString(R.string.followup_due,date(r.optLong("next_at"))));
        if(f.optString("reason").equals("quiet"))host.secondary(a.getString(R.string.followup_quiet));if(f.optString("reason").equals("budget"))host.secondary(a.getString(R.string.followup_budget_wait));
        if(state.equals("needs_user")){
            host.text(f.optString("question"));EditText answer=AiosUi.area(a,a.getString(R.string.followup_answer_hint),null,3);answer.setId(0x00af011);answer.setText(draft);host.parent.addView(answer);
            host.editorSnapshot=()->{android.os.Bundle b=new android.os.Bundle();b.putBoolean("followup_page",true);b.putString("followup_id",r.optString("id"));b.putString("followup_answer",answer.getText().toString());return b;};
            host.button(a.getString(R.string.followup_answer),()->{String value=answer.getText().toString();run(()->call("answer",new JSONObject().put("id",r.getString("id")).put("expected_revision",r.getLong("revision")).put("answer",value)),this::detail);});
        }
        if(Set.of("waiting","progress").contains(state))host.button(a.getString(R.string.followup_check),()->mutate(r,"check"));
        if(state.equals("attention"))host.button(a.getString(R.string.followup_resolve),()->{
            EditText evidence=AiosUi.area(a,a.getString(R.string.followup_evidence_hint),null,3);
            new AlertDialog.Builder(a).setTitle(R.string.followup_resolve).setView(AiosUi.dialogContent(a,evidence)).setNegativeButton(R.string.followup_back,null).setPositiveButton(R.string.followup_save,(d,w)->{String value=evidence.getText().toString();run(()->call("resolve",new JSONObject().put("id",r.getString("id")).put("expected_revision",r.getLong("revision")).put("outcome","completed").put("evidence",value)),this::detail);}).show();
        });
        if(state.equals("paused"))host.button(a.getString(R.string.followup_resume),()->mutate(r,"resume"));
        if(!Set.of("completed","cancelled","paused").contains(state))host.button(a.getString(R.string.followup_pause),()->mutate(r,"pause"));
        if(!Set.of("completed","cancelled").contains(state))host.button(a.getString(R.string.followup_cancel),()->mutate(r,"cancel"));
        run(()->host.call("execution.list",new JSONObject().put("rule_id",r.getString("id"))),result->{JSONArray rows=result.optJSONArray("items");if(rows==null||rows.length()==0)return;host.heading(a.getString(R.string.followup_records));for(int i=0;i<rows.length();i++){JSONObject e=rows.optJSONObject(i);host.button(date(e.optLong("created_at")),()->host.run(()->host.call("execution.get",new JSONObject().put("id",e.getString("id"))),full->host.execution(full,r)));}});
    }
}
