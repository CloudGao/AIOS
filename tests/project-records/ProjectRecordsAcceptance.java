package os.aios.core.workspace;
import android.app.Instrumentation;
import android.os.Bundle;
import org.json.*;
public final class ProjectRecordsAcceptance extends Instrumentation{
 WorkspaceStore store;String project;
 JSONObject arg(Object... a)throws Exception{JSONObject v=new JSONObject();for(int i=0;i<a.length;i+=2)v.put((String)a[i],a[i+1]);return v;}
 JSONObject call(String op,JSONObject p)throws Exception{return store.call(op,p).getJSONObject("data");}
 JSONObject save(String key,int rev,JSONObject body)throws Exception{return call("project.records.save",arg("project_id",project,"record_key",key,"expected_revision",rev,"record",body));}
 void check(boolean yes)throws Exception{if(!yes)throw new AssertionError();}
 public void onCreate(Bundle b){super.onCreate(b);start();}
 public void onStart(){Bundle out=new Bundle();String name="project-records-"+java.util.UUID.randomUUID()+".db";
 try{store=new WorkspaceStore(getTargetContext(),name);
 project=call("project.create",arg("title","Job search fixture")).getString("id");
 for(String key:new String[]{"A","B"}){
 JSONObject jd=arg("title",key,"type","job","source","fixture:"+key,"stage","evaluating","content","JD "+key);
 check(save(key,0,jd).getInt("revision")==1);check(save(key,0,jd).getInt("revision")==1);
 save("cv"+key,0,arg("type","resume","title","Resume "+key,"content","Draft "+key,"links",new JSONArray().put(arg("record_key",key,"revision",1))));
 }
 JSONObject task=call("task.create",arg("title","Interview","project_id",project));
 JSONObject interview=arg("title","Round one","type","interview","task_id",task.getString("id"),"links",new JSONArray().put(arg("record_key","cvA","revision",1)),"time","09:00");
 save("interview",0,interview);interview.put("time","10:00");check(save("interview",1,interview).getInt("revision")==2);
 check(call("project.records.get",arg("project_id",project,"record_key","interview","revision",1)).getJSONObject("record").getString("time").equals("09:00"));
 check(call("project.records.list",arg("project_id",project,"query","Resume")).getJSONArray("items").length()==2);
 boolean rejected=false;try{save("interview",0,interview.put("time","11:00"));}catch(Exception conflict){rejected=true;}check(rejected);
 String original=project;project=call("project.create",arg("title","Other project")).getString("id");
 rejected=false;try{save("foreign",0,arg("type","draft","title","Invalid reference","links",new JSONArray().put(arg("record_key","cvA","revision",1))));}catch(Exception conflict){rejected=true;}check(rejected);project=original;
 store.close();store=new WorkspaceStore(getTargetContext(),name);check(call("project.records.list",arg("project_id",project)).getJSONArray("items").length()==5);
 check(call("project.records.get",arg("project_id",project,"record_key","interview")).getJSONObject("record").getString("time").equals("10:00"));
 out.putString("stream","PASS two jobs, deduplication, two resumes, linked interview, reschedule, historical snapshot, search, stale write, cross-project isolation, reopen\n");finish(-1,out);
 }catch(Throwable e){out.putString("stream","FAIL "+android.util.Log.getStackTraceString(e));finish(0,out);}finally{if(store!=null)store.close();getTargetContext().deleteDatabase(name);}}
}
