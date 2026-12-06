package os.aios.agent;
import android.app.Instrumentation;
import android.os.Bundle;
import android.content.Context;
import org.json.*;
public final class ScheduledRecordCheck extends Instrumentation{
 public void onCreate(Bundle b){super.onCreate(b);start();}
 public void onStart(){Bundle out=new Bundle();try{
 Context c=getTargetContext();JSONObject previous=AssistantConversation.state(c);
 if(java.util.Set.of("running","queued").contains(previous.optString("status"))){
 if(!previous.optString("text").startsWith("This is a fictional local acceptance fixture."))throw new IllegalStateException("Foreground assistant busy");
 AssistantConversation.cancel(c);c.startForegroundService(new android.content.Intent(c,AgentService.class));
 for(int i=0;i<30&&java.util.Set.of("running","queued").contains(AssistantConversation.state(c).optString("status"));i++)Thread.sleep(1000);
 }
 os.aios.runtime.CoreRuntimeClient core=new os.aios.runtime.CoreRuntimeClient(c);
 String quote=previous.optString("text");if(!quote.startsWith("Local acceptance."))throw new AssertionError("Wrong source");
 java.util.regex.Matcher m=java.util.regex.Pattern.compile("project ([^ ]+) I delegate exactly one background check to AI task ([^. ]+)").matcher(quote);if(!m.find())throw new AssertionError("Missing test IDs");String project=m.group(1),task=m.group(2);
 c.startForegroundService(new android.content.Intent(c,AgentService.class));
 String instructions="Open the existing project "+project+". Save a record now with workspace action project.records.save, arguments {project_id:'"+project+"',record_key:'offer-review',expected_revision:0,record:{type:'review',title:'Offer review',content:'Fictional offer reviewed'}}. Read it back using project.records.get. Then as FINAL tool call submit automation action followup.report with arguments {state:'completed',summary:'Reviewed fictional offer',evidence:'Verified stored offer-review revision 1'}.";
 JSONObject p=new JSONObject().put("id","verify-record-"+task).put("title","Fixture followup").put("goal",instructions).put("next_step",instructions).put("completion","Read back saved record and submit followup.report completed").put("authorization_scope","Only this fixture project and its receipt").put("source_quote",quote).put("_caller_thread",previous.getString("thread_id")).put("_caller_turn",previous.getString("turn_id")).put("workspace_task_id",task).put("allow_night",true).put("next_check_at",System.currentTimeMillis()+1000).put("capabilities",new JSONArray().put("project.records.get").put("project.records.list").put("project.records.save"));
 core.call("automation","followup.create",p);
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


