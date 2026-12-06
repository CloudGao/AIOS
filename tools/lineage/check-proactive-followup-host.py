"""Source/resource contract audit. Does not build or contact devices."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[2]
for module in ('agent','automation','core-services'):
    docs=[]
    for folder in ('values','values-zh-rCN','values-zh-rTW'):
        tree=ET.parse(root/f'android/{module}/res/{folder}/proactive_followup.xml')
        docs.append({x.attrib['name']: ''.join(x.itertext()) for x in tree.getroot()})
    assert docs[0].keys()==docs[1].keys()==docs[2].keys(),module
    for name in docs[0]:
        placeholders=[re.findall(r'%[0-9]+\$[sd]',d[name]) for d in docs]
        assert placeholders[0]==placeholders[1]==placeholders[2],(module,name)
assert 'FollowupPanel.java' in (root/'android/automation/Android.bp').read_text()
assert 'ProactiveFollowupAcceptance.java' in (root/'tools/lineage/build-event-assistant-tests.py').read_text()
assert 'followup.create' in (root/'android/codex-runtime/workspace/skills/interfaces/aios-scheduler/SKILL.md').read_text()
print('Follow-up resource and source contracts passed; no runtime or device validation implied.')
