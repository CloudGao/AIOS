#!/usr/bin/env python3
import os
"""Offline data module tests. No phone, deployment, full ROM build or staging."""
from pathlib import Path
import json,subprocess,shutil,argparse,xml.etree.ElementTree as ET
parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--node',help='Host Node binary; Windows node.exe is supported from WSL');args=parser.parse_args()
r=Path(__file__).resolve().parents[2];l=(Path(os.environ.get('AIOS_LINEAGE_ROOT', Path(__file__).resolve().parents[3] / 'lineage')) / '')
w=r/'tools/lineage/state/miniapp-data-tests';w.mkdir(parents=True,exist_ok=True)
j=l/'prebuilts/jdk/jdk21/linux-x86/bin';cp=r/'tools/lineage/state/minutes-policy-test/classes'
assert (cp/'org/json/JSONObject.class').is_file(), 'Existing host org.json required'
results=[]
def run(name,args):
 p=subprocess.run(list(map(str,args)),capture_output=True,text=True);(w/(name+'.log')).write_text(p.stdout+p.stderr);print(name,p.returncode);print((p.stdout+p.stderr)[-5000:]);results.append({'name':name,'exit_code':p.returncode});return p.returncode
files=[r/'android/miniapp/src/os/aios/miniapp'/name for name in ['DataContract.java','DataRequests.java']]+[r/'tests/miniapp/DataAccessTest.java']
if run('compile',[j/'javac','-encoding','UTF-8','-cp',cp,'-d',w,*files])==0:run('ledger',[j/'java','-cp',str(w)+':'+str(cp),'os.aios.miniapp.DataAccessTest'])
node=args.node or shutil.which('node') or shutil.which('node.exe');assert node,'Pass --node with the existing host Node.js binary'
def nodepath(path):return subprocess.check_output(['wslpath','-w',str(path)],text=True).strip() if str(node).endswith('.exe') else path
run('sdk',[node,nodepath(r/'tests/miniapp/data-sdk-test.cjs'),nodepath(r/'android/miniapp/assets/ling.js')])
run('worker',[node,nodepath(r/'tests/miniapp/data-worker-test.cjs'),nodepath(r/'android/miniapp/src/os/aios/miniapp/DataAccess.java')])
run('calendar-syntax',[node,'--check',nodepath(r/'examples/miniapps/ling-calendar/app.js')])
for app in ['ling-calendar','daily-news-digest']:
 run(app+'-data-syntax',[node,'--check',nodepath(r/'examples/miniapps'/app/'data-access.js')])
keys=[]
for locale in ['values','values-zh-rCN','values-zh-rTW']:
 strings=ET.parse(r/'android/miniapp/res'/locale/'data_access.xml').getroot();keys.append({s.attrib['name'] for s in strings});assert all(s.text and '%' not in s.text for s in strings)
assert keys[0]==keys[1]==keys[2];results.append({'name':'resource-parity','exit_code':0})
(w/'results.json').write_text(json.dumps(results,indent=2)+'\n')
raise SystemExit(int(any(v['exit_code'] for v in results)))
