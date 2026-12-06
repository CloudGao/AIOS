import os
from pathlib import Path
import subprocess,re,xml.etree.ElementTree as ET
r=Path(__file__).resolve().parents[2];out=r/'tools/lineage/state/speech-settings';out.mkdir(parents=True,exist_ok=True)
j=(Path(os.environ.get('AIOS_LINEAGE_ROOT', Path(__file__).resolve().parents[3] / 'lineage')) / 'prebuilts/jdk/jdk21/linux-x86/bin')
sdk=(Path(os.environ.get('AIOS_LINEAGE_ROOT', Path(__file__).resolve().parents[3] / 'lineage')) / 'prebuilts/sdk/current/public/android.jar')
failures=[]
def check(name,fn):
 try:fn();print('PASS',name)
 except Exception as e:failures.append(name);print('FAIL',name,str(e)[:1600])
def run(*args):subprocess.run(list(map(str,args)),check=True,capture_output=True,text=True)
def file(name,text):
 p=out/name;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(text);return p
words_test=file('SpeechWordsTest.java','''package os.aios.agent;
public class SpeechWordsTest {
 static void equal(String a,String b){if(!a.equals(b))throw new AssertionError(a);}
 static void reject(String s){try{SpeechWords.normalize(s);throw new AssertionError("accepted");}catch(IllegalArgumentException expected){}}
 public static void main(String[] args){
 equal(SpeechWords.normalize("  AIOS\\nCodex\\r\\nAIOS\\n\\n 飞书  "),"AIOS\\nCodex\\n飞书");
 equal(SpeechWords.normalize(" e\\u0301\\né"),"é");
 equal(SpeechWords.normalize(""),"");
 reject("<bad>");reject("a\\tb");reject("a\\u202eb");reject("x".repeat(65));reject("x".repeat(8193));
 StringBuilder good=new StringBuilder();for(int i=0;i<64;i++)good.append("term"+i+"\\n");
 if(SpeechWords.normalize(good.toString()).split("\\n").length!=64)throw new AssertionError();
 reject(good+"term65");
 StringBuilder big=new StringBuilder();for(int i=0;i<64;i++)big.append("x".repeat(40)+i+"\\n");reject(big.toString());
 System.out.println("Vocabulary boundaries passed");
 }}''')
wav_test=file('SpeechWavTest.java','''package os.aios.codex;
public class SpeechWavTest {
 public static void main(String[] args){
 byte[] pcm={0,0,-1,127,0,-128};byte[] wav=SpeechWav.encode(pcm);
 java.nio.ByteBuffer b=java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN);
 if(wav.length!=50||b.getInt(0)!=0x46464952||b.getInt(4)!=42||b.getInt(8)!=0x45564157||b.getInt(16)!=16||b.getShort(20)!=1||b.getShort(22)!=1||b.getInt(24)!=16000||b.getInt(28)!=32000||b.getShort(32)!=2||b.getShort(34)!=16||b.getInt(40)!=6)throw new AssertionError();
 if(!java.util.Arrays.equals(pcm,java.util.Arrays.copyOfRange(wav,44,wav.length)))throw new AssertionError();
 if(SpeechWav.encode(new byte[960000]).length!=960044)throw new AssertionError();
 for(int length:new int[]{1,960002})try{SpeechWav.encode(new byte[length]);throw new AssertionError();}catch(IllegalArgumentException expected){}
 System.out.println("WAV framing and limits passed");
 }}''')
def pure_tests():
 run(j/'javac','-d',out/'pure',r/'android/agent/SpeechWords.java',r/'android/codex-runtime/SpeechWav.java',words_test,wav_test)
 for cls in ['os.aios.agent.SpeechWordsTest','os.aios.codex.SpeechWavTest']:run(j/'java','-cp',out/'pure',cls)
check('vocabulary and WAV executable contracts',pure_tests)
def resources():
 maps=[]
 for locale in ['values','values-zh','values-b+zh+Hant']:
  maps.append({n.attrib['name']:n.text or '' for n in ET.parse(r/'android/agent/res'/locale/'speech_settings.xml').getroot()})
 assert maps[0].keys()==maps[1].keys()==maps[2].keys()
 for key in maps[0]:
  assert all(m[key] for m in maps)
  assert len({tuple(re.findall(r'%\d*\$?[sd]',m[key])) for m in maps})==1
check('three-language resources and placeholders',resources)
def sdk_compile():
 sources=[r/'android/agent'/s for s in ['SpeechSettingsActivity.java','SpeechWords.java','CloudSpeechInput.java']]+[r/'android/codex-runtime'/s for s in ['CloudTranscription.java','SpeechWav.java']]
 names=set(re.findall(r'R.string.(\w+)', '\n'.join(p.read_text() for p in sources)))
 stubs=[file('stubs/os/aios/agent/R.java','package os.aios.agent; final class R {static class string {'+''.join('static final int '+n+'='+str(i+1)+';' for i,n in enumerate(sorted(names)))+'}}'),
 file('stubs/os/aios/agent/AssistantLocale.java','package os.aios.agent; final class AssistantLocale {static java.util.Locale systemLocale(android.content.Context c){return java.util.Locale.ENGLISH;}}'),
 file('stubs/os/aios/agent/CodexAccountClient.java','package os.aios.agent; final class CodexAccountClient implements AutoCloseable {CodexAccountClient(android.content.Context c){} org.json.JSONObject call(org.json.JSONObject q)throws Exception{return q;} public void close(){}}'),
 file('stubs/os/aios/codex/AndroidNetwork.java','package os.aios.codex; final class AndroidNetwork {static String proxyUrl(android.content.Context c){return "";}}')]
 try:run(j/'javac','-cp',sdk,'-d',out/'android',*sources,*stubs)
 except subprocess.CalledProcessError as e:raise RuntimeError(e.stderr)
check('new production classes compile against Android SDK (collaborator stubs)',sdk_compile)
def wiring():
 runtime=(r/'android/codex-runtime/RuntimeService.java').read_text();activity=(r/'android/agent/AssistantActivity.java').read_text()
 guard=re.search(r'if\(\(account\|\|(.+?)\)\&\&!trusted\)throw new SecurityException',runtime)
 assert guard and 'q.optString("op").startsWith("speech/")' in guard.group(1)
 assert runtime.index('op.equals("speech/transcribe")')<runtime.index('CodexProcess p=child;if(p==null')
 assert 'SpeechSettingsActivity.cloud(this)' in activity
 assert 'cloudSpeech.close();if(started&&!finished)' in activity
 assert 'cloudSpeech.stop()' in activity
 assert '.SpeechSettingsActivity' in (r/'android/agent/AndroidManifest.xml').read_text()
 assert 'SpeechSettingsActivity.class' in (r/'android/agent/MainActivity.java').read_text()
 settings=(r/'android/agent/SpeechSettingsActivity.java').read_text()
 assert 'getBoolean("cloud",false)' in settings and 'onSaveInstanceState' in settings
 cloud=(r/'android/codex-runtime/CloudTranscription.java').read_text()
 assert 'setInstanceFollowRedirects(false)' in cloud and 'keywords[]' in cloud and '45_000' in cloud
check('default, IPC protection and entry wiring static review',wiring)
def diff():run('git','-C',r,'diff','--check','--','android/agent/AssistantActivity.java','android/agent/MainActivity.java','android/agent/AndroidManifest.xml','android/codex-runtime/RuntimeService.java','docs/DESIGN.md','docs/ARCHITECTURE.md')
check('touched tracked files diff whitespace',diff)
check('mock HTTP transcription contracts',lambda:run('python3',r/'tests/speech/run-http.py'))
print('RESULT', 'FAILED: '+', '.join(failures) if failures else 'all host checks passed')
raise SystemExit(bool(failures))
