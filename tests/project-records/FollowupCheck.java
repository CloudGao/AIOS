package os.aios.agent;
import android.app.Instrumentation;
import android.os.Bundle;
import android.content.Context;
import org.json.*;
public final class FollowupCheck extends Instrumentation{
 public void onCreate(Bundle b){super.onCreate(b);start();}
 public void onStart(){Bundle out=new Bundle();try{
 Context c=getTargetContext();JSONObject previous=AssistantConversation.state(c);
 if(java.util.Set.of("running","queued").contains(previous.optString("status"))){
 if(!previous.optString("text").startsWith("This is a fictional local acceptance fixture."))throw new IllegalStateException("Foreground assistant busy");
 AssistantConversation.cancel(c);c.startForegroundService(new android.content.Intent(c,AgentService.class));
 for(int i=0;i<30&&java.util.Set.of("running","queued").contains(AssistantConversation.state(c).optString("status"));i++)Thread.sleep(1000);
 }
 os.aios.runtime.CoreRuntimeClient core=new os.aios.runtime.CoreRuntimeClient(c);
 String project=core.call("workspace","project.create",new JSONObject().put("title","Project records acceptance (fictional)")).getJSONObject("data").getString("id");
 String task=core.call("workspace","task.create",new JSONObject().put("title","Review fictional offer once").put("project_id",project).put("executor","ai")).getJSONObject("data").getString("id");
 c.startForegroundService(new android.content.Intent(c,AgentService.class));
 AssistantConversation.fresh(c);
 AssistantConversation.enqueue(c,"Local acceptance. For my fictional job project "+project+" I delegate exactly one background check to AI task "+task+". Register a proactive followup now bound to that workspace_task_id, time condition and next check in one minute. It may run at night for this test. Only on the later autonomous run, save one project record with key offer-review, type review, title Offer review, content Fictional offer reviewed, then report completed. Authorize only the three capabilities workspace.project.records.get, workspace.project.records.list, workspace.project.records.save for this project. The terminal automation followup.report is implicit. On the later run finish by calling automation action followup.report with state=completed, summary and evidence after the record is read back. Do not send messages or contact anyone. Finish the current conversation after registering.");
 String state="",rule="";int records=0;long end=android.os.SystemClock.elapsedRealtime()+420000;
 while(android.os.SystemClock.elapsedRealtime()<end){Thread.sleep(5000);
 JSONObject item=core.call("workspace","task.get",new JSONObject().put("id",task)).getJSONObject("data");
 state=item.optString("execution_state");rule=item.optString("followup_id");
 records=core.call("workspace","project.records.list",new JSONObject().put("project_id",project)).getJSONObject("data").getJSONArray("items").length();
 android.util.Log.i("ProjectFixture","bound="+!rule.isEmpty()+" state="+state+" records="+records);if(state.equals("paused")||state.equals("completed")||state.equals("failed")||state.equals("needs_user"))break;
 if(rule.isEmpty()&&AssistantConversation.state(c).optString("status").equals("completed"))break;
 }
 out.putString("stream",("completed".equals(state)&&records==1?"PASS":"INCOMPLETE")+" model followup bound="+!rule.isEmpty()+" state="+state+" records="+records+"\n");finish(-1,out);
 }catch(Throwable e){out.putString("stream","ERROR "+android.util.Log.getStackTraceString(e));finish(0,out);}}
}


