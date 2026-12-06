package os.aios.codex;

import android.content.Context;
import android.util.Base64;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

/** Official transcription only; credentials stay in Runtime, never in an Agent response. */
final class CloudTranscription {
    private static final ConcurrentHashMap<String,HttpsURLConnection> active=new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String,Long> cancelled=new ConcurrentHashMap<>();
    private static final Semaphore slots=new Semaphore(2);
    private static boolean cancelled(String id){return cancelled.containsKey(id);}
    static void cancel(String id){
        if(!id.matches("[0-9a-f-]{36}"))return;
        long now=android.os.SystemClock.elapsedRealtime();cancelled.entrySet().removeIf(e->now-e.getValue()>120_000);
        if(cancelled.size()<256)cancelled.put(id,now);
        HttpsURLConnection connection=active.get(id);if(connection!=null)connection.disconnect();
    }
    static JSONObject transcribe(Context context,String key,JSONObject request)throws Exception {
        String id=request.getString("id");if(!id.matches("[0-9a-f-]{36}"))return error("invalid");
        if(cancelled(id)||!slots.tryAcquire())return error("cancelled");
        HttpsURLConnection connection=null;java.util.Timer timer=null;
        try{
            String encoded=request.getString("pcm");if(encoded.length()>1_280_000)return error("invalid");
            byte[] pcm=Base64.decode(encoded,Base64.NO_WRAP);if(pcm.length<6400||pcm.length>960000||(pcm.length&1)!=0)return error("invalid");
            JSONArray words=request.optJSONArray("words");if(words==null)words=new JSONArray();if(words.length()>64)return error("invalid");
            String boundary="aios-"+java.util.UUID.randomUUID();ByteArrayOutputStream body=new ByteArrayOutputStream();
            field(body,boundary,"model","gpt-transcribe");
            String language=request.optString("language");if(language.matches("[a-z]{2,3}"))field(body,boundary,"languages[]",language);
            int total=0;
            for(int i=0;i<words.length();i++){
                String word=words.getString(i);total+=word.length();
                if(word.isBlank()||word.codePointCount(0,word.length())>64||total>2048||word.indexOf('<')>=0||word.indexOf('>')>=0||word.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))return error("invalid");
                field(body,boundary,"keywords[]",word);
            }
            body.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.write(SpeechWav.encode(pcm));body.write(("\r\n--"+boundary+"--\r\n").getBytes(StandardCharsets.UTF_8));
            Proxy proxy=Proxy.NO_PROXY;String proxyUrl=AndroidNetwork.proxyUrl(context);
            if(!proxyUrl.isEmpty()){URI uri=new URI(proxyUrl);proxy=new Proxy(Proxy.Type.HTTP,new InetSocketAddress(uri.getHost(),uri.getPort()));}
            connection=(HttpsURLConnection)new URL("https://api.openai.com/v1/audio/transcriptions").openConnection(proxy);
            if(active.putIfAbsent(id,connection)!=null)return error("duplicate");
            if(cancelled(id))return error("cancelled");
            final HttpsURLConnection job=connection;timer=new java.util.Timer(true);timer.schedule(new java.util.TimerTask(){public void run(){job.disconnect();}},45_000);
            connection.setConnectTimeout(10_000);connection.setReadTimeout(30_000);connection.setInstanceFollowRedirects(false);connection.setUseCaches(false);
            connection.setRequestMethod("POST");connection.setDoOutput(true);connection.setRequestProperty("Authorization","Bearer "+key);
            connection.setRequestProperty("Content-Type","multipart/form-data; boundary="+boundary);connection.setRequestProperty("Accept","application/json");
            byte[] payload=body.toByteArray();connection.setFixedLengthStreamingMode(payload.length);
            if(cancelled(id))return error("cancelled");
            try(OutputStream out=connection.getOutputStream()){out.write(payload);}
            int status=connection.getResponseCode();if(status!=200)return error(status==401||status==403?"auth":status==429?"quota":status==404?"model":"network");
            byte[] bytes;try(InputStream in=connection.getInputStream()){bytes=in.readNBytes(65537);}if(bytes.length>65536)return error("invalid");
            String text=new JSONObject(new String(bytes,StandardCharsets.UTF_8)).getString("text");
            if(cancelled(id))return error("cancelled");if(text.length()>16000)return error("invalid");
            return new JSONObject().put("text",text);
        }catch(Exception failure){return error(cancelled(id)?"cancelled":"network");}
        finally{if(timer!=null)timer.cancel();if(connection!=null){active.remove(id,connection);connection.disconnect();}slots.release();}
    }
    private static JSONObject error(String code)throws JSONException{return new JSONObject().put("error_code",code);}
    private static void field(OutputStream out,String boundary,String name,String value)throws IOException{
        out.write(("--"+boundary+"\r\nContent-Disposition: form-data; name=\""+name+"\"\r\n\r\n"+value+"\r\n").getBytes(StandardCharsets.UTF_8));
    }
}
