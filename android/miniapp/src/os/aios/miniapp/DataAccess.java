package os.aios.miniapp;

import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import android.os.*;
import android.net.Uri;
import android.webkit.*;
import androidx.webkit.*;

/** Shared ROM/APK adapter; caller identity is supplied by the existing signed provider or WebView. */
final class DataAccess {
 final Store store;final DataRequests requests;
 final Handler main=new Handler(Looper.getMainLooper());
 final Map<String,Worker> workers=new HashMap<>();
 final LinkedHashMap<String,JSONObject> waiting=new LinkedHashMap<>();
 DataAccess(Store store)throws Exception {
  this.store=store;AtomicFile file=new AtomicFile(new File(store.root,"data-requests.json"));
  JSONObject initial=file.getBaseFile().exists()?new JSONObject(new String(file.readFully(),StandardCharsets.UTF_8)):new JSONObject();
  requests=new DataRequests(initial,state->{FileOutputStream out=null;try{out=file.startWrite();out.write(state.toString().getBytes(StandardCharsets.UTF_8));file.finishWrite(out);}catch(Exception e){file.failWrite(out);throw e;}});
 }
 JSONObject execute(String action,JSONObject p)throws Exception {
  synchronized(store){
   if(action.equals("discover")){
    JSONArray apps=p.has("id")?new JSONArray().put(store.app(p.getString("id"))):store.list(),result=new JSONArray();
    for(int i=0;i<apps.length();i++){JSONObject app=apps.getJSONObject(i),manifest=app.getJSONObject("manifest");if(!"installed".equals(app.getString("state")))continue;
     JSONArray ops=DataContract.declarations(manifest);if(!p.has("id")&&ops.length()==0)continue;
     result.put(new JSONObject().put("id",manifest.getString("id")).put("name",manifest.getString("name")).put("generation",app.getString("generation")).put("version",manifest.getInt("version")).put("operations",ops).put("execution",manifest.has("data_entry")?"background":"entry_required"));
    }
    return Capabilities.result("succeeded",new JSONObject().put("api_version",2).put("apps",result).put("execution","background").put("queue_ttl_ms",900000).put("request_limit_per_generation",128));
   }
   JSONObject app=store.app(p.getString("id"));long now=System.currentTimeMillis();
   switch(action){
    case "read":case "write":{
     DataContract.require(app.getJSONObject("manifest").has("data_entry"),"background_entry_required");
     JSONObject r=requests.submit(app,p,action,now);if("queued".equals(r.getString("state")))kick(app);return r;}
    case "status":{JSONObject r=requests.status(app,p,now);if("queued".equals(r.getString("state")))kick(app);return r;}
    case "cancel":return requests.cancel(app,p,now);
    default:throw new IllegalArgumentException("unknown_data_action");
   }
  }
 }
 JSONObject bridge(JSONObject loaded,String owner,String action,JSONObject p)throws Exception {
  synchronized(store){
   JSONObject current=store.app(loaded.getJSONObject("manifest").getString("id"));
   DataContract.require(!current.getJSONObject("manifest").has("data_entry"),"background_only");
   DataRequests.identity(current,new JSONObject().put("generation",loaded.getString("generation")).put("version",loaded.getJSONObject("manifest").getInt("version")));
   switch(action){
    case "data.claim":return Capabilities.result("succeeded",requests.claim(current,owner,p.getJSONArray("operations"),System.currentTimeMillis()));
    case "data.complete":return Capabilities.result("succeeded",requests.complete(current,owner,p));
    default:throw new IllegalArgumentException("unknown_data_action");
   }
  }
 }
 JSONObject await(JSONObject p,JSONObject initial)throws Exception {
  if(Looper.myLooper()==Looper.getMainLooper())return initial;
  long until=SystemClock.elapsedRealtime()+8000;JSONObject r=initial;
  while(Set.of("queued","running").contains(r.optString("state"))&&SystemClock.elapsedRealtime()<until){Thread.sleep(50);synchronized(store){r=requests.status(store.app(p.getString("id")),p,System.currentTimeMillis());}}
  return r;
 }
 void kick(JSONObject app){main.post(()->{try{
  String id=app.getJSONObject("manifest").getString("id");Worker old=workers.get(id);
  if(old!=null){if(old.app.getString("generation").equals(app.getString("generation"))&&old.app.getJSONObject("manifest").getInt("version")==app.getJSONObject("manifest").getInt("version")){old.pump();return;}old.close();}
  waiting.put(id,app);drain();
 }catch(Exception e){android.util.Log.w("MiniAppData","Cannot schedule data entry",e);}});}
 void close(String id){if(Looper.myLooper()!=Looper.getMainLooper()){main.post(()->close(id));return;}waiting.remove(id);Worker w=workers.get(id);if(w!=null)w.close();}
 void drain(){while(workers.size()<2&&!waiting.isEmpty()){
  String id=waiting.keySet().iterator().next();JSONObject app=waiting.remove(id);Worker w=new Worker(id,app);workers.put(id,w);try{w.start();}catch(Exception e){w.fail("data_entry_unavailable");}
 }}
 final class Worker {
  final String id,owner=UUID.randomUUID().toString();final JSONObject app;String origin;WebView web;PowerManager.WakeLock wake;
  JSONArray operations;JSONObject running;JavaScriptReplyProxy channel;boolean closed;String phase="loading";final Runnable timeout=()->fail("data_entry_timeout");
  Worker(String id,JSONObject app){this.id=id;this.app=app;}
  void current()throws Exception {JSONObject now=store.app(id);DataRequests.identity(now,new JSONObject().put("generation",app.getString("generation")).put("version",app.getJSONObject("manifest").getInt("version")));}
  void start()throws Exception {
   current();DataContract.require(Capabilities.supported(),"data_entry_unavailable");
   String entry=Store.path(app.getJSONObject("manifest").getString("data_entry"));origin=Store.origin(app);
   main.postDelayed(timeout,45000);
   wake=store.context.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AIOS:MiniAppData");wake.acquire(50000);
   web=new WebView(store.context);WebViewCompat.setProfile(web,Store.profile(app));
   WebSettings s=web.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setBlockNetworkLoads(true);s.setJavaScriptCanOpenWindowsAutomatically(false);s.setSupportMultipleWindows(false);s.setGeolocationEnabled(false);s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
   WebViewAssetLoader loader=new WebViewAssetLoader.Builder().setDomain(Uri.parse(origin).getHost()).addPathHandler("/app/",new WebViewAssetLoader.InternalStoragePathHandler(store.context,store.bundle(app))).build();
   String html="<!doctype html><meta charset=utf-8><script>"+WORKER_JS+"</script><script src=\""+origin+"/app/"+entry+"\"></script>";
   web.setWebViewClient(new WebViewClient(){
    public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest q){
     Uri u=q.getUrl();WebResourceResponse r=null;
     if(origin.equals(u.getScheme()+"://"+u.getHost())&&(u.getPort()==-1||u.getPort()==443)){
      if("/_data/entry.html".equals(u.getPath()))r=new WebResourceResponse("text/html","UTF-8",new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
      else if(u.getPath().startsWith("/app/"))r=loader.shouldInterceptRequest(u);
     }
     if(r==null||r.getData()==null)r=new WebResourceResponse("text/plain","UTF-8",403,"Forbidden",new HashMap<>(),new ByteArrayInputStream(new byte[0]));
     Map<String,String> headers=new HashMap<>();headers.put("Cache-Control","no-store");headers.put("Content-Security-Policy","default-src 'none'; script-src 'self' 'unsafe-inline'; connect-src 'none'; frame-src 'none'; worker-src 'none'; base-uri 'none'; form-action 'none'");headers.put("X-Content-Type-Options","nosniff");r.setResponseHeaders(headers);return r;
    }
    public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest q){return true;}
    public boolean onRenderProcessGone(WebView v,RenderProcessGoneDetail d){fail("data_process_lost");return true;}
    public void onReceivedError(WebView v,WebResourceRequest q,WebResourceError e){if(q.isForMainFrame())fail("data_entry_unavailable");}
   });
   web.setWebChromeClient(new WebChromeClient(){public void onPermissionRequest(PermissionRequest p){p.deny();}});
   WebViewCompat.addWebMessageListener(web,"DataBridge",Set.of(origin),(v,message,source,isMain,reply)->{
    if(closed||!isMain||!origin.equals(source.getScheme()+"://"+source.getHost())||(source.getPort()!=-1&&source.getPort()!=443))return;
    try {String raw=message.getData();DataContract.require(raw!=null&&raw.length()<=40000,"payload_limit");JSONObject q=new JSONObject(raw);current();
     if("register".equals(q.getString("action"))){
      DataContract.require(operations==null,"duplicate_registration");JSONArray names=q.getJSONArray("operations"),declared=DataContract.declarations(app.getJSONObject("manifest"));Set<String> expected=new HashSet<>(),actual=new HashSet<>();
      for(int i=0;i<declared.length();i++)expected.add(declared.getJSONObject(i).getString("name"));for(int i=0;i<names.length();i++)actual.add(names.getString(i));DataContract.require(expected.equals(actual)&&names.length()==actual.size(),"invalid_data_handlers");operations=names;channel=reply;phase="registered";pump();
     }else if("started".equals(q.getString("action"))&&running!=null){
      DataContract.require(running.getString("request_id").equals(q.getString("request_id")),"invalid_claim");phase="executing";
     }else if("complete".equals(q.getString("action"))&&running!=null){
      JSONObject receipt=q.getJSONObject("receipt");DataContract.require(running.getString("request_id").equals(receipt.getString("request_id")),"invalid_claim");
      synchronized(store){current();requests.complete(app,owner,receipt);}running=null;phase="completed";HostActivity.dataChanged(id);main.post(this::pump);
     }else throw new IllegalArgumentException("invalid_worker_message");
    }catch(Exception e){fail("data_handler_error");}
   });
   web.loadUrl(origin+"/_data/entry.html");
  }
  void pump(){if(closed||operations==null||running!=null)return;try{
   synchronized(store){current();running=requests.claim(app,owner,operations,System.currentTimeMillis());}
   if(running==null){close();return;}
   phase="dispatched";channel.postMessage(running.toString());
  }catch(Exception e){fail("data_entry_unavailable");}}
  void fail(String code){if(closed)return;android.util.Log.w("MiniAppData","Data entry failed: "+code+" phase="+phase);try{synchronized(store){requests.abandon(owner);requests.failQueued(app,code);}}catch(Exception e){android.util.Log.w("MiniAppData","Cannot persist worker failure",e);}close();}
  void close(){if(closed)return;closed=true;main.removeCallbacks(timeout);try{requests.abandon(owner);}catch(Exception e){android.util.Log.w("MiniAppData","Cannot persist worker close",e);}
   channel=null;if(web!=null){web.stopLoading();web.destroy();web=null;}if(wake!=null&&wake.isHeld())wake.release();workers.remove(id,this);main.post(DataAccess.this::drain);
  }
 }
 static final String WORKER_JS="""
 (()=>{'use strict';let handlers=null,busy=false;
 const send=value=>DataBridge.postMessage(JSON.stringify(value));
 const data=Object.freeze({background:true,register(value){
  if(handlers||!value||Object.keys(value).length>16||Object.values(value).some(f=>typeof f!=='function'))throw new Error('invalid_data_handlers');
  handlers=Object.freeze({...value});send({action:'register',operations:Object.keys(handlers)});
 }});
 Object.defineProperty(window,'ling',{value:Object.freeze({apiVersion:2,data}),writable:false});
 DataBridge.onmessage=async event=>{const raw=event.data;
  if(busy||!handlers)return;busy=true;const q=JSON.parse(raw);let result;
  send({action:'started',request_id:q.request_id});
  try{result={state:'succeeded',data:JSON.parse(JSON.stringify(await handlers[q.operation](q.arguments,Object.freeze({requestId:q.request_id,mode:q.mode}))))};}
  catch(e){result={state:'outcome_unknown',error_code:'handler_error'};}
  busy=false;
  try{send({action:'complete',receipt:{request_id:q.request_id,claim_token:q.claim_token,result}});}catch(e){send({action:'complete',receipt:{request_id:q.request_id,claim_token:q.claim_token,result:{state:'outcome_unknown',error_code:'invalid_handler_result'}}});}
 };
 })();
 """;
 static JSONObject error(android.content.Context c,Exception e){
  String code=e instanceof IllegalArgumentException?e.getMessage():e instanceof JSONException?"invalid_payload":"storage_unavailable";
  if(code==null||!code.matches("[a-z][a-z0-9_]{0,63}"))code="invalid_request";
  try{return new JSONObject().put("state","failed").put("error_code",code).put("error",c.getString(code.equals("storage_unavailable")?R.string.mini_data_storage_error:R.string.mini_data_request_error));}catch(Exception impossible){throw new IllegalStateException(impossible);}
 }
}
