"""Apply reviewed printer terminology after generating translations. Entirely offline."""
import json
import re
from pathlib import Path
base = Path(__file__).resolve().parents[2]
root = base / 'android/app/src/main/assets/i18n'
source = json.loads((root / 'pt-BR.json').read_text())
overrides = json.loads(Path(__file__).with_name('overrides.json').read_text())
slots = re.compile(r'\{\d+\}')
for tag, changes in overrides.items():
    path = root / f'{tag}.json'
    messages = json.loads(path.read_text())
    for key, value in changes.items():
        assert key in source, f'Unknown source: {key}'
        assert sorted(slots.findall(key)) == sorted(slots.findall(value)), f'Invalid placeholders: {key}'
        messages[key] = value
    path.write_text(json.dumps(messages, ensure_ascii=False, indent=2, sort_keys=True) + '\n')
print('Applied reviewed terminology to', len(overrides), 'catalogs')
