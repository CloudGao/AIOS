package os.aios.miniapp;
import org.json.*;

public final class DataAccessTest {
 static int checks;
 interface Run {void go()throws Exception;}
 static void check(boolean b,String why){checks++;if(!b)throw new AssertionError(why);}
 static void rejects(Run r)throws Exception {boolean rejected=false;try{r.go();}catch(Exception e){rejected=true;}check(rejected,"expected rejection");}
 static JSONObject j(String s)throws Exception{return new JSONObject(s);}
 static JSONObject schema()throws Exception{return j("{\"type\":\"object\",\"properties\":{\"text\":{\"type\":\"string\",\"maxLength\":20}},\"required\":[\"text\"],\"additionalProperties\":false}");}
 static JSONObject app(String gen,int version)throws Exception{return new JSONObject().put("state","installed").put("generation",gen).put("manifest",new JSONObject().put("id","test-app").put("version",version).put("data_access",new JSONArray().put(new JSONObject().put("name","notes.create").put("mode","write").put("input_schema",schema()).put("output_schema",schema())).put(new JSONObject().put("name","notes.read").put("mode","read").put("input_schema",schema()).put("output_schema",schema()))));}
 static JSONObject request(String gen,String id,String op)throws Exception{return new JSONObject().put("id","test-app").put("generation",gen).put("version",1).put("request_id",id).put("operation",op).put("arguments",j("{\"text\":\"hello\"}"));}
 static JSONObject done(JSONObject claim)throws Exception{return new JSONObject().put("request_id",claim.getString("request_id")).put("claim_token",claim.getString("claim_token")).put("result",new JSONObject().put("state","succeeded").put("data",j("{\"text\":\"saved\"}")));}
 static JSONArray handlers(){return new JSONArray().put("notes.create").put("notes.read");}
 static final class Disk implements DataRequests.Save {JSONObject state=new JSONObject();boolean fail;public void write(JSONObject next)throws Exception {if(fail)throw new java.io.IOException("disk full");state=DataRequests.copy(next);}}
 public static void main(String[] args)throws Exception {
  JSONObject a=app("generation-a",1),b=app("generation-b",1);Disk disk=new Disk();DataRequests q=new DataRequests(disk.state,disk);
  check(DataContract.declarations(a.getJSONObject("manifest")).length()==2,"declarations");
  check(DataContract.declarations(new JSONObject()).length()==0,"legacy");
  rejects(()->DataContract.schema(schema().put("additionalProperties",true),0));
  rejects(()->DataContract.schema(schema().put("pattern",".*"),0));
  rejects(()->DataContract.schema(j("{\"type\":\"array\",\"maxItems\":201,\"items\":{\"type\":\"boolean\"}}"),0));
  rejects(()->DataContract.validate(schema(),j("{\"text\":true}")));
  rejects(()->DataContract.validate(schema(),j("{\"text\":\"ok\",\"extra\":1}")));
  rejects(()->DataContract.validate(schema(),new JSONObject()));
  rejects(()->DataContract.validate(j("{\"type\":\"integer\"}"),1.5));
  rejects(()->DataContract.validate(j("{\"type\":\"integer\"}"),9007199254740992d));
  DataContract.validate(j("{\"type\":\"string\",\"maxLength\":1}"),"😀");check(true,"unicode codepoints");
  JSONObject duplicate=app("duplicate",1).getJSONObject("manifest");duplicate.getJSONArray("data_access").put(duplicate.getJSONArray("data_access").get(0));rejects(()->DataContract.declarations(duplicate));
  a=app("generation-a",1);final JSONObject live=a;
  JSONObject p=request("generation-a","one","notes.create");
  rejects(()->q.submit(live,p,"read",0));rejects(()->q.submit(b,p,"write",0));
  rejects(()->q.submit(live,request("generation-a","bad","missing"),"write",0));
  check(q.submit(a,p,"write",0).getString("state").equals("queued"),"enqueue");
  check(q.submit(a,p,"write",1).getLong("created_at")==0,"replay no new row");
  rejects(()->q.submit(live,DataRequests.copy(p).put("arguments",j("{\"text\":\"changed\"}")),"write",1));
  check(!q.status(a,p,0).has("arguments"),"status hides content");
  rejects(()->q.status(b,p,0));
  check(q.claim(a,"page",new JSONArray().put("unknown"),0)==null,"unregistered handler");
  disk.fail=true;rejects(()->q.claim(live,"page",handlers(),1));disk.fail=false;
  check(q.status(a,p,1).getString("state").equals("queued"),"claim save failure rolls back");
  JSONObject claim=q.claim(a,"page",handlers(),2);
  check(claim.has("claim_token"),"private claim");check(q.claim(a,"other",handlers(),3)==null,"single claim");
  check(q.status(a,p,4).getString("state").equals("running"),"running persisted");check(!q.status(a,p,4).has("claim_token"),"no token to assistant");
  rejects(()->q.complete(live,"other",done(claim)));rejects(()->q.complete(b,"page",done(claim)));
  rejects(()->q.complete(live,"page",done(claim).put("result",j("{\"state\":\"succeeded\",\"data\":false}"))));
  disk.fail=true;rejects(()->q.complete(live,"page",done(claim)));disk.fail=false;
  check(q.status(a,p,5).getString("state").equals("running"),"ack failure leaves claim");
  check(q.complete(a,"page",done(claim)).getString("state").equals("succeeded"),"complete");
  check(q.complete(a,"page",done(claim)).getString("state").equals("succeeded"),"ack idempotent");
  rejects(()->q.complete(live,"page",done(claim).put("result",j("{\"state\":\"failed\",\"error_code\":\"bad\"}"))));
  check(q.cancel(a,p,6).getString("state").equals("succeeded"),"cancel not undo");
  JSONObject crash=request("generation-a","crash","notes.create");q.submit(a,crash,"write",10);q.claim(a,"page2",handlers(),11);
  DataRequests recovered=new DataRequests(disk.state,disk);
  check(recovered.status(a,crash,12).getString("state").equals("outcome_unknown"),"crash stays unknown");
  check(recovered.claim(a,"new-page",handlers(),13)==null,"never replay unknown");
  check(recovered.submit(a,crash,"write",14).getString("state").equals("outcome_unknown"),"same id remains unknown");
  JSONObject cancel=request("generation-a","cancel","notes.create");recovered.submit(a,cancel,"write",15);
  check(recovered.cancel(a,cancel,16).getString("state").equals("cancelled"),"cancel queued");
  JSONObject expire=request("generation-a","expire","notes.read");recovered.submit(a,expire,"read",20);
  check(recovered.status(a,expire,900020).getString("state").equals("cancelled"),"expires");
  JSONObject update=request("generation-a","update","notes.create");recovered.submit(a,update,"write",30);
  recovered.invalidate("generation-a");check(recovered.status(a,update,31).getString("state").equals("cancelled"),"update then rollback remains invalid");
  JSONObject stale=request("generation-a","stale","notes.create");recovered.submit(a,stale,"write",32);
  check(recovered.claim(app("generation-a",2),"new",handlers(),33)==null,"new version cannot claim");
  check(recovered.status(a,stale,34).getString("state").equals("cancelled"),"stale queue cancelled");
  JSONObject timeout=request("generation-a","timeout","notes.create");recovered.submit(a,timeout,"write",40);JSONObject late=recovered.claim(a,"late",handlers(),41);
  check(recovered.status(a,timeout,120041).getString("state").equals("outcome_unknown"),"lease unknown");
  check(recovered.complete(a,"late",done(late)).getString("state").equals("succeeded"),"same claim late ack");
  JSONObject abandon=request("generation-a","abandon","notes.create");recovered.submit(a,abandon,"write",50);recovered.claim(a,"gone",handlers(),51);recovered.abandon("gone");
  check(recovered.status(a,abandon,52).getString("state").equals("outcome_unknown"),"navigation unknown");
  recovered.submit(b,request("generation-b","kept","notes.read"),"read",53);recovered.clear("generation-a");
  rejects(()->recovered.status(live,abandon,54));check(recovered.status(b,request("generation-b","kept","notes.read"),54).getString("state").equals("queued"),"clear isolation");
  Disk capDisk=new Disk();DataRequests capped=new DataRequests(capDisk.state,capDisk);for(int i=0;i<128;i++)capped.submit(a,request("generation-a","r"+i,"notes.read"),"read",0);
  rejects(()->capped.submit(live,request("generation-a","overflow","notes.read"),"read",0));check(capped.status(a,request("generation-a","r0","notes.read"),1).getString("state").equals("queued"),"quota preserves records");
  Disk failures=new Disk();DataRequests f=new DataRequests(failures.state,failures);
  JSONObject started=request("generation-a","started","notes.create"),waiting=request("generation-a","waiting","notes.read"),other=request("generation-b","other","notes.read");
  f.submit(a,started,"write",0);f.claim(a,"worker",handlers(),1);f.submit(a,waiting,"read",2);f.submit(b,other,"read",2);
  f.failQueued(a,"data_entry_timeout");check(f.status(a,started,3).getString("state").equals("running"),"startup failure never labels in-flight write failed");
  check(f.status(a,waiting,3).getString("state").equals("failed"),"unclaimed failure terminal");check(f.status(b,other,3).getString("state").equals("queued"),"worker failure isolated");
  f.abandon("worker");check(f.status(a,started,4).getString("state").equals("outcome_unknown"),"worker timeout never replays running write");
  check(f.claim(a,"replacement",handlers(),5)==null,"failed and unknown never reclaimed");
  System.out.println("Data access assertions: "+checks);
 }
}
