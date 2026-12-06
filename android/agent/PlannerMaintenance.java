package os.aios.agent;
import android.app.*;
import android.content.*;
import org.json.*;
import java.time.*;
import java.util.concurrent.atomic.AtomicBoolean;
import os.aios.runtime.CoreRuntimeClient;

/** Reuses the existing agent worker. No separate daemon or model polling loop. */
final class PlannerMaintenance {
    final AgentService service;final CoreRuntimeClient core;final AtomicBoolean running=new AtomicBoolean();volatile long next;
    android.database.ContentObserver observer;
    PlannerMaintenance(AgentService s){service=s;core=new CoreRuntimeClient(s);}
    final android.content.BroadcastReceiver changed=new android.content.BroadcastReceiver(){public void onReceive(Context c,Intent intent){next=0;}};
    void start(){service.registerReceiver(changed,new IntentFilter("os.aios.workspace.PLANNER_CHANGED"),"os.aios.permission.CORE_RUNTIME",null,Context.RECEIVER_EXPORTED);ensureObserver();}
    synchronized void ensureObserver(){if(observer!=null||service.checkSelfPermission("android.permission.READ_CALENDAR")!=0)return;observer=new android.database.ContentObserver(new android.os.Handler(android.os.Looper.getMainLooper())){public void onChange(boolean self){next=0;}};try{service.getContentResolver().registerContentObserver(android.provider.CalendarContract.CONTENT_URI,true,observer);}catch(SecurityException unavailable){observer=null;}}
    void close(){service.unregisterReceiver(changed);if(observer!=null)service.getContentResolver().unregisterContentObserver(observer);}
    void request(java.util.concurrent.Executor worker){long now=android.os.SystemClock.elapsedRealtime();ensureObserver();if(now<next||!Authorization.enabled(service)||!running.compareAndSet(false,true))return;next=now+15*60000;worker.execute(()->{try{refresh();}catch(Exception e){android.util.Log.w("AIOSPlanner","Maintenance deferred",e);}finally{running.set(false);}});}
    JSONObject call(String action,JSONObject p)throws Exception{return core.call("workspace",action,p).getJSONObject("data");}
    void refresh()throws Exception{
        try{call("planner.calendar.refresh",new JSONObject());}catch(Exception unavailable){android.util.Log.w("AIOSPlanner","Calendar refresh unavailable",unavailable);}if(!Authorization.enabled(service))return;
        JSONObject preferences=call("planner.settings.get",new JSONObject());
        if(preferences.optBoolean("auto_plan"))call("planner.arrange",new JSONObject());
        JSONObject day=call("planner.day",new JSONObject());JSONArray attention=day.optJSONArray("attention"),conflicts=day.optJSONArray("conflicts");
        JSONArray keys=new JSONArray();for(int i=0;attention!=null&&i<attention.length();i++){JSONObject t=attention.getJSONObject(i);keys.put(t.getString("id")+":"+t.optString("lifecycle")+":"+t.optString("execution_state")+":"+t.optLong("effective_due_at")+":"+t.optBoolean("blocked"));}
        JSONArray risks=day.optJSONArray("planning_risks");for(int i=0;risks!=null&&i<risks.length();i++){JSONObject risk=risks.getJSONObject(i);keys.put("risk:"+risk.optString("id")+":"+risk.optString("kind"));}
        String fingerprint=keys.toString()+":"+(conflicts==null?"[]":conflicts.toString());SharedPreferences saved=service.getSharedPreferences("planner-notices",0);
        NotificationManager nm=service.getSystemService(NotificationManager.class);if(keys.length()==0&&(conflicts==null||conflicts.length()==0)){nm.cancel("planner",51);saved.edit().remove("last").apply();return;}
        int hour=LocalTime.now().getHour();if(hour<8||hour>=22||fingerprint.equals(saved.getString("last",""))||!Authorization.enabled(service))return;
        nm.createNotificationChannel(new NotificationChannel("planner",service.getString(R.string.planner_notice_channel),NotificationManager.IMPORTANCE_DEFAULT));
        Intent open=new Intent(service,MainActivity.class).putExtra("workspace_tab","tasks");PendingIntent intent=PendingIntent.getActivity(service,51,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        nm.notify("planner",51,new Notification.Builder(service,"planner").setSmallIcon(android.R.drawable.ic_menu_today).setContentTitle(service.getString(R.string.planner_notice_title)).setContentText(service.getString(R.string.planner_notice_body)).setContentIntent(intent).setAutoCancel(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).build());saved.edit().putString("last",fingerprint).apply();
    }
}
