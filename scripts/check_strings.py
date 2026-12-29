"""Check the default resources, English translations and format arguments."""
from collections import Counter
from pathlib import Path
import re
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / 'core/common/src/main/res'
SPEC = re.compile(r'%(?:\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[dfs%]')


def read(folder):
    result = {}
    for path in sorted((RES / folder).glob('*.xml')):
        for item in ElementTree.parse(path).findall('string'):
            key = item.attrib['name']
            if item.get('translatable') == 'false':
                continue
            assert key not in result, f'Duplicate resource {key} in {path}'
            value = item.text or ''
            assert value.strip(), f'Empty string {key} in {path}'
            assert '%' not in SPEC.sub('', value), f'Stray format specifier in {key}'
            result[key] = value
    return result


def check():
    default = read('values')
    english = read('values-en')
    assert default and default.keys() == english.keys(), default.keys() ^ english.keys()
    for key, russian in default.items():
        translated = english[key]
        assert Counter(SPEC.findall(russian)) == Counter(SPEC.findall(translated)), key
        assert not re.search('[а-яёА-ЯЁ]', translated), key
    print(f'{len(default)} Russian and English strings with matching placeholders')


if __name__ == '__main__':
    check()
