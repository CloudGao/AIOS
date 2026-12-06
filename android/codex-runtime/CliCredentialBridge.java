package os.aios.codex;

import android.content.Context;
import android.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import org.json.*;

/** Abstract local socket: same UID only, with a memory-only server proof for the Node client. */
final class CliCredentialBridge implements AutoCloseable {
    static volatile CliCredentialBridge current;
    final LocalServerSocket server;
    final String name,token;
    final CliCredentialStore store;
    final Context context;
    final ExecutorService clients=Executors.newFixedThreadPool(2);
    final java.util.Set<LocalSocket> sockets=ConcurrentHashMap.newKeySet();
    volatile boolean closed;
    CliCredentialBridge(Context c)throws Exception{
        context=c;store=new CliCredentialStore(c);name="aios_cli_credentials_"+android.os.Process.myUid()+"_"+java.util.UUID.randomUUID();
        byte[] nonce=new byte[32];new java.security.SecureRandom().nextBytes(nonce);token=android.util.Base64.encodeToString(nonce,android.util.Base64.NO_WRAP);
        server=new LocalServerSocket(name);current=this;
        Thread listener=new Thread(this::listen,"cli-keystore");listener.setDaemon(true);listener.start();
    }
    static void environment(java.util.Map<String,String> env){CliCredentialBridge bridge=current;
        if(bridge==null||bridge.closed){env.remove("AIOS_CREDENTIAL_SOCKET");env.remove("AIOS_CREDENTIAL_TOKEN");}
        else{env.put("AIOS_CREDENTIAL_SOCKET",bridge.name);env.put("AIOS_CREDENTIAL_TOKEN",bridge.token);}}
    private static String line(InputStream in,int limit)throws Exception{ByteArrayOutputStream bytes=new ByteArrayOutputStream();int b;
        while((b=in.read())!=-1&&b!=10){if(bytes.size()>=limit)throw new IOException();bytes.write(b);}if(b!=10)throw new IOException();return bytes.toString(StandardCharsets.UTF_8);}
    private void listen(){while(!closed)try{
        LocalSocket s=server.accept();if(s.getPeerCredentials().getUid()!=android.os.Process.myUid()){s.close();continue;}
        if(sockets.size()>=8){s.close();continue;}sockets.add(s);
        try{clients.execute(()->handle(s));}catch(RejectedExecutionException e){sockets.remove(s);s.close();}
    }catch(IOException e){if(!closed)close();}}
    private void handle(LocalSocket s){try(LocalSocket socket=s){
        socket.setSoTimeout(10000);JSONObject response;
        try{InputStream in=socket.getInputStream();String challenge=new JSONObject(line(in,4096)).getString("challenge");if(!challenge.matches("[a-f0-9]{64}"))throw new IOException();
            javax.crypto.Mac mac=javax.crypto.Mac.getInstance("HmacSHA256");mac.init(new javax.crypto.spec.SecretKeySpec(token.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            String proof=android.util.Base64.encodeToString(mac.doFinal(challenge.getBytes(StandardCharsets.UTF_8)),android.util.Base64.NO_WRAP);
            socket.getOutputStream().write((new JSONObject().put("proof",proof)+"\n").getBytes(StandardCharsets.UTF_8));
            Object result=store.call(new JSONObject(line(in,128*1024)));
            response=new JSONObject().put("ok",true).put("result",result);
        }catch(Exception e){response=new JSONObject().put("ok",false).put("error",context.getString(R.string.cli_credentials_unavailable));}
        socket.getOutputStream().write((response+"\n").getBytes(StandardCharsets.UTF_8));
    }catch(Exception ignored){}finally{sockets.remove(s);}}
    public void close(){closed=true;if(current==this)current=null;try{server.close();}catch(Exception ignored){}
        for(LocalSocket socket:sockets)try{socket.close();}catch(Exception ignored){}clients.shutdownNow();}
}
