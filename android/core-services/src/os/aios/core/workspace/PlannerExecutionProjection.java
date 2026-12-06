package os.aios.core.workspace;
import org.json.*;
import os.aios.core.automation.AutomationService;
/** Called only by the Agent host after scheduler transactions have committed. */
public final class PlannerExecutionProjection {
    public static JSONObject reconcile(WorkspaceStore workspace,AutomationService automation)throws Exception{
        JSONArray rules=automation.call("followup.list",new JSONObject()).getJSONArray("items");int updated=0;
        for(int i=0;i<rules.length();i++){JSONObject r=rules.getJSONObject(i),f=r.optJSONObject("followup");if(f==null||!f.has("workspace_task_id"))continue;
            // Rule is a detached committed snapshot. Never nest the two SQLite transactions.
            JSONObject receipt=new JSONObject(f.toString()).put("_observed_at",r.getLong("projection_at"));if(!r.optString("active_execution").isEmpty())receipt.put("state",r.getString("active_execution"));
            try{workspace.plannerReceipt(f.getString("workspace_task_id"),r.getString("id"),receipt,r.getString("id")+":"+r.getLong("revision")+":"+receipt.optString("state")+":"+f.optLong("next_check_at")+":"+f.optLong("last_result_at"));updated++;}catch(IllegalArgumentException missing){android.util.Log.w("AIOSPlanner","Task removed before projection");}
        }return new JSONObject().put("linked_items",updated);
    }
}
