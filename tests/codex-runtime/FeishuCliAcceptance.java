package os.aios.codex;

import android.app.Instrumentation;
import android.os.Bundle;
import android.content.Intent;
import org.json.*;

/** Explicit installed acceptance; returns summaries, never tokens or calendar contents. */
public final class FeishuCliAcceptance extends Instrumentation {
 String phase; boolean candidate;
 public void onCreate(Bundle b){super.onCreate(b);phase=b.getString("phase","verify");candidate=b.getString("candidate","false").equals("true");start();}
 public void onStart(){Bundle out=new Bundle();try{
  getTargetContext().startForegroundService(new Intent(getTargetContext(),RuntimeService.class));
  long until=System.currentTimeMillis()+15000;while(RuntimeService.instance==null&&System.currentTimeMillis()<until)Thread.sleep(100);
  RuntimeService host=RuntimeService.instance;if(host==null)throw new IllegalStateException("runtime_unavailable");
  host.command(new JSONObject().put("op","start"));if(!host.activeTurns.isEmpty())throw new IllegalStateException("runtime_busy");
  if(phase.equals("switch")){
   JSONObject before=host.phoneMcp.call("apps.mcp.discover",new JSONObject());
   JSONObject removed=host.phoneMcp.call("apps.mcp.remove",new JSONObject().put("provider","feishu"));
   JSONObject after=host.phoneMcp.call("apps.mcp.discover",new JSONObject());
   if(!removed.optString("state").equals("succeeded"))throw new IllegalStateException("mcp_remove_failed");
   if(after.getJSONArray("providers").length()==0){
    host.cliPackages.call("remove",new JSONObject().put("id","feishu-mcp"));
    java.io.File wrapper=new java.io.File(host.child.workspace,"aios-feishu-mcp-wrapper.js");
    if(wrapper.exists()&&!wrapper.delete())throw new IllegalStateException("wrapper_remove_failed");
   }
   out.putString("result",new JSONObject().put("before",before).put("removed",removed).put("after",after).toString());
  }else{
   if(!java.util.Set.of("migrate","verify","refresh","login").contains(phase))throw new IllegalArgumentException("phase");
   String script=host.getFilesDir()+"/cli/feishu-cli-acceptance.cjs";
   JSONObject result=host.child.call("command/exec",new JSONObject()
    .put("command",new JSONArray().put("/system/bin/sh").put("-lc").put((candidate?"AIOS_LARK_CLI="+getContext().getApplicationInfo().nativeLibraryDir+"/libaios_lark_cli.so ":"")+"node "+script+" "+phase))
    .put("cwd",host.child.workspace.getAbsolutePath()).put("timeoutMs",180000).put("outputBytesCap",8192)
    .put("sandboxPolicy",new JSONObject().put("type","dangerFullAccess")),200);
   out.putString("result",result.toString());
  }
  finish(-1,out);
 }catch(Throwable e){out.putString("error",e.getClass().getSimpleName()+":"+e.getMessage());finish(0,out);}}
}
