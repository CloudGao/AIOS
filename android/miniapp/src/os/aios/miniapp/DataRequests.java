package os.aios.miniapp;

import org.json.*;
import java.util.*;

/** Durable at-most-once delivery. A lost business receipt is unknown, never automatically retried. */
final class DataRequests {
 interface Save {void write(JSONObject state)throws Exception;}
 private JSONObject rows;private final Save save;
 DataRequests(JSONObject loaded,Save save)throws Exception {
  this.save=save;rows=copy(loaded);JSONObject next=copy(rows);boolean changed=false;
  for(Iterator<String> it=next.keys();it.hasNext();){JSONObject r=next.getJSONObject(it.next());if("running".equals(r.getString("state"))){r.put("state","outcome_unknown");changed=true;}}
  if(changed)commit(next);
 }
 static JSONObject copy(JSONObject o)throws Exception{return new JSONObject(o.toString());}
 private void commit(JSONObject next)throws Exception {save.write(copy(next));rows=next;}
 static String key(JSONObject app,String request)throws Exception {DataContract.require(request.matches("[A-Za-z0-9_-]{1,100}"),"invalid_request_id");return app.getString("generation")+":"+request;}
 static void identity(JSONObject app,JSONObject p)throws Exception {
  DataContract.require("installed".equals(app.getString("state"))&&app.getString("generation").equals(p.getString("generation"))&&app.getJSONObject("manifest").getInt("version")==p.getInt("version"),"stale_app");
 }
 static JSONObject publicResult(JSONObject row)throws Exception {
  JSONObject result=copy(row);for(String field:List.of("claim_token","owner","fingerprint","arguments","output_schema"))result.remove(field);return result;
 }
 synchronized JSONObject submit(JSONObject app,JSONObject p,String mode,long now)throws Exception {
  identity(app,p);JSONObject op=DataContract.operation(app,p.getString("operation"),mode),args=p.getJSONObject("arguments");DataContract.bounded(args);DataContract.validate(op.getJSONObject("input_schema"),args);
  String key=key(app,p.getString("request_id")),fingerprint=DataContract.canonical(new JSONObject().put("version",p.getInt("version")).put("operation",p.getString("operation")).put("mode",mode).put("arguments",args));
  JSONObject old=rows.optJSONObject(key);if(old!=null){DataContract.require(old.getString("fingerprint").equals(fingerprint),"request_conflict");return publicResult(old);}
  int count=0;for(Iterator<String> it=rows.keys();it.hasNext();)if(it.next().startsWith(app.getString("generation")+":"))count++;
  DataContract.require(count<128&&rows.length()<1024,"request_limit");
  JSONObject row=new JSONObject().put("id",app.getJSONObject("manifest").getString("id")).put("generation",app.getString("generation")).put("version",p.getInt("version")).put("request_id",p.getString("request_id")).put("operation",p.getString("operation")).put("mode",mode).put("arguments",copy(args)).put("output_schema",op.getJSONObject("output_schema")).put("fingerprint",fingerprint).put("state","queued").put("created_at",now).put("expires_at",now+15*60*1000);
  JSONObject next=copy(rows);next.put(key,row);commit(next);return publicResult(row);
 }
 synchronized JSONObject status(JSONObject app,JSONObject p,long now)throws Exception {
  DataContract.require(app.getString("generation").equals(p.getString("generation")),"stale_app");
  reconcile(app,now);JSONObject row=rows.optJSONObject(key(app,p.getString("request_id")));DataContract.require(row!=null,"request_not_found");return publicResult(row);
 }
 synchronized JSONObject cancel(JSONObject app,JSONObject p,long now)throws Exception {
  JSONObject r=status(app,p,now);if(!"queued".equals(r.getString("state")))return r;
  JSONObject next=copy(rows);JSONObject row=next.getJSONObject(key(app,p.getString("request_id")));row.put("state","cancelled");commit(next);return publicResult(row);
 }
 private void reconcile(JSONObject app,long now)throws Exception {
  JSONObject next=copy(rows);boolean changed=false;
  for(Iterator<String> it=next.keys();it.hasNext();){JSONObject row=next.getJSONObject(it.next());if(!row.getString("generation").equals(app.getString("generation")))continue;
   String state=row.getString("state");boolean stale=!"installed".equals(app.getString("state"))||row.getInt("version")!=app.getJSONObject("manifest").getInt("version");
   if("queued".equals(state)&&(stale||now>=row.getLong("expires_at"))){row.put("state","cancelled").put("error_code",stale?"stale_app":"request_expired");changed=true;}
   else if("running".equals(state)&&(stale||now>=row.getLong("lease_until"))){row.put("state","outcome_unknown");changed=true;}
  }
  if(changed)commit(next);
 }
 synchronized JSONObject claim(JSONObject app,String owner,JSONArray handlers,long now)throws Exception {
  reconcile(app,now);Set<String> names=new HashSet<>();DataContract.require(handlers.length()<=16,"declaration_limit");for(int i=0;i<handlers.length();i++)names.add(handlers.getString(i));
  JSONObject chosen=null;
  for(Iterator<String> it=rows.keys();it.hasNext();){JSONObject row=rows.getJSONObject(it.next());if(!app.getString("generation").equals(row.getString("generation")))continue;
   // Only one in-flight operation per app, across windows and read/write calls.
   if("running".equals(row.getString("state")))return null;
   if("queued".equals(row.getString("state"))&&names.contains(row.getString("operation"))&&(chosen==null||row.getLong("created_at")<chosen.getLong("created_at")))chosen=row;
  }
  if(chosen==null)return null;
  DataContract.operation(app,chosen.getString("operation"),chosen.getString("mode"));
  JSONObject next=copy(rows),row=next.getJSONObject(key(app,chosen.getString("request_id")));row.put("state","running").put("owner",owner).put("claim_token",UUID.randomUUID().toString()).put("lease_until",now+120000);commit(next);
  JSONObject result=publicResult(row);result.put("arguments",copy(row.getJSONObject("arguments"))).put("claim_token",row.getString("claim_token"));return result;
 }
 synchronized JSONObject complete(JSONObject app,String owner,JSONObject p)throws Exception {
  JSONObject row=rows.optJSONObject(key(app,p.getString("request_id")));DataContract.require(row!=null,"request_not_found");
  DataContract.require(row.optString("owner").equals(owner)&&row.optString("claim_token").equals(p.getString("claim_token")),"invalid_claim");
  DataContract.require(app.getJSONObject("manifest").getInt("version")==row.getInt("version")&&"installed".equals(app.getString("state")),"stale_app");
  JSONObject result=p.getJSONObject("result");DataContract.bounded(result);String state=result.getString("state");
  DataContract.require(Set.of("succeeded","failed","outcome_unknown").contains(state),"invalid_result");
  if(state.equals("succeeded")){DataContract.keys(result,Set.of("state","data"));DataContract.validate(row.getJSONObject("output_schema"),result.get("data"));}
  else{DataContract.keys(result,Set.of("state","error_code"));DataContract.require(result.getString("error_code").matches("[a-z][a-z0-9_]{0,63}"),"invalid_error_code");}
  if(row.has("result")){DataContract.require(DataContract.canonical(row.getJSONObject("result")).equals(DataContract.canonical(result)),"receipt_conflict");return publicResult(row);}
  DataContract.require(Set.of("running","outcome_unknown").contains(row.getString("state")),"invalid_request_state");
  JSONObject next=copy(rows);JSONObject updated=next.getJSONObject(key(app,p.getString("request_id")));updated.put("state",state).put("result",copy(result));commit(next);return publicResult(updated);
 }
 synchronized void abandon(String owner)throws Exception {
  JSONObject next=copy(rows);boolean changed=false;
  for(Iterator<String> it=next.keys();it.hasNext();){JSONObject row=next.getJSONObject(it.next());if(owner.equals(row.optString("owner"))&&"running".equals(row.getString("state"))){row.put("state","outcome_unknown");changed=true;}}
  if(changed)commit(next);
 }
 synchronized void failQueued(JSONObject app,String code)throws Exception {
  JSONObject next=copy(rows);boolean changed=false;
  for(Iterator<String> it=next.keys();it.hasNext();){JSONObject r=next.getJSONObject(it.next());
   if(app.getString("generation").equals(r.getString("generation"))&&app.getJSONObject("manifest").getInt("version")==r.getInt("version")&&"queued".equals(r.getString("state"))){r.put("state","failed").put("error_code",code);changed=true;}}
  if(changed)commit(next);
 }
 synchronized void invalidate(String generation)throws Exception {
  JSONObject next=copy(rows);boolean changed=false;
  for(Iterator<String> it=next.keys();it.hasNext();){JSONObject row=next.getJSONObject(it.next());if(!generation.equals(row.getString("generation")))continue;
   String state=row.getString("state");if("queued".equals(state)||"running".equals(state)){row.put("state",state.equals("queued")?"cancelled":"outcome_unknown").put("error_code","stale_app");changed=true;}}
  if(changed)commit(next);
 }
 synchronized void clear(String generation)throws Exception {
  JSONObject next=copy(rows);ArrayList<String> remove=new ArrayList<>();next.keys().forEachRemaining(k->{if(k.startsWith(generation+":"))remove.add(k);});for(String k:remove)next.remove(k);if(!remove.isEmpty())commit(next);
 }
}
