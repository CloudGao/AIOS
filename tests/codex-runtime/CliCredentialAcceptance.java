package os.aios.codex;

import android.app.Instrumentation;
import android.os.Bundle;
import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;
import org.json.*;

public final class CliCredentialAcceptance extends Instrumentation {
    Bundle args;int checks;Context context;String diagnostic="";
    public void onCreate(Bundle a){super.onCreate(a);args=a;start();}
    void check(boolean b)throws Exception{if(!b)throw new AssertionError("check_"+checks);checks++;}
    JSONObject q(String home,String op,String account)throws Exception{return new JSONObject().put("home",home).put("op",op).put("service","acceptance").put("account",account);}
    void rejected(CliCredentialStore s,JSONObject q)throws Exception{try{s.call(q);throw new AssertionError("accepted_invalid");}catch(Exception expected){checks++;}}
    String node(String home,String script)throws Exception{
        ProcessBuilder p=new ProcessBuilder(CliPackages.node(context),"-");CliPackages.environment(context,p.environment());p.environment().put("HOME",home);
        AndroidNetwork.applyProxy(p.environment(),AndroidNetwork.proxyUrl(context));
        // Never return native stderr: third-party auth errors may include tokens.
        p.redirectError(new File("/dev/null"));
        Process child=p.start();try(OutputStream out=child.getOutputStream()){out.write(script.getBytes(StandardCharsets.UTF_8));}
        if(!child.waitFor(60,TimeUnit.SECONDS)){child.destroyForcibly();throw new IOException("node_timeout");}
        String result=new String(child.getInputStream().readNBytes(32768),StandardCharsets.UTF_8);
        if(child.exitValue()!=0){try{JSONObject marker=new JSONObject(result);if(marker.length()==1&&marker.optString("testError").matches("[A-Za-z0-9_]{1,80}"))diagnostic=marker.getString("testError");}catch(Exception ignored){}throw new IOException("node_exit_"+child.exitValue());}return result.trim();
    }
    public void onStart(){Bundle out=new Bundle();CliCredentialBridge bridge=null;try{
        context=getTargetContext();CliPackages.prepare(context);
        String phase=args.getString("phase","secure");
        if(phase.equals("harness")||phase.equals("runtime")){
            context.startForegroundService(new android.content.Intent(context,RuntimeService.class));
            long until=System.currentTimeMillis()+45000;
            while((RuntimeService.instance==null||RuntimeService.instance.child==null)&&System.currentTimeMillis()<until)Thread.sleep(200);
            RuntimeService runtime=RuntimeService.instance;if(runtime==null)throw new IOException();runtime.start("live");
            if(phase.equals("runtime")){out.putString("result",new JSONObject().put("runtimeRunning",runtime.child!=null&&runtime.child.process.isAlive()).put("credentialBridge",runtime.credentials!=null&&!runtime.credentials.closed).put("pid",android.os.Process.myPid()).toString());finish(-1,out);return;}
            JSONObject status=runtime.phoneMcp.call("apps.mcp.authorization",new JSONObject().put("provider","feishu"));
            JSONObject tools=runtime.phoneMcp.call("apps.mcp.tools",new JSONObject().put("provider","feishu"));
            JSONObject result=runtime.phoneMcp.call("apps.mcp.call",new JSONObject().put("provider","feishu").put("tool","authen.v1.userInfo.get").put("arguments",new JSONObject()));
            out.putString("result",new JSONObject().put("phase",phase).put("authorization",status).put("toolCount",tools.getJSONArray("tools").length()).put("callState",result.optString("state")).toString());finish(-1,out);return;
        }
        bridge=new CliCredentialBridge(context);
        if(phase.equals("restart-write")||phase.equals("restart-read")){
            File home=new File(context.getFilesDir(),"cli-credentials-test");home.mkdirs();
            String code=phase.equals("restart-write")?"await k.setPassword('restart','fixture','restart-fixture')":"if(await k.getPassword('restart','fixture')!=='restart-fixture')throw 0;await k.deletePassword('restart','fixture')";
            check(node(home.getPath(),"const k=require('keytar');(async()=>{"+code+";console.log('ok')})().catch(()=>process.exit(1))").equals("ok"));
            out.putString("result",new JSONObject().put("phase",phase).put("pid",android.os.Process.myPid()).put("passed",true).toString());finish(-1,out);return;
        }
        if(phase.equals("secure")){
            File home=new File(context.getFilesDir(),"cli-credentials-test");home.mkdirs();String h=home.getPath();
            CliCredentialStore s=new CliCredentialStore(context,"cli-credentials-test");s.file.delete();
            JSONObject set=q(h,"setPassword","one").put("password","synthetic-secret-凭据");s.call(set);
            check("synthetic-secret-凭据".equals(s.call(q(h,"getPassword","one"))));check(s.key(false).getEncoded()==null);
            rejected(s,q(h,"setPasswordIfAbsent","one").put("password","different"));
            check("synthetic-secret-凭据".equals(s.call(q(h,"getPassword","one"))));
            check("synthetic-secret-凭据".equals(new CliCredentialStore(context,"cli-credentials-test").call(q(h,"getPassword","one"))));
            check(!new String(Files.readAllBytes(s.file.getBaseFile().toPath()),StandardCharsets.UTF_8).contains("synthetic-secret"));
            check(s.call(q(context.getFilesDir()+"/provider-openai","getPassword","one"))==JSONObject.NULL);
            check("synthetic-secret-凭据".equals(s.call(q(h,"findPassword",""))));
            check(((JSONArray)s.call(q(h,"findCredentials",""))).length()==1);
            rejected(s,q("/data/local/tmp","getPassword","one"));rejected(s,q(h,"unknown","one"));
            String saved=new String(Files.readAllBytes(s.file.getBaseFile().toPath()),StandardCharsets.UTF_8);JSONObject rows=new JSONObject(saved);String id=rows.keys().next();rows.getJSONObject(id).put("data","AAAAAAAAAAAAAAAAAAAAAA==");Files.write(s.file.getBaseFile().toPath(),rows.toString().getBytes(StandardCharsets.UTF_8));
            rejected(s,q(h,"getPassword","one"));Files.write(s.file.getBaseFile().toPath(),saved.getBytes(StandardCharsets.UTF_8));
            check(Boolean.TRUE.equals(s.call(q(h,"deletePassword","one"))));check(Boolean.FALSE.equals(s.call(q(h,"deletePassword","one"))));s.file.delete();
            String previous="",english="";for(String tag:new String[]{"en","zh-Hans","zh-Hant"}){
                android.content.res.Configuration cfg=new android.content.res.Configuration(context.getResources().getConfiguration());cfg.setLocales(android.os.LocaleList.forLanguageTags(tag));
                String message=context.createConfigurationContext(cfg).getString(R.string.cli_credentials_unavailable);check(!message.isEmpty()&&!message.equals(previous));previous=message;if(tag.equals("en"))english=message;
            }
            for(String tag:new String[]{"fr","ar"}){android.content.res.Configuration cfg=new android.content.res.Configuration(context.getResources().getConfiguration());cfg.setLocales(android.os.LocaleList.forLanguageTags(tag));check(english.equals(context.createConfigurationContext(cfg).getString(R.string.cli_credentials_unavailable)));}
            String k="const k=require('keytar');";
            check(node(h,k+"(async()=>{await k.setPassword('acceptance','node','fixture-only');console.log('saved')})().catch(()=>process.exit(1))").equals("saved"));
            check(node(h,k+"(async()=>{if(await k.getPassword('acceptance','node')!=='fixture-only')throw 0;if(await k.findPassword('acceptance')!=='fixture-only')throw 0;if((await k.findCredentials('acceptance')).length!==1)throw 0;await k.deletePassword('acceptance','node');console.log('persisted')})().catch(()=>process.exit(1))").equals("persisted"));
            check(node(h,k+"process.on('uncaughtException',e=>{console.log(JSON.stringify({testError:e.code||e.name}));process.exit(1)});const net=require('net'),crypto=require('crypto');let leaked=false;const name='aios_cli_credentials_'+'12345'+'_'+crypto.randomUUID();const server=net.createServer(s=>s.on('error',()=>{}).on('data',d=>{const q=JSON.parse(d);if(q.op)leaked=true;s.write(JSON.stringify({proof:Buffer.alloc(32).toString('base64')})+'\\n')}));server.listen('\\0'+name,async()=>{process.env.AIOS_CREDENTIAL_SOCKET=name;let rejected=false;try{await k.setPassword('proof','fixture','fixture')}catch{rejected=true}server.close(()=>{if(!rejected||leaked)process.exit(1);console.log('proof-denied')})});").equals("proof-denied"));
            String fixture="const fs=require('fs'),p=require('path'),crypto=require('crypto');const d=p.join(process.env.HOME,'.local/share');fs.mkdirSync(p.join(d,'lark-mcp-nodejs'),{recursive:true});const key=crypto.randomBytes(32),iv=crypto.randomBytes(16),c=crypto.createCipheriv('aes-256-cbc',key,iv);fs.writeFileSync(p.join(d,'aios-feishu-keytar.json'),JSON.stringify({'lark-mcp\\0encryption-key':key.toString('hex')}));fs.writeFileSync(p.join(d,'lark-mcp-nodejs/storage.json'),iv.toString('hex')+':'+c.update(JSON.stringify({tokens:{},clients:{}}),'utf8','hex')+c.final('hex'));";
            check(node(h,k+fixture+"(async()=>{const f=p.join(d,'lark-mcp-nodejs/storage.json'),valid=fs.readFileSync(f);fs.writeFileSync(f,'damaged');let blocked=false;try{await k.getPassword('lark-mcp','encryption-key')}catch{blocked=true}if(!blocked||!fs.existsSync(p.join(d,'aios-feishu-keytar.json')))throw 0;fs.writeFileSync(f,valid);if(!await k.getPassword('lark-mcp','encryption-key'))throw 0;if(fs.existsSync(p.join(d,'aios-feishu-keytar.json')))throw 0;await k.deletePassword('lark-mcp','encryption-key');let denied=false;try{await k.getPassword('lark-mcp','encryption-key')}catch{denied=true}if(!denied)throw 0;fs.unlinkSync(f);console.log('migration')})().catch(()=>process.exit(1))").equals("migration"));
            String stale=fixture.replace("tokens:{}","tokens:{old:{token:'old',expiresAt:1}}");
            check(node(h,k+stale+"(async()=>{const entry=JSON.parse(fs.readFileSync(process.env.AIOS_CLI_ROOT+'/commands.json'))['lark-mcp'];const {authStore}=require(p.join(p.dirname(entry),'auth/store.js'));await authStore.initialize();if(!authStore.isInitializedStorageSuccess||Object.keys(authStore.storageDataCache.tokens).length!==1)throw 0;await authStore.saveToStorage();authStore.destroy();await k.deletePassword('lark-mcp','encryption-key');fs.unlinkSync(p.join(d,'lark-mcp-nodejs/storage.json'));fs.unlinkSync(p.join(d,'lark-mcp-nodejs/storage.json.pre-keystore'));console.log('expiry')})().catch(()=>process.exit(1))").equals("expiry"));
            bridge.close();bridge=null;
            try{node(h,k+"delete process.env.AIOS_CREDENTIAL_SOCKET;k.getPassword('acceptance','node').catch(()=>process.exit(2))");throw new AssertionError();}catch(IOException expected){checks++;}
            out.putString("result",new JSONObject().put("phase",phase).put("checks",checks).put("passed",true).toString());
        }else{
            // Script is installed explicitly by the host for this acceptance, not a production command API.
            String script=new String(Files.readAllBytes(new File(context.getFilesDir(),"cli/feishu-acceptance.cjs").toPath()),StandardCharsets.UTF_8);
            String result=node(new File(context.getFilesDir(),"provider-openai").getPath(),script);
            out.putString("result",result);
        }
        finish(-1,out);
    }catch(Throwable e){StringBuilder trace=new StringBuilder();for(StackTraceElement frame:e.getStackTrace())if(frame.getClassName().startsWith("os.aios")||frame.getClassName().startsWith("android.net"))trace.append(frame.toString()).append(';');out.putString("result","FAIL "+e.getClass().getSimpleName()+" checks="+checks+" diagnostic="+diagnostic+" "+(e.getMessage()!=null&&e.getMessage().matches("(?:check_\\d+|node_exit_\\d+|node_timeout)")?e.getMessage():"")+" "+trace);finish(0,out);}finally{if(bridge!=null)bridge.close();}}
}
