package os.aios.agent;
import android.app.Instrumentation;
import android.os.Bundle;
import android.content.Context;
import org.json.*;
import os.aios.runtime.CoreRuntimeClient;
public final class OneSentence extends Instrumentation {
 CoreRuntimeClient core;
 JSONObject call(String domain,String action,JSONObject args)throws Exception{
    JSONObject response=core.call(domain,action,args);
    return response.optJSONObject("data")==null?response:response.getJSONObject("data");
 }
 public void onCreate(Bundle b){super.onCreate(b);start();}
 public void onStart(){Bundle out=new Bundle();try{
 Context c=getTargetContext(); core=new CoreRuntimeClient(c);
 c.startForegroundService(new android.content.Intent(c,AgentService.class));
 JSONObject old=AssistantConversation.state(c); boolean resume=old.optString("text").startsWith("帮我建一个叫“星舟求职"); if(resume && java.util.Set.of("running","queued").contains(old.optString("status"))){AssistantConversation.cancel(c);for(int i=0;i<60&&java.util.Set.of("running","queued").contains(AssistantConversation.state(c).optString("status"));i++)Thread.sleep(1000);} resume=false;AssistantConversation.fresh(c);
 String name="星舟求职"+(System.currentTimeMillis()%1000000);
 String prompt="帮我建一个叫“"+name+"”的求职项目，我有两年安卓开发和自动化测试经验，请在一分钟后由 AI 在后台为虚构的星舟安卓开发岗整理一份简历并存回这个项目。";
 if(resume){String text=old.getString("text");name=text.substring(text.indexOf("“")+1,text.indexOf("”"));}else AssistantConversation.enqueue(c,prompt);
 String project="",task="",rule="",state="",observed="";int docs=0;
 long until=android.os.SystemClock.elapsedRealtime()+480000;
 while(android.os.SystemClock.elapsedRealtime()<until){
 Thread.sleep(5000);
 if(project.isEmpty()){
 JSONArray ps=call("workspace","project.list",new JSONObject().put("limit",200)).getJSONArray("items");
 for(int i=0;i<ps.length();i++)if(ps.getJSONObject(i).optString("title").contains(name))project=ps.getJSONObject(i).getString("id");
 }
 if(!project.isEmpty()){
 JSONObject arg=new JSONObject().put("project_id",project);
 JSONArray tasks=call("workspace","planner.list",new JSONObject(arg.toString()).put("include_closed",true)).getJSONArray("items");
 for(int i=0;i<tasks.length();i++){
 JSONObject t=tasks.getJSONObject(i);if(!t.optString("followup_id").isEmpty()){task=t.getString("id");rule=t.getString("followup_id");state=t.optString("execution_state");}
 }
 docs=call("workspace","project.records.list",arg).getJSONArray("items").length();
 }
 String status=AssistantConversation.state(c).optString("status");
 String line="project="+!project.isEmpty()+" rule="+!rule.isEmpty()+" state="+state+" records="+docs+" chat="+status;
 if(!line.equals(observed)){android.util.Log.i("DelegationFixture",line);observed=line;}
 if(state.equals("completed")&&docs>0){
 JSONArray runs=call("automation","execution.list",new JSONObject().put("rule_id",rule)).getJSONArray("items");
 boolean success=false;for(int i=0;i<runs.length();i++)success|=runs.getJSONObject(i).optString("state").equals("succeeded");
 JSONArray rows=call("workspace","project.records.list",new JSONObject().put("project_id",project)).getJSONArray("items");
 for(int i=0;i<rows.length();i++){String k=rows.getJSONObject(i).getString("record_key");JSONObject rec=call("workspace","project.records.get",new JSONObject().put("project_id",project).put("record_key",k)).getJSONObject("record");
 if(success&&task.equals(rec.optString("task_id"))&&rec.optString("content").length()>30){out.putString("stream","PASS "+name+" | "+line+" | scheduled execution succeeded | "+rec.optString("title")+" | saved characters="+rec.getString("content").length()+"\n");finish(-1,out);return;}}
 }
 if(state.equals("paused")||state.equals("needs_user")||(rule.isEmpty()&&status.equals("completed")))break;
 }
 out.putString("stream","FAIL "+name+" "+observed+" reply="+AssistantConversation.state(c).optString("reply")+"\n");finish(0,out);
 }catch(Throwable e){out.putString("stream","ERROR "+android.util.Log.getStackTraceString(e));finish(0,out);}}
}


