package os.aios.agent;

import android.app.Activity;
import android.os.Bundle;
import android.content.Context;
import android.widget.*;
import android.text.InputType;

/** Explicit opt-in; the existing host recognizer remains the default. */
public final class SpeechSettingsActivity extends Activity {
    private RadioGroup mode;
    private EditText words;
    static android.content.SharedPreferences prefs(Context c){return c.getSharedPreferences("assistant_speech",0);}
    static boolean cloud(Context c){return prefs(c).getBoolean("cloud",false);}
    static String words(Context c){return prefs(c).getString("words","");}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);setTitle(R.string.speech_settings_title);
        ScrollView scroll=new ScrollView(this);LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        int pad=(int)(20*getResources().getDisplayMetrics().density);body.setPaddingRelative(pad,pad,pad,pad);scroll.addView(body);setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener((v,insets)->{
            android.graphics.Insets safe=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()|android.view.WindowInsets.Type.ime());
            v.setPadding(safe.left,safe.top,safe.right,safe.bottom);return insets;
        });scroll.requestApplyInsets();
        TextView title=new TextView(this);title.setText(R.string.speech_settings_title);title.setTextSize(24);body.addView(title);
        mode=new RadioGroup(this);
        RadioButton original=new RadioButton(this);original.setId(101);original.setText(R.string.speech_original);mode.addView(original);
        RadioButton remote=new RadioButton(this);remote.setId(102);remote.setText(R.string.speech_cloud);mode.addView(remote);body.addView(mode);
        mode.check((state==null?cloud(this):state.getBoolean("cloud"))?102:101);
        TextView info=new TextView(this);info.setText(R.string.speech_cloud_info);body.addView(info);
        TextView label=new TextView(this);label.setText(R.string.speech_words_title);label.setPaddingRelative(0,pad,0,0);label.setLabelFor(103);body.addView(label);
        words=new EditText(this);words.setId(103);words.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        words.setMinLines(4);words.setGravity(android.view.Gravity.TOP|android.view.Gravity.START);words.setHint(R.string.speech_words_hint);
        words.setText(state==null?words(this):state.getString("words",""));body.addView(words);
        TextView limit=new TextView(this);limit.setText(R.string.speech_words_info);body.addView(limit);
        Button save=new Button(this);save.setText(R.string.speech_save);body.addView(save);
        save.setOnClickListener(v->{try{
            String normalized=SpeechWords.normalize(words.getText().toString());
            if(!prefs(this).edit().putBoolean("cloud",mode.getCheckedRadioButtonId()==102).putString("words",normalized).commit())throw new IllegalStateException();
            Toast.makeText(this,R.string.speech_saved,Toast.LENGTH_SHORT).show();finish();
        }catch(IllegalArgumentException invalid){words.setError(getString(R.string.speech_words_invalid));}
         catch(Exception failure){Toast.makeText(this,R.string.speech_save_failed,Toast.LENGTH_LONG).show();}});
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putBoolean("cloud",mode.getCheckedRadioButtonId()==102);state.putString("words",words.getText().toString());}
}
