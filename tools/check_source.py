"""Dependency-free smoke checks. Run alongside the Android and Flutter test jobs."""
from pathlib import Path
import hashlib
import re
import sqlite3
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[1]
main = root / 'app/src/main'
src = main / 'java/com/example'
for f in main.rglob('*.xml'):
    ET.parse(f)
android = '{http://schemas.android.com/apk/res/android}'
app = ET.parse(main / 'AndroidManifest.xml').find('application')
assert app.get(android + 'allowBackup') == 'false'
for name in ['backup_rules', 'data_extraction_rules']:
    rules = ET.parse(main / f'res/xml/{name}.xml')
    groups = [rules.getroot()] if name == 'backup_rules' else list(rules.getroot())
    for group in groups:
        excluded = {rule.get('domain') for rule in group.findall('exclude') if rule.get('path') == '.'}
        assert {'file', 'database', 'sharedpref'} <= excluded

# Mirror the generator's identifier encoding, then execute the extracted DDL.
generator = (src / 'engine/FlutterCodeGenerator.kt').read_text()
ddl = re.search(r"await db.execute\('(CREATE TABLE IF NOT EXISTS .*?)'\)", generator)[1]
db = sqlite3.connect(':memory:')
labels = ['reading list', 'order', '2027plans', 'Équipe', 'ÉQUIPE', "Alex\'s $budget", '東京']
tables = []
for label in labels:
    stem = re.sub('[^a-z0-9]+', '_', label.lower())[:32]
    table = f'forge_{stem}_{hashlib.sha256(label.encode()).hexdigest()[:16]}'
    tables.append(table)
    db.execute(ddl.replace('$t', table))
    db.execute(f'INSERT INTO {table} (title, priority, status, created_at) VALUES (?, ?, ?, ?)',
               (label, 'Normal', 'Open', '2026-12-30'))
for label, table in zip(labels, tables):
    assert db.execute(f'SELECT title FROM {table}').fetchall() == [(label,)]
assert 'db.insert(table,' in generator and 'db.query(table,' in generator
assert '"assets/index.html" to html' in generator
assert 'JavaScriptChannel' not in generator
assert 'return@withContext false' in (src / 'data/local/LocalWorkspaceFileManager.kt').read_text()
vm = (src / 'ui/viewmodel/ForgeViewModel.kt').read_text()
bridge = vm.split('fun createOfflineAppBridge', 1)[1].split('/**', 1)[0]
assert 'previewEngine(projectId)' in bridge
assert 'repository.sqlEngine' not in bridge and 'synthesizeLiveRagResponse' not in bridge
assert 'approvedCloud.enabled' in vm
print('XML, backup exclusions, 7 SQLite routing cases and source checks passed.')
