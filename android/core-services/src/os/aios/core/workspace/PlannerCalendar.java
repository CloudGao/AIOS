package os.aios.core.workspace;
import android.content.ContentValues;
import org.json.*;
import java.time.*;
import java.util.*;
import os.aios.runtime.DeviceSearchClient;

/** Provider IO outside transactions. One pending journal per block prevents blind write replay. */
final class PlannerCalendar {
    final WorkspaceStore s; final DeviceSearchClient device;
    PlannerCalendar(WorkspaceStore store){s=store;device=new DeviceSearchClient(store.appContext());}
    JSONObject remote(String op,JSONObject p)throws Exception{return device.call("planner.calendar."+op,p);}
    JSONObject require(String id)throws Exception{return s.require(s.getReadableDatabase(),"planner_blocks",id);}
    void save(String id,ContentValues v){s.getWritableDatabase().update("planner_blocks",v,"id=?",new String[]{id});}
    static String fingerprint(JSONObject e)throws Exception{JSONObject v=new JSONObject();for(String k:new String[]{"_id","calendar_id","title","dtstart","dtend","eventTimezone","allDay","rrule","duration","deleted","description","eventLocation"})v.put(k,e.isNull(k)?"":e.optString(k));return v.toString();}
    JSONObject agenda(long from,long to)throws Exception{return agenda(from,to,ZoneId.systemDefault());}
    JSONObject agenda(long from,long to,ZoneId zone)throws Exception{
        if(from<0||to<=from||to-from>366L*86400000)throw new WorkspacePlanner(s,s.getReadableDatabase()).invalid();
        long queryFrom=Math.max(0,from-86400000),queryTo=to+86400000;
        boolean partial=queryTo-queryFrom>366L*86400000;if(partial){queryFrom=from;queryTo=to;}
        JSONArray all=new JSONArray();long begin=-1,event=0;
        for(int page=0;page<10;page++){
            JSONObject response=remote("instances",new JSONObject().put("begin_ms",queryFrom).put("end_ms",queryTo).put("limit",200).put("after_begin_ms",begin).put("after_event_id",event));
            if(!response.optString("state").equals("succeeded"))return response.put("items",all).put("partial",true);
            JSONArray batch=response.getJSONArray("data");
            for(int i=0;i<batch.length();i++){
                JSONObject e=new JSONObject(batch.getJSONObject(i).toString());long start=e.getLong("begin"),end=e.getLong("end");e.put("provider_begin",start).put("provider_end",end);
                if(e.optInt("allDay")!=0){start=Instant.ofEpochMilli(start).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli();end=Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli();e.put("begin",start).put("end",end);}
                if(start<to&&end>from)all.put(e);
            }
            if(batch.length()<200)break;JSONObject last=batch.getJSONObject(batch.length()-1);begin=last.getLong("begin");event=last.getLong("event_id");if(page==9)partial=true;
        }
        return new JSONObject().put("state","succeeded").put("items",all).put("partial",partial).put("checked_at",System.currentTimeMillis());
    }
    JSONObject call(String op,JSONObject p)throws Exception{
        if(op.equals("planner.calendar.agenda"))return agenda(p.getLong("from_ms"),p.getLong("to_ms"));
        if(op.equals("planner.calendar.calendars"))return remote("calendars",p);
        if(op.equals("planner.calendar.refresh")){
            JSONArray cursor=s.rows(s.getReadableDatabase(),"SELECT value FROM settings WHERE key='planner.refresh_cursor'");String after=cursor.length()==0?"":cursor.getJSONObject(0).getString("value");
            JSONArray blocks=s.rows(s.getReadableDatabase(),"SELECT * FROM planner_blocks WHERE event_id>0 AND id>? ORDER BY id LIMIT 20",after),results=new JSONArray();
            for(int i=0;i<blocks.length();i++){JSONObject b=blocks.getJSONObject(i);results.put(pull(b));}
            String next=blocks.length()==20?blocks.getJSONObject(19).getString("id"):"";
            s.getWritableDatabase().execSQL("INSERT OR REPLACE INTO settings VALUES('planner.refresh_cursor',?)",new Object[]{next});
            return new JSONObject().put("items",results).put("partial",blocks.length()==20);
        }
        if(op.equals("planner.day")){
            // Failure to query calendar is a visible incomplete day, never an empty/free day.
            JSONObject day=s.execute(s.getReadableDatabase(),"planner.today",p),calendar;
            try{calendar=agenda(day.getLong("from_ms"),day.getLong("to_ms"),ZoneId.of(day.getString("timezone")));}catch(Exception unavailable){calendar=new JSONObject().put("state","unavailable").put("partial",true).put("items",new JSONArray());}
            JSONArray unresolved=s.rows(s.getReadableDatabase(),"SELECT id FROM planner_blocks WHERE rrule<>'' AND sync_state<>'linked' LIMIT 1");
            if(unresolved.length()>0)calendar.put("partial",true).put("reason","local_recurrence_unpublished");
            day.put("calendar",calendar);return day.put("conflicts",conflicts(day,calendar));
        }
        if(op.equals("planner.arrange"))return arrange(p);
        JSONObject b=require(p.getString("id"));s.revision(b,p);
        if(op.equals("planner.calendar.pull"))return pull(b);
        if(op.equals("planner.calendar.detach")){
            if(Set.of("pending","unknown").contains(b.optString("sync_state")))throw new WorkspacePlanner(s,s.getReadableDatabase()).conflict();
            ContentValues v=new ContentValues();v.put("event_id",0);v.put("calendar_id",0);v.put("remote_snapshot","");v.put("sync_state","local");v.put("revision",b.getLong("revision")+1);save(b.getString("id"),v);return require(b.getString("id"));
        }
        if(op.equals("planner.calendar.resolve")){
            JSONObject response=remote("get",new JSONObject().put("id",p.getLong("event_id")));if(!response.optString("state").equals("succeeded"))return response;
            JSONObject event=response.getJSONObject("data");String resolution=p.getString("resolution");if(!Set.of("adopt_remote","keep_local").contains(resolution))throw new WorkspacePlanner(s,s.getReadableDatabase()).invalid();
            ContentValues v=new ContentValues();v.put("event_id",event.getLong("_id"));v.put("calendar_id",event.getLong("calendar_id"));v.put("remote_snapshot",resolution.equals("keep_local")?fingerprint(event):"");v.put("sync_state",resolution.equals("keep_local")?"dirty":"linked");v.put("revision",b.getLong("revision")+1);v.put("updated_at",System.currentTimeMillis());save(b.getString("id"),v);return resolution.equals("keep_local")?require(b.getString("id")):pull(require(b.getString("id")));
        }
        if(op.equals("planner.calendar.bind")){
            if(b.optLong("event_id")>0||Set.of("pending","unknown").contains(b.optString("sync_state")))throw new WorkspacePlanner(s,s.getReadableDatabase()).conflict();
            JSONObject result=remote("get",new JSONObject().put("id",p.getLong("event_id")));if(!result.optString("state").equals("succeeded"))return result;
            ContentValues v=new ContentValues();v.put("event_id",p.getLong("event_id"));v.put("remote_snapshot","");v.put("sync_state","linked");save(b.getString("id"),v);return pull(require(b.getString("id")));
        }
        if(!op.equals("planner.calendar.publish"))throw new WorkspacePlanner(s,s.getReadableDatabase()).invalid();
        if(Set.of("pending","unknown","conflict","deleted").contains(b.optString("sync_state")))throw new WorkspacePlanner(s,s.getReadableDatabase()).conflict();
        if(b.optLong("event_id")>0){JSONObject pulled=pull(b);if(!Set.of("linked","dirty").contains(pulled.optString("sync_state")))return pulled;b=pulled;}
        JSONObject task=s.require(s.getReadableDatabase(),"tasks",b.getString("task_id"));
        if(task.optString("executor").equals("ai")||task.optString("item_kind").equals("project"))throw new WorkspacePlanner(s,s.getReadableDatabase()).invalid();
        JSONObject request=new JSONObject().put("title",task.getString("title")).put("begin_ms",b.getLong("start_at")).put("end_ms",b.getLong("end_at")).put("timezone",b.getString("timezone")).put("all_day",b.getInt("all_day")!=0).put("rrule",p.optString("rrule",b.optString("rrule"))).put("calendar_id",p.optLong("calendar_id",b.optLong("calendar_id"))).put("description",task.optString("goal"));
        if(b.optLong("event_id")>0){
            JSONObject current=remote("get",new JSONObject().put("id",b.getLong("event_id")));if(!current.optString("state").equals("succeeded"))return current;
            JSONObject event=current.getJSONObject("data");if(!fingerprint(event).equals(b.optString("remote_snapshot")))return pull(b);
            request.put("id",b.getLong("event_id")).put("_planner_expected",event).put("_preserve_reminders",true).put("expected_begin_ms",event.getLong("dtstart")).put("description",event.optString("description")).put("location",event.optString("eventLocation"));
            JSONArray reminders=new JSONArray(),original=event.optJSONArray("reminders");for(int i=0;original!=null&&i<original.length();i++)reminders.put(original.getJSONObject(i).getInt("minutes"));request.put("reminder_minutes",reminders);
        }
        JSONObject valid=remote("validate",request);if(!valid.optString("state").equals("succeeded"))return valid;
        ContentValues pending=new ContentValues();pending.put("sync_state","pending");save(b.getString("id"),pending);
        try{
            JSONObject result=remote(b.optLong("event_id")>0?"update":"insert",request);
            if(!result.optString("state").equals("succeeded")){pending.put("sync_state",result.optString("state").equals("permission_required")?b.optString("sync_state"):"unknown");save(b.getString("id"),pending);return result;}
            JSONObject event=result.getJSONObject("data");ContentValues v=new ContentValues();v.put("event_id",event.getLong("_id"));v.put("calendar_id",event.getLong("calendar_id"));v.put("rrule",event.isNull("rrule")?"":event.optString("rrule"));v.put("remote_snapshot",fingerprint(event));v.put("sync_state","linked");v.put("revision",b.getLong("revision")+1);v.put("updated_at",System.currentTimeMillis());save(b.getString("id"),v);return require(b.getString("id"));
        }catch(Exception uncertain){pending.put("sync_state","unknown");save(b.getString("id"),pending);return require(b.getString("id"));}
    }
    JSONObject pull(JSONObject b)throws Exception{
        if(b.optLong("event_id")==0)return b;
        JSONObject response=remote("get",new JSONObject().put("id",b.getLong("event_id")));String state=response.optString("state");
        if(!state.equals("succeeded")){if(state.equals("missing")){ContentValues v=new ContentValues();v.put("sync_state","deleted");save(b.getString("id"),v);return require(b.getString("id"));}return response.put("block_id",b.getString("id"));}
        JSONObject e=response.getJSONObject("data");String fresh=fingerprint(e);if(fresh.equals(b.optString("remote_snapshot")))return b;
        ContentValues v=new ContentValues();
        if(Set.of("dirty","pending","unknown","conflict").contains(b.optString("sync_state"))){v.put("sync_state","conflict");save(b.getString("id"),v);return require(b.getString("id"));}
        long end=e.optLong("dtend",e.optLong("first_end_ms"));if(end<=e.getLong("dtstart"))return response.put("state","unsupported_duration");
        v.put("start_at",e.getLong("dtstart"));v.put("end_at",end);v.put("all_day",e.optInt("allDay"));v.put("timezone",e.optString("eventTimezone","UTC"));v.put("calendar_id",e.getLong("calendar_id"));v.put("rrule",e.isNull("rrule")?"":e.optString("rrule"));v.put("remote_snapshot",fresh);v.put("sync_state","linked");v.put("revision",b.getLong("revision")+1);v.put("updated_at",System.currentTimeMillis());save(b.getString("id"),v);return require(b.getString("id"));
    }
    JSONArray conflicts(JSONObject day,JSONObject calendar)throws Exception{
        JSONArray result=new JSONArray(),occupied=new JSONArray();JSONArray blocks=day.getJSONArray("blocks"),events=calendar.optJSONArray("items");
        for(int i=0;events!=null&&i<events.length();i++){JSONObject e=events.getJSONObject(i);if(e.optInt("availability")==1||e.optInt("eventStatus")==2||e.optInt("selfAttendeeStatus")==2||e.optInt("visible",1)==0)continue;occupied.put(new JSONObject().put("id","event:"+e.getString("event_id")).put("start",e.getLong("begin")).put("end",e.getLong("end")).put("event_id",e.getLong("event_id")));}
        for(int i=0;i<blocks.length();i++){JSONObject b=blocks.getJSONObject(i);if(b.optString("executor").equals("ai")||b.optString("status").equals("done")||!b.optString("lifecycle").equals("active"))continue;
            if(!b.optString("sync_state").equals("deleted"))occupied.put(new JSONObject().put("id",b.getString("id")).put("start",b.optLong("display_start_at",b.getLong("start_at"))).put("end",b.optLong("display_end_at",b.getLong("end_at"))).put("event_id",b.optLong("event_id")));
            if(Set.of("conflict","unknown","pending","deleted").contains(b.optString("sync_state")))result.put(new JSONObject().put("kind","calendar_sync").put("id",b.getString("id")));
        }
        long buffer=new WorkspacePlanner(s,s.getReadableDatabase()).settings().getLong("buffer_minutes")*60000;
        for(int i=0;i<occupied.length();i++)for(int j=i+1;j<occupied.length();j++){
            JSONObject a=occupied.getJSONObject(i),b=occupied.getJSONObject(j);if(a.optLong("event_id")>0&&a.optLong("event_id")==b.optLong("event_id"))continue;
            if(a.getLong("start")<b.getLong("end")+buffer&&b.getLong("start")<a.getLong("end")+buffer)result.put(new JSONObject().put("kind",a.getLong("start")<b.getLong("end")&&b.getLong("start")<a.getLong("end")?"overlap":"buffer").put("first",a.getString("id")).put("second",b.getString("id")));
            if(result.length()>=100)return result;
        }return result;
    }
    JSONObject arrange(JSONObject p)throws Exception{
        WorkspacePlanner planner=new WorkspacePlanner(s,s.getReadableDatabase());JSONObject prefs=planner.settings();
        if(!prefs.getBoolean("auto_plan"))return new JSONObject().put("state","disabled");
        JSONObject day=call("planner.day",p),calendar=day.getJSONObject("calendar");if(!calendar.optString("state").equals("succeeded")||calendar.optBoolean("partial")||day.optBoolean("partial"))return new JSONObject().put("state","incomplete_calendar");
        ZoneId zone=ZoneId.of(day.getString("timezone"));LocalDate date=LocalDate.parse(day.getString("date"));long from=date.atTime(prefs.getInt("start_hour"),0).atZone(zone).toInstant().toEpochMilli(),until=(prefs.getInt("end_hour")==24?date.plusDays(1).atStartOfDay(zone):date.atTime(prefs.getInt("end_hour"),0).atZone(zone)).toInstant().toEpochMilli();from=Math.max(from,System.currentTimeMillis());
        List<long[]> busy=new ArrayList<>();Set<String> assigned=new HashSet<>();JSONArray blocks=day.getJSONArray("blocks"),events=calendar.getJSONArray("items");long buffer=prefs.getLong("buffer_minutes")*60000;
        for(int i=0;i<blocks.length();i++){JSONObject b=blocks.getJSONObject(i);assigned.add(b.getString("task_id"));if(!b.optString("executor").equals("ai"))busy.add(new long[]{b.optLong("display_start_at",b.getLong("start_at"))-buffer,b.optLong("display_end_at",b.getLong("end_at"))+buffer});}
        for(int i=0;i<events.length();i++){JSONObject e=events.getJSONObject(i);if(e.optInt("availability")==1||e.optInt("eventStatus")==2||e.optInt("selfAttendeeStatus")==2||e.optInt("visible",1)==0)continue;busy.add(new long[]{e.getLong("begin")-buffer,e.getLong("end")+buffer});}
        JSONArray candidates=s.rows(s.getReadableDatabase(),"SELECT * FROM tasks WHERE item_kind='task' AND executor IN ('user','shared') AND lifecycle='active' AND status IN ('todo','doing') ORDER BY priority DESC,CASE WHEN due_at>0 THEN due_at ELSE 9223372036854775807 END,due_date,id LIMIT 200"),scheduled=new JSONArray(),risks=new JSONArray();
        s.getWritableDatabase().beginTransaction();try{
            for(int i=0;i<candidates.length();i++){JSONObject t=candidates.getJSONObject(i);String id=t.getString("id");if(assigned.contains(id)||planner.blocked(id,new HashSet<>())||s.rows(s.getReadableDatabase(),"SELECT id FROM planner_blocks WHERE task_id=? AND end_at>? LIMIT 1",id,Long.toString(day.getLong("from_ms"))).length()>0)continue;
                if(!t.optString("start_date").isEmpty()&&LocalDate.parse(t.getString("start_date")).isAfter(date))continue;
                long duration=t.optLong("estimate_minutes")*60000;if(duration==0){risks.put(new JSONObject().put("id",id).put("title",t.optString("title")).put("kind","estimate_required"));continue;}
                long deadline=planner.due(t,zone),end=deadline>0?Math.min(until,deadline):until,start=from;busy.sort(Comparator.comparingLong(a->a[0]));for(long[] interval:busy){if(start+duration<=interval[0])break;if(start<interval[1]&&start+duration>interval[0])start=interval[1];}
                if(start+duration>end){risks.put(new JSONObject().put("id",id).put("title",t.optString("title")).put("kind","insufficient_time"));continue;}
                JSONObject b=planner.block(new JSONObject().put("task_id",id).put("start_at",start).put("end_at",start+duration).put("timezone",zone.getId()).put("origin","ai"));scheduled.put(b);busy.add(new long[]{start-buffer,start+duration+buffer});
            }
            String resultKey="planner.result:"+date.toString();JSONArray prior=s.rows(s.getReadableDatabase(),"SELECT value FROM settings WHERE key=?",resultKey);
            if(prior.length()==0||!prior.getJSONObject(0).getString("value").equals(risks.toString()))s.getWritableDatabase().execSQL("INSERT OR REPLACE INTO settings VALUES(?,?)",new Object[]{resultKey,risks.toString()});
            s.getWritableDatabase().execSQL("DELETE FROM settings WHERE key LIKE 'planner.result:%' AND key<?",new Object[]{"planner.result:"+LocalDate.now().minusDays(30)});
            s.getWritableDatabase().setTransactionSuccessful();
        }finally{s.getWritableDatabase().endTransaction();}
        return new JSONObject().put("state","succeeded").put("scheduled",scheduled).put("risks",risks);
    }
}
