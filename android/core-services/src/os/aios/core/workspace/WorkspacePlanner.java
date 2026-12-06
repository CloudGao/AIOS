package os.aios.core.workspace;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import java.time.*;
import java.util.*;

/** Local planning state; external calendar calls and model execution never run in this transaction. */
final class WorkspacePlanner {
    final WorkspaceStore s; final SQLiteDatabase db;
    static final String[] TEXT={"goal","completion","progress","next_step","waiting_for","review_summary","authorization_scope","source_thread","source_turn","result_ref"};
    WorkspacePlanner(WorkspaceStore store,SQLiteDatabase database){s=store;db=database;}
    static void migrate(SQLiteDatabase db){
        Set<String> existing=new HashSet<>();try(android.database.Cursor columns=db.rawQuery("PRAGMA table_info(tasks)",null)){while(columns.moveToNext())existing.add(columns.getString(columns.getColumnIndexOrThrow("name")));}
        for(String definition:new String[]{"item_kind TEXT NOT NULL DEFAULT 'task'","project_id TEXT REFERENCES tasks(id) ON DELETE SET NULL","category TEXT NOT NULL DEFAULT 'life'","executor TEXT NOT NULL DEFAULT 'user'","tags TEXT NOT NULL DEFAULT '[]'","lifecycle TEXT NOT NULL DEFAULT 'active'","priority INTEGER NOT NULL DEFAULT 2","estimate_minutes INTEGER NOT NULL DEFAULT 0","due_at INTEGER NOT NULL DEFAULT 0","review_at INTEGER NOT NULL DEFAULT 0","review_interval_days INTEGER NOT NULL DEFAULT 7","last_review_at INTEGER NOT NULL DEFAULT 0","followup_id TEXT NOT NULL DEFAULT ''","execution_state TEXT NOT NULL DEFAULT ''","execution_question TEXT NOT NULL DEFAULT ''","next_check_at INTEGER NOT NULL DEFAULT 0","execution_receipt TEXT NOT NULL DEFAULT ''","execution_updated_at INTEGER NOT NULL DEFAULT 0","timezone TEXT NOT NULL DEFAULT ''"})if(!existing.contains(definition.substring(0,definition.indexOf(' '))))db.execSQL("ALTER TABLE tasks ADD COLUMN "+definition);
        for(String key:TEXT)if(!existing.contains(key))db.execSQL("ALTER TABLE tasks ADD COLUMN "+key+" TEXT NOT NULL DEFAULT ''");
        db.execSQL("CREATE INDEX IF NOT EXISTS planner_projects ON tasks(project_id,item_kind,lifecycle)");
        db.execSQL("CREATE INDEX IF NOT EXISTS planner_reviews ON tasks(review_at,lifecycle)");
        db.execSQL("CREATE TABLE IF NOT EXISTS planner_dependencies(item_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE, prerequisite_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE, PRIMARY KEY(item_id,prerequisite_id), CHECK(item_id<>prerequisite_id))");
        db.execSQL("CREATE TABLE IF NOT EXISTS planner_blocks(id TEXT PRIMARY KEY,task_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,start_at INTEGER NOT NULL,end_at INTEGER NOT NULL,timezone TEXT NOT NULL,all_day INTEGER NOT NULL DEFAULT 0,fixed INTEGER NOT NULL DEFAULT 0,origin TEXT NOT NULL DEFAULT 'user',event_id INTEGER NOT NULL DEFAULT 0,calendar_id INTEGER NOT NULL DEFAULT 0,rrule TEXT NOT NULL DEFAULT '',sync_state TEXT NOT NULL DEFAULT 'local',remote_snapshot TEXT NOT NULL DEFAULT '',revision INTEGER NOT NULL DEFAULT 1,created_at INTEGER NOT NULL,updated_at INTEGER NOT NULL,CHECK(end_at>start_at))");
        db.execSQL("CREATE INDEX IF NOT EXISTS planner_blocks_time ON planner_blocks(start_at,end_at)");
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS planner_event ON planner_blocks(event_id) WHERE event_id>0");
        db.execSQL("CREATE TABLE IF NOT EXISTS planner_changes(id TEXT PRIMARY KEY,item_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,kind TEXT NOT NULL,body TEXT NOT NULL,created_at INTEGER NOT NULL)");
    }
    IllegalArgumentException invalid(){return new IllegalArgumentException(s.appContext().getString(os.aios.core.R.string.planner_invalid));}
    IllegalStateException conflict(){return new IllegalStateException(s.appContext().getString(os.aios.core.R.string.planner_conflict));}
    JSONArray rows(String sql,String...args)throws Exception{return s.rows(db,sql,args);}
    JSONObject item(String id)throws Exception{return s.require(db,"tasks",id);}
    String choice(JSONObject p,String key,String fallback,String...choices)throws Exception{String v=p.optString(key,fallback);if(!Arrays.asList(choices).contains(v))throw invalid();return v;}
    void fields(JSONObject p,ContentValues v,JSONObject old)throws Exception{
        for(String key:TEXT)if(p.has(key))v.put(key,WorkspaceStore.text(p,key,4000,true));
        for(String key:new String[]{"due_at","review_at"})if(p.has(key)){long n=p.getLong(key);if(n<0)throw invalid();v.put(key,n);}
        if(p.has("category"))v.put("category",choice(p,"category","life","work","life","study"));
        if(p.has("executor"))v.put("executor",choice(p,"executor","user","user","ai","shared"));
        if(p.has("lifecycle"))v.put("lifecycle",choice(p,"lifecycle","active","active","waiting","needs_user","paused","cancelled"));
        if(p.has("item_kind")){String kind=choice(p,"item_kind","task","task","project");if(old.length()>0&&!kind.equals(old.optString("item_kind")))throw invalid();v.put("item_kind",kind);}
        for(String key:new String[]{"priority","estimate_minutes","review_interval_days"})if(p.has(key)){int n=p.getInt(key);if(n<0||n>(key.equals("priority")?4:key.equals("review_interval_days")?366:10080))throw invalid();v.put(key,n);}
        if(p.has("timezone")){String zone=p.getString("timezone");if(!zone.isEmpty())ZoneId.of(zone);v.put("timezone",zone);}
        if(p.has("tags")){JSONArray input=p.getJSONArray("tags"),out=new JSONArray();Set<String> seen=new HashSet<>();if(input.length()>100)throw invalid();for(int i=0;i<input.length();i++){String tag=input.getString(i).trim();if(tag.isEmpty()||tag.length()>100)throw invalid();if(seen.add(tag))out.put(tag);}v.put("tags",out.toString());}
        if(p.has("project_id")){String id=WorkspaceStore.nullable(p,"project_id");if(id!=null){JSONObject project=item(id);if(!project.optString("item_kind").equals("project")||id.equals(old.optString("id")))throw invalid();if("project".equals(p.optString("item_kind",old.optString("item_kind"))))throw invalid();}v.put("project_id",id);}
    }
    void audit(String id,String kind,JSONObject detail)throws Exception{ContentValues v=s.base(WorkspaceStore.id());v.put("item_id",id);v.put("kind",kind);v.put("body",detail.toString());db.insertOrThrow("planner_changes",null,v);}
    JSONObject decorate(JSONObject row)throws Exception{
        row.put("tags",new JSONArray(row.optString("tags","[]")));
        String id=row.getString("id");row.put("dependencies",rows("SELECT t.id,t.title,t.status,t.lifecycle,t.due_date,t.due_at FROM planner_dependencies d JOIN tasks t ON t.id=d.prerequisite_id WHERE d.item_id=?",id));
        row.put("blocked",blocked(id,new HashSet<>()));
        row.put("blocks",rows("SELECT * FROM planner_blocks WHERE task_id=? ORDER BY start_at,id",id));return row;
    }
    boolean blocked(String id,Set<String> visited)throws Exception{
        if(!visited.add(id))return true;JSONObject current=item(id);String project=current.optString("project_id");
        if(!project.isEmpty()&&!project.equals("null")){JSONObject parent=item(project);if(!parent.optString("lifecycle").equals("active")||parent.optString("status").equals("done")||blocked(project,new HashSet<>(visited)))return true;}
        JSONArray deps=rows("SELECT t.id,t.status,t.lifecycle FROM planner_dependencies d JOIN tasks t ON t.id=d.prerequisite_id WHERE d.item_id=?",id);
        for(int i=0;i<deps.length();i++)if(!deps.getJSONObject(i).optString("status").equals("done")||deps.getJSONObject(i).optString("lifecycle").equals("cancelled"))return true;
        return !current.optString("waiting_for").isBlank();
    }
    boolean reaches(String from,String to)throws Exception{
        return rows("WITH RECURSIVE reach(id) AS (SELECT ? UNION SELECT d.prerequisite_id FROM planner_dependencies d JOIN reach r ON d.item_id=r.id UNION SELECT t.project_id FROM tasks t JOIN reach r ON t.id=r.id WHERE t.project_id IS NOT NULL) SELECT id FROM reach WHERE id=? LIMIT 1",from,to).length()>0;
    }
    JSONObject list(JSONObject p,boolean projects)throws Exception{
        JSONArray out=new JSONArray();int limit=Math.min(200,Math.max(1,p.optInt("limit",100))),offset=p.optInt("offset",0);if(offset<0)throw invalid();
        List<String> args=new ArrayList<>();String where="item_kind=?";args.add(projects?"project":"task");
        for(String key:new String[]{"category","executor","project_id"})if(p.has(key)){where+=" AND "+key+"=?";args.add(p.getString(key));}
        if(p.has("tag")){where+=" AND EXISTS(SELECT 1 FROM json_each(tasks.tags) WHERE value=?)";args.add(p.getString("tag"));}
        if(!p.optBoolean("include_closed")){where+=" AND status<>'done' AND lifecycle<>'cancelled'";}
        args.add(Integer.toString(limit+1));args.add(Integer.toString(offset));JSONArray all=rows("SELECT * FROM tasks WHERE "+where+" ORDER BY priority DESC,updated_at DESC,id LIMIT ? OFFSET ?",args.toArray(new String[0]));
        for(int i=0;i<Math.min(limit,all.length());i++)out.put(decorate(all.getJSONObject(i)));
        return new JSONObject().put("items",out).put("has_more",all.length()>limit);
    }
    static void migrateRecords(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS project_records(project_id TEXT NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,record_key TEXT NOT NULL,revision INTEGER NOT NULL,snapshot TEXT NOT NULL,PRIMARY KEY(project_id,record_key,revision))");
    }
    JSONObject record(String op, JSONObject p) throws Exception {
        String project=p.getString("project_id");
        if(!"project".equals(item(project).optString("item_kind"))) throw invalid();
        String key=p.optString("record_key");
        if(op.equals("project.records.list")){
            JSONArray result=new JSONArray();
            JSONArray data=rows("SELECT record_key,revision,json_extract(snapshot,'$.record.title') AS title FROM project_records r WHERE project_id=? AND revision=(SELECT MAX(revision) FROM project_records v WHERE v.project_id=r.project_id AND v.record_key=r.record_key) AND instr(lower(json_extract(snapshot,'$.record.title') || ' ' || json_extract(snapshot,'$.record.type') || ' ' || coalesce(json_extract(snapshot,'$.record.stage'),'')),lower(?))>0 ORDER BY record_key LIMIT 51 OFFSET ?", project,p.optString("query"),Integer.toString(Math.max(0,p.optInt("offset"))));
            for(int i=0;i<Math.min(50,data.length());i++) result.put(new JSONObject().put("record_key",data.getJSONObject(i).getString("record_key")).put("revision",data.getJSONObject(i).getInt("revision")).put("record",new JSONObject().put("title",data.getJSONObject(i).getString("title"))));
            return new JSONObject().put("items",result).put("has_more",data.length()>50);
        }
        if(key.isBlank()||key.length()>200) throw invalid();
        JSONArray current=rows("SELECT revision,snapshot FROM project_records WHERE project_id=? AND record_key=? ORDER BY revision DESC LIMIT 1",project,key);
        int revision=current.length()==0?0:current.getJSONObject(0).getInt("revision");
        if(op.equals("project.records.get")){
            JSONArray found=rows("SELECT snapshot FROM project_records WHERE project_id=? AND record_key=? AND revision=?",project,key,Integer.toString(p.optInt("revision",revision)));
            if(found.length()==0) throw invalid();
            return new JSONObject(found.getJSONObject(0).getString("snapshot"));
        }
        if(!op.equals("project.records.save")) throw invalid();
        JSONObject body=p.getJSONObject("record");
        if(body.getString("title").length()>300||body.getString("title").isBlank()||body.getString("type").isBlank()||body.toString().length()>48000) throw invalid();
        if(current.length()>0){
            JSONObject previous=new JSONObject(current.getJSONObject(0).getString("snapshot"));
            if(previous.getJSONObject("record").toString().equals(body.toString())) return previous;
        }
        if(revision!=p.getInt("expected_revision")) throw conflict();
        JSONArray links=body.optJSONArray("links");
        for(int i=0;links!=null&&i<links.length();i++){
            JSONObject link=links.getJSONObject(i);
            if(rows("SELECT 1 FROM project_records WHERE project_id=? AND record_key=? AND revision=?",project,link.getString("record_key"),Integer.toString(link.getInt("revision"))).length()==0) throw invalid();
        }
        if(body.has("task_id")&&!project.equals(item(body.getString("task_id")).optString("project_id"))) throw invalid();
        JSONObject snapshot=new JSONObject().put("record_key",key).put("project_id",project).put("revision",revision+1).put("updated_at",System.currentTimeMillis()).put("record",body);
        db.execSQL("INSERT INTO project_records VALUES(?,?,?,?)",new Object[]{project,key,revision+1,snapshot.toString()});
        audit(project,"record",new JSONObject().put("record_key",key).put("revision",revision+1));
        return snapshot;
    }
    JSONObject call(String op,JSONObject p)throws Exception{
        String id=p.optString("id");
        switch(op){
        case "project.records.get": case "project.records.list": case "project.records.save": return record(op,p);
        case "project.list":return list(p,true);
        case "planner.list":return list(p,false);
        case "project.get":{JSONObject t=item(id);if(!t.optString("item_kind").equals("project"))throw invalid();return decorate(t).put("tasks",list(new JSONObject().put("project_id",id).put("include_closed",true),false));}
        case "project.create":return s.execute(db,"task.create",new JSONObject(p.toString()).put("item_kind","project"));
        case "project.update":{if(!item(id).optString("item_kind").equals("project"))throw invalid();return s.execute(db,"task.update",p);}
        case "dependency.link":case "dependency.unlink":{
            JSONObject t=item(id);s.revision(t,p);String prior=p.getString("prerequisite_id");item(prior);
            if(op.endsWith("link")&&!op.endsWith("unlink")){if(id.equals(prior)||reaches(prior,id))throw invalid();db.execSQL("INSERT OR IGNORE INTO planner_dependencies VALUES(?,?)",new Object[]{id,prior});}
            else db.delete("planner_dependencies","item_id=? AND prerequisite_id=?",new String[]{id,prior});
            s.touch(db,"tasks",id);audit(id,op,p);return decorate(item(id));
        }
        case "schedule.list":return new JSONObject().put("items",rows("SELECT * FROM planner_blocks WHERE end_at>? AND start_at<? ORDER BY start_at,id",Long.toString(p.getLong("from_ms")),Long.toString(p.getLong("to_ms"))));
        case "schedule.upsert":return block(p);
        case "schedule.delete":{JSONObject b=s.require(db,"planner_blocks",id);s.revision(b,p);if(b.optLong("event_id")>0)throw invalid();db.delete("planner_blocks","id=?",new String[]{id});audit(b.getString("task_id"),op,p);return new JSONObject().put("deleted",id);}
        case "planner.today":return today(p);
        case "planner.context":return context();
        case "planner.history":{item(id);int offset=p.optInt("offset",0);if(offset<0)throw invalid();JSONArray history=rows("SELECT * FROM planner_changes WHERE item_id=? ORDER BY created_at DESC,id LIMIT 51 OFFSET ?",id,Integer.toString(offset));boolean more=history.length()>50;if(more)history.remove(50);return new JSONObject().put("items",history).put("has_more",more);}
        case "planner.settings.get":return settings();
        case "planner.settings.set":{
            JSONObject old=settings();if(old.getLong("revision")!=p.getLong("expected_revision"))throw conflict();
            int start=p.optInt("start_hour",old.getInt("start_hour")),end=p.optInt("end_hour",old.getInt("end_hour")),buffer=p.optInt("buffer_minutes",old.getInt("buffer_minutes"));if(start<0||end>24||end<=start||buffer<0||buffer>120)throw invalid();
            JSONObject value=new JSONObject().put("start_hour",start).put("end_hour",end).put("buffer_minutes",buffer).put("auto_plan",p.optBoolean("auto_plan",old.getBoolean("auto_plan"))).put("revision",old.getLong("revision")+1);
            db.execSQL("INSERT OR REPLACE INTO settings VALUES('planner',?)",new Object[]{value.toString()});return value;
        }
        case "review.record":{
            JSONObject t=item(id);s.revision(t,p);long next=p.getLong("review_at");if(next<WorkspaceStore.now()&&next!=0)throw invalid();String summary=WorkspaceStore.text(p,"summary",4000,false);
            db.execSQL("UPDATE tasks SET review_summary=?,last_review_at=?,review_at=? WHERE id=?",new Object[]{summary,WorkspaceStore.now(),next,id});s.touch(db,"tasks",id);WorkspaceDream.history(s,db,t,item(id),new JSONObject());audit(id,op,p);return decorate(item(id));
        }
        default:throw invalid();
        }
    }
    JSONObject settings()throws Exception{JSONArray a=rows("SELECT value FROM settings WHERE key='planner'");return a.length()>0?new JSONObject(a.getJSONObject(0).getString("value")):new JSONObject().put("revision",1).put("start_hour",9).put("end_hour",18).put("buffer_minutes",15).put("auto_plan",false);}
    JSONObject block(JSONObject p)throws Exception{
        String id=p.optString("id",WorkspaceStore.id());if(!id.matches("[A-Za-z0-9_.:-]{1,100}"))throw invalid();JSONArray existing=rows("SELECT * FROM planner_blocks WHERE id=?",id);JSONObject old=existing.length()==0?null:existing.getJSONObject(0);if(old!=null){if(!p.has("expected_revision")){boolean same=true;for(String key:new String[]{"task_id","start_at","end_at","timezone","rrule"})if(!p.optString(key,old.optString(key)).equals(old.optString(key)))same=false;if(p.optBoolean("all_day")!=(old.optInt("all_day")!=0)||p.optBoolean("fixed")!=(old.optInt("fixed")!=0)||!p.optString("origin","user").equals(old.optString("origin")))same=false;if(same)return old;throw conflict();}s.revision(old,p);}
        String task=p.getString("task_id");JSONObject t=item(task);if(old!=null&&!task.equals(old.getString("task_id")))throw invalid();
        long start=p.getLong("start_at"),end=p.getLong("end_at");if(start<0||end<=start||end-start>366L*86400000)throw invalid();
        String zone=p.optString("timezone",ZoneId.systemDefault().getId());ZoneId.of(zone);boolean all=p.optBoolean("all_day");if(all&&(start%86400000!=0||end%86400000!=0))throw invalid();
        String origin=choice(p,"origin","user","user","ai");
        if(origin.equals("ai")&&(p.optBoolean("fixed")||old!=null&&(old.optInt("fixed")!=0||old.optString("origin").equals("user"))))throw conflict();
        if(origin.equals("ai")&&(!settings().getBoolean("auto_plan")||blocked(task,new HashSet<>())||!t.optString("lifecycle").equals("active")||t.optString("status").equals("done")))throw conflict();
        ContentValues v=new ContentValues();v.put("task_id",task);v.put("start_at",start);v.put("end_at",end);v.put("timezone",all?"UTC":zone);v.put("all_day",all?1:0);v.put("fixed",p.optBoolean("fixed")?1:0);v.put("origin",origin);if(p.has("rrule")){String rule=p.getString("rrule");if(!rule.isEmpty()&&!rule.matches("FREQ=(DAILY|WEEKLY|MONTHLY|YEARLY)(;INTERVAL=[1-9][0-9]{0,2})?"))throw invalid();v.put("rrule",rule);}v.put("updated_at",WorkspaceStore.now());
        if(old==null){v.put("id",id);v.put("created_at",WorkspaceStore.now());db.insertOrThrow("planner_blocks",null,v);}else{if(Set.of("pending","unknown","conflict","deleted").contains(old.optString("sync_state")))throw conflict();v.put("revision",old.getLong("revision")+1);if(old.optLong("event_id")>0)v.put("sync_state","dirty");db.update("planner_blocks",v,"id=?",new String[]{id});}
        audit(task,"schedule.upsert",p);return s.require(db,"planner_blocks",id);
    }
    long due(JSONObject t,ZoneId zone){long at=t.optLong("due_at");if(at>0)return at;String d=t.optString("due_date");if(!t.optString("timezone").isEmpty())zone=ZoneId.of(t.optString("timezone"));return d.isEmpty()?0:LocalDate.parse(d).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();}
    JSONObject today(JSONObject p)throws Exception{
        ZoneId zone=ZoneId.of(p.optString("timezone",ZoneId.systemDefault().getId()));LocalDate day=LocalDate.parse(p.optString("date",LocalDate.now(zone).toString()));long begin=day.atStartOfDay(zone).toInstant().toEpochMilli(),end=day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        JSONArray mine=new JSONArray(),ai=new JSONArray(),attention=new JSONArray(),deadlines=new JSONArray(),projects=new JSONArray(),unscheduled=new JSONArray();
        JSONArray all=rows("SELECT * FROM tasks WHERE status<>'done' AND lifecycle<>'cancelled' ORDER BY priority DESC,due_at,id LIMIT 501");
        JSONArray blocks=rows("SELECT b.*,t.title,t.executor,t.lifecycle,t.status FROM planner_blocks b JOIN tasks t ON t.id=b.task_id WHERE (b.all_day=0 AND b.end_at>? AND b.start_at<?) OR (b.all_day=1 AND b.end_at>? AND b.start_at<?) ORDER BY b.start_at,b.id",Long.toString(begin),Long.toString(end),Long.toString(day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()),Long.toString(day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()));
        Set<String> scheduled=new HashSet<>();for(int i=0;i<blocks.length();i++){JSONObject b=blocks.getJSONObject(i);scheduled.add(b.getString("task_id"));for(String field:new String[]{"start_at","end_at"})b.put("display_"+field,b.optInt("all_day")==0?b.getLong(field):Instant.ofEpochMilli(b.getLong(field)).atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli());}
        for(int i=0;i<Math.min(500,all.length());i++){JSONObject t=decorate(all.getJSONObject(i));String id=t.getString("id");long due=due(t,zone);t.put("effective_due_at",due);
            if(t.optString("item_kind").equals("project")){projects.put(t);continue;}
            if(t.optString("lifecycle").equals("needs_user")||Set.of("needs_user","attention","outcome_unknown").contains(t.optString("execution_state"))||due>0&&due<=end||t.optBoolean("blocked")&&scheduled.contains(id))attention.put(t);
            if(due>0&&due<=end)deadlines.put(t);
            if(t.optString("executor").equals("ai")){ai.put(t);continue;}
            if(scheduled.contains(id)||due>0&&due<=end)mine.put(t);else unscheduled.put(t);
        }
        JSONArray planResult=rows("SELECT value FROM settings WHERE key=?","planner.result:"+day.toString());
        return new JSONObject().put("planning_risks",planResult.length()==0?new JSONArray():new JSONArray(planResult.getJSONObject(0).getString("value"))).put("date",day.toString()).put("timezone",zone.getId()).put("from_ms",begin).put("to_ms",end).put("mine",mine).put("ai",ai).put("attention",attention).put("deadlines",deadlines).put("projects",projects).put("unscheduled",unscheduled).put("blocks",blocks).put("partial",all.length()>500);
    }
    JSONObject context()throws Exception{
        JSONArray projects=rows("SELECT id,title,status,lifecycle,executor,goal,completion,progress,next_step,waiting_for,review_at,review_summary,due_date,due_at FROM tasks WHERE item_kind='project' AND status<>'done' AND lifecycle NOT IN ('paused','cancelled') ORDER BY CASE WHEN review_at>0 AND review_at<=? THEN 0 ELSE 1 END,review_at,id LIMIT 12",Long.toString(WorkspaceStore.now()));
        JSONArray out=new JSONArray();int chars=0;for(int i=0;i<projects.length();i++){JSONObject p=projects.getJSONObject(i);p.put("review_due",p.optLong("review_at")==0||p.optLong("review_at")<=WorkspaceStore.now());for(String key:TEXT)if(p.has(key)&&p.optString(key).length()>300)p.put(key,p.getString(key).substring(0,300));if(chars+p.toString().length()>5000)break;out.put(p);chars+=p.toString().length();}
        return new JSONObject().put("projects",out).put("partial",true).put("settings",settings());
    }
}
