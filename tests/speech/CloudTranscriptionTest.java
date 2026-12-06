package os.aios.codex;
import java.net.*;
import java.io.*;
import javax.net.ssl.*;
import org.json.*;
import java.util.concurrent.*;
public class CloudTranscriptionTest {
 static Fake last;static int status=200,opens;static String response="{\"text\":\"打开 AIOS\"}";static boolean block;
 static class Fake extends HttpsURLConnection {
  ByteArrayOutputStream sent=new ByteArrayOutputStream();volatile boolean disconnected;CountDownLatch entered=new CountDownLatch(1);
  Fake(URL url){super(url);}
  public String getCipherSuite(){return "test";}public java.security.cert.Certificate[] getLocalCertificates(){return null;}public java.security.cert.Certificate[] getServerCertificates(){return null;}
  public void connect(){}public boolean usingProxy(){return false;}public void disconnect(){disconnected=true;}
  public OutputStream getOutputStream(){return sent;}
  public int getResponseCode()throws IOException{entered.countDown();long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);while(block&&!disconnected&&System.nanoTime()<end){try{Thread.sleep(5);}catch(Exception e){throw new IOException(e);}}if(disconnected)throw new IOException("cancelled");return status;}
  public InputStream getInputStream(){return new ByteArrayInputStream(response.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
 }
 static JSONObject request()throws Exception{return new JSONObject().put("id",java.util.UUID.randomUUID().toString()).put("pcm",java.util.Base64.getEncoder().encodeToString(new byte[6400])).put("language","zh").put("words",new JSONArray().put("AIOS").put("飞书"));}
 static JSONObject send(JSONObject p)throws Exception{return CloudTranscription.transcribe(new android.content.Context(),"test-key-not-real",p);}
 static void require(boolean yes){if(!yes)throw new AssertionError();}
 public static void main(String[] args)throws Exception{
  URL.setURLStreamHandlerFactory(protocol->protocol.equals("https")?new URLStreamHandler(){protected URLConnection openConnection(URL u){opens++;last=new Fake(u);return last;}protected URLConnection openConnection(URL u,Proxy p){return openConnection(u);}}:null);
  require(send(request()).getString("text").equals("打开 AIOS"));
  String body=last.sent.toString(java.nio.charset.StandardCharsets.UTF_8);
  require(body.contains("name=\"model\"\r\n\r\ngpt-transcribe")&&body.contains("name=\"keywords[]\"\r\n\r\n飞书")&&body.contains("name=\"languages[]\"\r\n\r\nzh")&&body.contains("filename=\"speech.wav\""));
  require(last.getURL().toString().equals("https://api.openai.com/v1/audio/transcriptions")&&!last.getInstanceFollowRedirects());
  require(last.getRequestProperty("Authorization").equals("Bearer test-key-not-real")&&!body.contains("test-key-not-real"));
  require(last.disconnected&&last.getConnectTimeout()==10000&&last.getReadTimeout()==30000);
  int before=opens;JSONObject bad=request().put("words",new JSONArray().put("a\r\nb"));require(send(bad).getString("error_code").equals("invalid")&&opens==before);
  require(send(request().put("pcm","AA==")).getString("error_code").equals("invalid")&&opens==before);
  JSONObject cancelled=request();CloudTranscription.cancel(cancelled.getString("id"));require(send(cancelled).getString("error_code").equals("cancelled")&&opens==before);
  for(int code:new int[]{401,403,429,404,302,500}){status=code;before=opens;String expected=code==401||code==403?"auth":code==429?"quota":code==404?"model":"network";require(send(request()).getString("error_code").equals(expected)&&opens==before+1);}
  status=200;response="x".repeat(65537);require(send(request()).getString("error_code").equals("invalid"));response="not json";require(send(request()).getString("error_code").equals("network"));response="{\"text\":\"ok\"}";
  block=true;JSONObject running=request();CompletableFuture<JSONObject> pending=CompletableFuture.supplyAsync(()->{try{return send(running);}catch(Exception e){throw new RuntimeException(e);}});
  long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(2);while((last.disconnected||last.entered.getCount()!=0)&&System.nanoTime()<deadline)Thread.sleep(5);
  require(!last.disconnected&&last.entered.getCount()==0);CloudTranscription.cancel(running.getString("id"));require(pending.get(2,TimeUnit.SECONDS).getString("error_code").equals("cancelled"));block=false;
  require(send(request()).getString("text").equals("ok"));
  System.out.println("PASS request fields, WAV upload, credential boundary, invalid inputs, cancellation before/during upload, HTTP errors, response bounds, no retry, resource recovery");
 }
}
