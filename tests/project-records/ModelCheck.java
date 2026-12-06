package os.aios.agent;
import android.app.Instrumentation;
import android.os.Bundle;
import android.content.Context;
import org.json.*;
public final class ModelCheck extends Instrumentation{
 public void onCreate(Bundle b){super.onCreate(b);start();}
 public void onStart(){Bundle out=new Bundle();try{
 Context c=getTargetContext();JSONObject previous=AssistantConversation.state(c);
 if(java.util.Set.of("running","queued").contains(previous.optString("status")))throw new IllegalStateException("Foreground assistant busy");
 os.aios.runtime.CoreRuntimeClient core=new os.aios.runtime.CoreRuntimeClient(c);
 String project=core.call("workspace","project.create",new JSONObject().put("title","Project records acceptance (fictional)")).getJSONObject("data").getString("id");
 AssistantConversation.fresh(c);
 AssistantConversation.enqueue(c,"This is a fictional local acceptance fixture. Use aios_workspace_action to save actual project records in existing project "+project+". Use project.records.save, expected_revision 0, with stable record_keys job-A, job-B, cv-A, cv-B. record has type, title, content. The first two fictional JDs are Alpha Android developer and Beta QA tester. Candidate has Android and test automation experience. Save tailored resume drafts linked to the respective job revision using links. Do not send anything, schedule background work, or access outside sources. Finish after saving.");
 long end=android.os.SystemClock.elapsedRealtime()+240000;int count=0;boolean linked=false;
 while(android.os.SystemClock.elapsedRealtime()<end){Thread.sleep(3000);JSONObject p=new JSONObject().put("project_id",project);JSONArray rows=core.call("workspace","project.records.list",p).getJSONObject("data").getJSONArray("items");count=rows.length();
 if(count>=4){linked=true;for(String suffix:new String[]{"A","B"}){JSONObject resume=core.call("workspace","project.records.get",p.put("record_key","cv-"+suffix)).getJSONObject("data").getJSONObject("record");linked&=!resume.optString("content").isBlank()&&resume.getJSONArray("links").getJSONObject(0).getString("record_key").equals("job-"+suffix);}break;}
 String status=AssistantConversation.state(c).optString("status");if(java.util.Set.of("completed","failed","cancelled").contains(status))break;
 }
 out.putString("stream",(linked?"PASS":"INCOMPLETE")+" actual model created "+count+" records; verified both linked resume contents="+linked+"; assistant state="+AssistantConversation.state(c).optString("status")+"\n");finish(linked?-1:0,out);
 }catch(Throwable e){out.putString("stream","ERROR "+android.util.Log.getStackTraceString(e));finish(0,out);}}
}
