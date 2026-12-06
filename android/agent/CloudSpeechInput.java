package os.aios.agent;

import android.content.Context;
import android.media.*;
import android.os.*;
import android.util.Base64;
import org.json.*;
import java.io.ByteArrayOutputStream;

/** Foreground-activity capture only. Stopping the activity cancels, never sends a late result. */
final class CloudSpeechInput implements AutoCloseable {
    interface Listener {void level(float value);void processing();void result(String text);void error(int resource);}
    private final Context context;
    private final Listener listener;
    private final boolean held;
    private final String id=java.util.UUID.randomUUID().toString(),language,words;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final CodexAccountClient client;
    private volatile boolean stopped,cancelled,uploaded;
    private volatile AudioRecord recorder;
    CloudSpeechInput(Context context,boolean held,Listener listener){
        this.context=context;this.held=held;this.listener=listener;client=new CodexAccountClient(context);
        language=AssistantLocale.systemLocale(context).getLanguage();words=SpeechSettingsActivity.words(context);
    }
    void start(){new Thread(this::run,"AIOS-cloud-speech").start();}
    void stop(){stopped=true;}
    private void post(Runnable action){main.post(()->{if(!cancelled)action.run();});}
    private void run(){
        AudioRecord input=null;
        PowerManager.WakeLock wake=context.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"AIOS:CloudSpeech");
        try{
            wake.acquire(100_000);
            if(cancelled)return;if(stopped){post(()->listener.error(R.string.assistant_could_not_hear_you_please_try_again_30d5b));return;}
            int minimum=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(minimum<=0)throw new IllegalStateException();
            input=new AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                .setBufferSizeInBytes(Math.max(8192,minimum)).build();
            recorder=input;if(cancelled)return;if(stopped){post(()->listener.error(R.string.assistant_could_not_hear_you_please_try_again_30d5b));return;}
            input.startRecording();if(input.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IllegalStateException();
            ByteArrayOutputStream pcm=new ByteArrayOutputStream();short[] block=new short[512];
            long voiced=0,silence=0,total=0;boolean heard=false;long began=SystemClock.elapsedRealtime();
            // Energy endpointing is only for tap-to-talk. Hold-to-talk ends on release.
            while(!cancelled&&!stopped&&total<16000*30&&SystemClock.elapsedRealtime()-began<32000){
                int n=input.read(block,0,Math.min(block.length,(int)(16000*30-total)),AudioRecord.READ_NON_BLOCKING);
                if(n<0)throw new IllegalStateException();if(n==0){Thread.sleep(10);continue;}
                double power=0;for(int i=0;i<n;i++){power+=(double)block[i]*block[i];pcm.write(block[i]&255);pcm.write((block[i]>>8)&255);}
                float db=(float)(20*Math.log10(Math.sqrt(power/n)/32768+1e-6));post(()->listener.level(db));total+=n;
                if(db>-45){voiced+=n;silence=0;if(voiced>=3200)heard=true;}else{silence+=n;if(!heard)voiced=0;}
                if(!held&&((heard&&silence>=24000)||(!heard&&total>=112000)))break;
            }
            input.stop();input.release();input=null;recorder=null;
            if(cancelled)return;
            if(!stopped&&total<16000*30&&SystemClock.elapsedRealtime()-began>=32000){post(()->listener.error(R.string.speech_capture_failed));return;}
            if(total>=16000*30){post(()->listener.error(R.string.speech_too_long));return;}
            if(total<3200||!heard){post(()->listener.error(R.string.assistant_could_not_hear_you_please_try_again_30d5b));return;}
            post(listener::processing);
            JSONArray hints=new JSONArray();for(String word:SpeechWords.normalize(words).split("\n"))if(!word.isEmpty())hints.put(word);
            JSONObject params=new JSONObject().put("id",id).put("pcm",Base64.encodeToString(pcm.toByteArray(),Base64.NO_WRAP)).put("words",hints).put("language",language);
            if(cancelled)return;uploaded=true;
            JSONObject result=client.call(new JSONObject().put("op","speech/transcribe").put("params",params));
            String error=result.optString("error_code"),text=result.optString("text").trim();
            if(!error.isEmpty()){int resource=error.equals("key")?R.string.speech_key_missing:error.equals("auth")?R.string.speech_auth_failed:error.equals("quota")?R.string.speech_quota:error.equals("model")?R.string.speech_model_unavailable:R.string.speech_request_failed;post(()->listener.error(resource));}
            else if(text.isEmpty())post(()->listener.error(R.string.assistant_could_not_hear_you_please_try_again_30d5b));
            else post(()->listener.result(text));
        }catch(SecurityException denied){post(()->listener.error(R.string.assistant_please_allow_microphone_access_2f5ee));}
        catch(Exception failure){post(()->listener.error(uploaded?R.string.speech_request_failed:R.string.speech_capture_failed));}
        finally{recorder=null;if(input!=null){try{input.stop();}catch(Exception ignored){}input.release();}if(wake.isHeld())wake.release();client.close();}
    }
    @Override public void close(){
        if(cancelled)return;cancelled=true;stopped=true;main.removeCallbacksAndMessages(null);
        // A cancelled ID also covers a cancel arriving before the HTTP job registers.
        if(uploaded)new Thread(()->{try(CodexAccountClient cancel=new CodexAccountClient(context)){
            cancel.call(new JSONObject().put("op","speech/cancel").put("params",new JSONObject().put("id",id)));
        }catch(Exception ignored){}},"AIOS-cancel-speech").start();
    }
}
