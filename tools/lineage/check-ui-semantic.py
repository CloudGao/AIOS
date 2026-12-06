#!/usr/bin/env python3
import os
"""Offline shared UI regression; no device access or ROM staging."""
from pathlib import Path
import subprocess, json, shutil, xml.etree.ElementTree as ET
r=Path(__file__).resolve().parents[2];l=(Path(os.environ.get('AIOS_LINEAGE_ROOT', Path(__file__).resolve().parents[3] / 'lineage')) / '')
work=r/'tools/lineage/state/ui-semantic-tests';work.mkdir(parents=True,exist_ok=True)
j=l/'prebuilts/jdk/jdk21/linux-x86/bin';cp=r/'tools/lineage/state/minutes-policy-test/classes'
assert (cp/'org/json/JSONObject.class').is_file(), 'Existing Android org.json host classes required'
files=[r/'android/agent'/f for f in ['UiSemanticTree.java','UiObservationFrame.java','UiObservationRecovery.java','UiActionReadback.java']]+[r/'tests/agent'/f for f in ['UiSemanticTreeTest.java','UiObservationReliabilityTest.java','UiActionReadbackTest.java']]
records=[]
def run(name,args):
 p=subprocess.run(list(map(str,args)),capture_output=True,text=True);(work/(name+'.log')).write_text(p.stdout+p.stderr);records.append({'step':name,'exit_code':p.returncode});print(name,p.returncode);print((p.stdout+p.stderr)[-4000:]);return p.returncode
if run('compile',[j/'javac','-encoding','UTF-8','-cp',cp,'-d',work,*files])==0:
 for test in ['UiSemanticTreeTest','UiObservationReliabilityTest','UiActionReadbackTest']:run(test,[j/'java','-cp',str(work)+':'+str(cp),'os.aios.agent.'+test])
resources=[]
for locale in ['values','values-zh-rCN','values-zh-rTW']:
 entries={v.attrib['name']:v.text for v in ET.parse(r/'android/agent/res'/locale/'ui_semantic.xml').getroot()};assert entries.get('ui_semantic_invalid_request');resources.append(set(entries))
assert all(keys==resources[0] for keys in resources)
records.append({'step':'en-zhCN-zhTW-resource-keys','exit_code':0})
(work/'results.json').write_text(json.dumps(records,indent=2))
raise SystemExit(int(any(item['exit_code'] for item in records)))
