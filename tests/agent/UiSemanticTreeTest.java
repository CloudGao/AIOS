package os.aios.agent;
import org.json.*;
import java.util.*;

public final class UiSemanticTreeTest {
 static int checks;
 static void check(boolean value,String message){checks++;if(!value)throw new AssertionError(message);}
 interface Run {void run()throws Exception;}
 static void rejects(Run run,String message)throws Exception{try{run.run();throw new AssertionError(message);}catch(UiSemanticTree.Invalid expected){checks++;}}
 static JSONObject node(String text,boolean click,int y)throws Exception {
  return new JSONObject().put("class",click?"android.widget.Button":"android.widget.TextView").put("id","test:id/"+y).put("text",text).put("description","").put("enabled",true).put("visible_to_user",true).put("clickable",click).put("bounds",new JSONArray(new int[]{10,y,190,y+20})).put("children",new JSONArray());
 }
 static JSONObject root(JSONObject... children)throws Exception{return node("",false,0).put("class","android.widget.LinearLayout").put("window_id",7).put("bounds",new JSONArray(new int[]{0,0,200,10000})).put("children",new JSONArray(Arrays.asList(children)));}
 static JSONArray windows(JSONObject root)throws Exception{JSONArray w=new JSONArray().put(root);UiObservationFrame.sanitize(w,200,10000);return w;}
 static JSONObject meta()throws Exception{return new JSONObject().put("state","active").put("session_id","session-a").put("observation_id","observation-a").put("captured_at_elapsed_ms",1234).put("width",200).put("height",10000);}
 static JSONObject query()throws Exception{return new JSONObject().put("op","tree");}
 static JSONObject cached()throws Exception{return query().put("observation_id","observation-a");}
 static JSONObject tap(String ref)throws Exception{return new JSONObject().put("op","tap").put("session_id","session-a").put("observation_id","observation-a").put("ref",ref);}
 static String ref(JSONObject out,String text)throws Exception{JSONArray a=out.getJSONArray("elements");for(int i=0;i<a.length();i++)if(a.getJSONObject(i).optString("text").equals(text))return a.getJSONObject(i).getString("ref");throw new AssertionError("Missing: "+text);}
 public static void main(String[] ignored)throws Exception {
  JSONObject pay=node("提交订单",true,100);pay.put("description","提交订单").getJSONArray("children").put(node("提交订单",false,100));
  JSONObject page=root(node("确认订单",false,20).put("heading",true),node("实付 ¥128",false,40),node("提交失败：地址无效",false,60),pay,node("隐藏操作",true,200).put("visible_to_user",false),node("优惠券",true,240).put("checkable",true).put("checked",false));
  JSONArray raw=windows(page);UiSemanticTree tree=new UiSemanticTree(raw,false);JSONObject compact=tree.publish(meta(),query());
  check(!compact.has("windows"),"default doesn't dump raw tree");check(compact.getJSONArray("elements").length()==5,"keep business text, remove duplicate/hidden/layout");
  check(ref(compact,"实付 ¥128").length()>0,"amount retained");check(ref(compact,"提交失败：地址无效").length()>0,"error retained");
  String payRef=ref(compact,"提交订单");JSONObject mapped=tree.input(tap(payRef));check(mapped.getInt("x")==100&&mapped.getInt("y")==110,"ref resolves to observed center");check(!mapped.has("ref"),"backend only gets validated coordinates");
  check(tree.sameTarget(tap(payRef),raw),"unchanged target passes");
  check(!tree.sameTarget(tap(payRef),new JSONArray(raw.toString()).put(root(node("overlay",true,100)).put("window_id",20))),"new overlay window invalidates ref");
  JSONArray changed=new JSONArray(raw.toString());changed.getJSONObject(0).getJSONArray("children").getJSONObject(3).put("text","确认付款");check(!tree.sameTarget(tap(payRef),changed),"changed target rejected");
  changed=new JSONArray(raw.toString());changed.getJSONObject(0).put("window_id",8);check(!tree.sameTarget(tap(payRef),changed),"different window rejected");
  changed=new JSONArray(raw.toString());changed.getJSONObject(0).getJSONArray("children").getJSONObject(3).put("bounds",new JSONArray(new int[]{10,400,190,420}));check(!tree.sameTarget(tap(payRef),changed),"moved target rejected");
  changed=new JSONArray(raw.toString());changed.getJSONObject(0).getJSONArray("children").getJSONObject(3).getJSONArray("children").getJSONObject(0).put("text","new payee");check(!tree.sameTarget(tap(payRef),changed),"row child label rechecked");
  rejects(()->tree.input(tap(payRef).put("x",1)),"ambiguous coordinates");rejects(()->tree.input(tap("e999")),"unknown ref");rejects(()->tree.input(tap(ref(compact,"实付 ¥128"))),"text isn't clickable");rejects(()->tree.input(tap(payRef).put("op","long_press")),"unsupported long press");
  rejects(()->new UiSemanticTree(raw,false).input(tap(payRef)),"never published ref");
  JSONObject scope=tree.publish(meta(),cached().put("scope_ref",payRef));check(scope.getJSONArray("elements").length()==1,"scoped subtree and duplicate removal");
  check(tree.publish(meta(),query().put("query","地址")).getJSONArray("elements").length()==1,"literal query over original text");
  check(tree.publish(meta(),query().put("query","not-here")).getInt("matched_elements")==0,"no search matches distinct from empty capture");
  check(tree.publish(meta(),query().put("format","raw")).getJSONArray("windows").length()==1,"explicit raw diagnostics");
  for(JSONObject bad:new JSONObject[]{query().put("limit",0),query().put("limit",201),query().put("limit",1.5),query().put("limit","80"),query().put("query",false),query().put("format","other"),query().put("scope_ref",payRef),query().put("offset",1),query().put("format","raw").put("limit",5),query().put("text_limit",8001)})rejects(()->UiSemanticTree.validate(bad),"invalid options");
  JSONObject list=root();for(int i=0;i<180;i++)list.getJSONArray("children").put(node("item "+i,true,30*i));
  UiSemanticTree many=new UiSemanticTree(windows(list),false);JSONObject first=many.publish(meta(),query());check(first.getInt("returned_elements")==80&&first.getInt("next_offset")==80,"default budget");
  rejects(()->many.input(tap("e150")),"unpublished off-page ref");
  Set<String> seen=new HashSet<>();int offset=0;
  do{JSONObject batch=many.publish(meta(),cached().put("offset",offset));for(int i=0;i<batch.getJSONArray("elements").length();i++)check(seen.add(batch.getJSONArray("elements").getJSONObject(i).getString("ref")),"pagination no duplicates");offset=batch.optInt("next_offset",-1);}while(offset>=0);
  check(seen.size()==180,"pagination complete");check(many.input(tap("e150")).has("x"),"later published ref valid");
  JSONObject disabled=node("disabled",true,10).put("enabled",false);UiSemanticTree off=new UiSemanticTree(windows(root(disabled)),false);String disabledRef=ref(off.publish(meta(),query()),"disabled");rejects(()->off.input(tap(disabledRef)),"disabled target");
  JSONObject secret=node("secret",true,10).put("password",true).put("editable",true).put("description","secret").put("hint","secret").put("state_description","secret");
  UiSemanticTree password=new UiSemanticTree(windows(root(secret)),false);check(!password.publish(meta(),query()).toString().contains("secret"),"password content redacted in projection");check(!password.publish(meta(),query().put("format","raw")).toString().contains("secret"),"raw diagnostic also redacts password");check(password.publish(meta(),query().put("query","secret")).getInt("matched_elements")==0,"search doesn't leak password");
  String unicode="繁體中文 العربية 😀";JSONObject text=root(node(unicode,false,10),node("😀".repeat(300),false,40));UiSemanticTree languages=new UiSemanticTree(windows(text),false);
  JSONObject translated=languages.publish(meta(),query());check(ref(translated,unicode).length()>0,"RTL and multilingual original preserved");JSONObject longRow=translated.getJSONArray("elements").getJSONObject(1);check(longRow.getString("text").codePointCount(0,longRow.getString("text").length())==240,"unicode-safe truncation");check(longRow.has("text_truncated"),"truncation disclosed");
  check(languages.publish(meta(),query().put("text_limit",1000)).getJSONArray("elements").getJSONObject(1).getString("text").length()==600,"long text expansion");
  JSONObject huge=root();for(int i=0;i<20;i++)huge.getJSONArray("children").put(node("a".repeat(9000),true,i*30).put("description","b".repeat(9000)).put("hint","c".repeat(9000)));
  UiSemanticTree large=new UiSemanticTree(windows(huge),false);JSONObject bounded=large.publish(meta(),query().put("text_limit",8000));check(bounded.getInt("returned_elements")>0,"bounded output always advances");check(bounded.getJSONArray("elements").toString().length()<UiSemanticTree.MAX_CHARS,"character budget");check(bounded.getBoolean("truncated"),"response truncation explicit");
  check(new UiSemanticTree(windows(root().put("children_truncated",true)),false).publish(meta(),query()).getBoolean("source_truncated"),"depth truncation explicit");
  check(new UiSemanticTree(raw,true).publish(meta(),query()).getBoolean("source_truncated"),"capture budget explicit");
  UiObservationFrame frame=new UiObservationFrame(meta());frame.attach(new JSONObject(meta().toString()).put("windows",raw));JSONObject published=frame.publish(query());String frameRef=ref(published,"提交订单");check(frame.input(tap(frameRef)).getInt("y")==110,"frame integration");check(!frame.input(tap(frameRef).put("op","double_tap").put("_caller_thread","owned-thread")).has("_caller_thread"),"private routing is not a gesture argument");JSONObject local=frame.query(cached().put("query","订单"));check(local.getLong("captured_at_elapsed_ms")==1234&&local.getBoolean("snapshot_only"),"queries don't renew capture time");
  UiObservationFrame imageFrame=new UiObservationFrame(new JSONObject(meta().toString()).put("coordinate_space","image_pixels"));rejects(()->imageFrame.input(tap(frameRef)),"image observations don't have tree refs");
  JSONObject durable=UiActionReadback.durable(published);check(!durable.has("observation_id")&&durable.getBoolean("requires_observation"),"historical trees aren't current credentials");
  int[] reads={0};JSONObject receipt=UiActionReadback.complete(tap(frameRef),meta().put("executed",true),q->{reads[0]++;return frame.publish(query());});check(reads[0]==2,"semantic readback stabilizes with two samples");check(receipt.getBoolean("executed")&&!receipt.getBoolean("effect_verified"),"submission not semantic success");check(receipt.getJSONObject("observation").getBoolean("structure_stable"),"raw structure digest comparison");
  JSONObject repetitive=root();for(int i=0;i<40;i++){JSONObject button=node("Item "+i,true,30*i);repetitive.getJSONArray("children").put(root(root(button)));}
  JSONArray verbose=windows(repetitive);JSONObject small=new UiSemanticTree(verbose,false).publish(meta(),query());int rawChars=verbose.toString().length(),compactChars=small.toString().length();check(compactChars<rawChars,"fixture compresses");
  System.out.println(checks+" semantic UI checks passed");System.out.println("Synthetic fixture characters: raw="+rawChars+", compact="+compactChars+" (not measured tokens)");
 }
}
