"""Check Android link scope, OS intent entry points and the default NFC route."""
from pathlib import Path
import xml.etree.ElementTree as ET

main = Path(__file__).resolve().parents[1] / 'android/app/src/main'
src = main / 'java/app/twinwave'
android = '{http://schemas.android.com/apk/res/android}'
manifest = ET.parse(main / 'AndroidManifest.xml')
paths = {}
for activity in manifest.findall("./application/activity"):
    for f in activity.findall("intent-filter"):
        data = [x.attrib for x in f.findall('data')]
        if not any(x.get(android+'scheme') in ['http', 'https'] for x in data):
            continue
        assert data == [{android+'scheme':'https', android+'host':'*.here.now',
                        android+'path':'/twinwave/tap'}], data
        assert f.get(android+'autoVerify') != 'true'
        name = activity.get(android+'name')
        assert name not in paths
        paths[name] = f.find('action').get(android+'name')
        if name == '.BrowserTapActivity':
            assert {x.get(android+'name') for x in f.findall('category')} == {
                'android.intent.category.DEFAULT','android.intent.category.BROWSABLE'}
assert paths == {'.BrowserTapActivity':'android.intent.action.VIEW',
                 '.LegacyAppTapActivity':'android.nfc.action.NDEF_DISCOVERED',
                 '.AppTapActivity':'android.nfc.action.NDEF_DISCOVERED'}
core = (src / 'core/TapLinks.kt').read_text()
assert 'DOMAIN="*.here.now"' in core and 'PATH="/twinwave/tap"' in core
assert '/twinwave/tap' in (main / 'assets/exchange.html').read_text()
assert 'Type4Tag.browser(invite,read)' in (src/'WaveModel.kt').read_text()
assert 'exchange.browserTag' in (src/'core/StandbyGate.kt').read_text()
assert not any('nfc-app-first' in p.read_text() for p in src.rglob('*.kt'))
print('Checked automatic route, exact app URL filters, foreground and standby tags')
