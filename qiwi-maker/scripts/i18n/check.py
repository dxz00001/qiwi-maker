"""Validate language catalog and report remaining hardcoded UI text. No dependencies."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[2] / 'android/app/src/main'
source = (root / 'kotlin/app/qiwi/q2/android/i18n/AppLanguage.kt').read_text()
# AppLanguage is the selector's source of truth. AGP generates localeConfig at build
# time, so this pre-build check must not require the removed hand-maintained XML.
enum_body = re.search(r'enum class AppLanguage\b[^{]*\{(.*?)\bcompanion object\b', source, re.S)
assert enum_body, 'AppLanguage enum declaration not found'
selector_tags = re.findall(r'\b[A-Z][A-Z_]*\(\s*"([^"]*)"\s*,', enum_body[1])
assert len(selector_tags) == len(set(selector_tags)) == 20, 'Expected System plus 19 unique language choices'
assert selector_tags[:3] == ['', 'en', 'pt-BR'], 'Expected System/English/Português (Brasil) selector order'
tags = [tag for tag in selector_tags if tag]
assert len(tags) == len(set(tags)) == 19, 'Expected 19 unique selector languages'
qualifiers = {'pt-BR': 'pt-rBR', 'pt-PT': 'pt-rPT', 'id': 'in', 'zh-Hans': 'b+zh+Hans', 'zh-Hant': 'b+zh+Hant'}
canonical = {qualifier: tag for tag, qualifier in qualifiers.items()}
app_dir = root.parents[1]
gradle = (app_dir / 'build.gradle.kts').read_text()
assert re.search(r'generateLocaleConfig\s*=\s*true', gradle), 'AGP localeConfig generation must remain enabled'
filters = re.search(r'localeFilters\s*\+=\s*listOf\((.*?)\)', gradle, re.S)
assert filters, 'Android localeFilters declaration not found'
filter_tags = re.findall(r'"([^"]+)"', filters[1])
assert len(filter_tags) == len(set(filter_tags)) == len(tags) and {canonical.get(tag, tag) for tag in filter_tags} == set(tags), 'Android localeFilters must match selector languages'
assert re.search(r'^unqualifiedResLocale=pt-BR\s*$', (root / 'res/resources.properties').read_text(), re.M), 'Base resource locale must be pt-BR'
# If already built, also verify the generated artifact, including Android's id/in alias.
generated = app_dir / 'build/generated/res/localeConfig/debug/xml/_generated_res_locale_config.xml'
if generated.is_file():
    generated_tags = [entry.attrib['{http://schemas.android.com/apk/res/android}name'] for entry in ET.parse(generated).getroot()]
    assert len(generated_tags) == len(set(generated_tags)) == len(tags) and {canonical.get(tag, tag) for tag in generated_tags} == set(tags), 'Generated localeConfig must match selector languages'
base = {s.attrib['name'] for s in ET.parse(root / 'res/values/strings.xml').getroot()}
for tag in tags:
    assert f'("{tag}",' in source, tag
    qualifier = qualifiers.get(tag, tag)
    resources = ET.parse(root / f'res/values-{qualifier}/strings.xml').getroot()
    names = [s.attrib['name'] for s in resources]
    assert len(names) == len(set(names)), tag
    assert set(names) <= base, tag
    assert {'language_title', 'language_system', 'nav_models', 'nav_devices', 'nav_me'} <= set(names), tag
    missing = base - set(names)
    if missing:
        print(f'{tag}: {len(missing)} resources still use Portuguese fallback: {sorted(missing)}')
print('PASS: 19 locales, selector order, valid XML, unique and known resource names')
hardcoded = []
for file in (root / 'kotlin').rglob('*.kt'):
    for n, line in enumerate(file.read_text().splitlines(), 1):
        if re.search(r'\b(Text|SectionTitle|GroupHeader|SwitchRow|KeyValueRow)\(\s*"', line):
            hardcoded.append(f'{file.relative_to(root)}:{n}')
print(f'INFO: {len(hardcoded)} literal UI lines remain (technical names, numbers, user values and separators; manually audited)')

# New source-key catalogs cover dynamic messages shared with the JVM domain.
import json
import sys
catalog_dir = root / 'assets/i18n'
assert {p.stem for p in catalog_dir.glob('*.json')} == set(tags), 'JSON catalog languages must match selector languages'
source = json.loads((catalog_dir / 'pt-BR.json').read_text())
slot_pattern = re.compile(r'\{\d+\}')
incomplete = False
for tag in tags:
    messages = json.loads((catalog_dir / f'{tag}.json').read_text())
    assert set(messages) <= set(source), f'{tag}: unknown source keys'
    for key, value in messages.items():
        assert sorted(slot_pattern.findall(key)) == sorted(slot_pattern.findall(value)), f'{tag}: invalid slots in {key}'
        assert value.strip(), f'{tag}: empty message'
        formats = re.compile(r'%(?:\d+\$)?(?:\.\d+)?[sdf]')
        assert sorted(formats.findall(key)) == sorted(formats.findall(value)), f'{tag}: invalid numeric formats in {key}'
    missing = set(source) - set(messages)
    if missing:
        incomplete = True
        print(f'PENDING {tag}: {len(missing)} / {len(source)} messages still use Portuguese fallback')
# Ensure every literal source passed by the application is registered.
repo = root.parents[3]
for folder in ['android/app/src/main/kotlin', 'core/model/src/main/kotlin', 'core/domain/src/main/kotlin',
               'integration/printer-moonraker/src/main/kotlin', 'integration/slicer-client/src/main/kotlin']:
    for file in (repo / folder).rglob('*.kt'):
        for match in re.finditer(r'AppText\.get\(("(?:[^"\\]|\\.)*")', file.read_text()):
            key = json.loads(match[1].replace('\\$', '$'))
            assert key in source, f'Unregistered message in {file}: {key}'
print(f'PASS: {len(source)} source messages registered; all available translations preserve argument slots')
if '--require-complete' in sys.argv and incomplete:
    raise SystemExit('Translation generation/review is still pending; this is not a fully translated app.')
