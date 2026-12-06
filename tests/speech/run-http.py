import os
from pathlib import Path
import subprocess
r=Path(__file__).resolve().parents[2];out=r/'tools/lineage/state/speech-settings/http';out.mkdir(parents=True,exist_ok=True)
def stub(path,text):
 p=out/path;p.parent.mkdir(parents=True,exist_ok=True);p.write_text(text);return p
sources=[stub('android/content/Context.java','package android.content; public class Context {}'),
stub('android/os/SystemClock.java','package android.os; public class SystemClock {public static long elapsedRealtime(){return System.nanoTime()/1000000;}}'),
stub('android/util/Base64.java','package android.util; public class Base64 {public static final int NO_WRAP=2;public static byte[] decode(String s,int flags){return java.util.Base64.getDecoder().decode(s);}}'),
stub('os/aios/codex/AndroidNetwork.java','package os.aios.codex; class AndroidNetwork {static String proxyUrl(android.content.Context c){return "";}}'),
stub('android/annotation/SystemApi.java','package android.annotation; public @interface SystemApi {Client client();enum Client{MODULE_LIBRARIES}}'),
stub('android/compat/annotation/UnsupportedAppUsage.java','package android.compat.annotation; public @interface UnsupportedAppUsage {}')]
for name in ['NonNull','Nullable']:
 sources.append(stub('libcore/util/'+name+'.java','package libcore.util; @java.lang.annotation.Target({java.lang.annotation.ElementType.TYPE_USE,java.lang.annotation.ElementType.METHOD,java.lang.annotation.ElementType.FIELD,java.lang.annotation.ElementType.PARAMETER}) public @interface '+name+' {}'))
sources+=list((Path(os.environ.get('AIOS_LINEAGE_ROOT', Path(__file__).resolve().parents[3] / 'lineage')) / 'libcore/json/src/main/java/org/json').glob('*.java'))
sources += [r/'android/codex-runtime/CloudTranscription.java',r/'android/codex-runtime/SpeechWav.java',r/'tests/speech/CloudTranscriptionTest.java']
j=(Path(os.environ.get('AIOS_LINEAGE_ROOT', Path(__file__).resolve().parents[3] / 'lineage')) / 'prebuilts/jdk/jdk21/linux-x86/bin')
subprocess.run([str(j/'javac'),'-d',str(out/'classes')]+list(map(str,sources)),check=True)
subprocess.run([str(j/'java'),'-cp',str(out/'classes'),'os.aios.codex.CloudTranscriptionTest'],check=True)
