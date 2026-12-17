#!/usr/bin/env python3
"""Every view a screen looks up must be in a layout that screen inflates.

findViewById() on an id that exists only in some other layout compiles, and
returns null on the head unit: the screen crashes when it is opened. This
reads each Java file of the app's UI, the layouts it names (R.layout.x) and
the ids it looks up (findViewById(R.id.y)), and fails if an id is in none of
those layouts. Files that name no layout are skipped.

Usage: python3 tools/ui_ids_check.py [app/src/main]
"""
import pathlib
import re
import sys

main = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else 'app/src/main')
layouts = {}
for xml in (main / 'res').glob('layout*/*.xml'):
    text = re.sub(r'<!--.*?-->', '', xml.read_text(encoding='utf-8'), flags=re.S)
    layouts.setdefault(xml.stem, set()).update(re.findall(r'@\+id/([A-Za-z0-9_]+)', text))
    # A layout that includes another one has its views too.
    for included in re.findall(r'<include[^>]*layout="@layout/([A-Za-z0-9_]+)"', text):
        layouts.setdefault(xml.stem + '#includes', set()).add(included)

def ids_of(name, seen=()):
    found = set(layouts.get(name, ()))
    for included in layouts.get(name + '#includes', ()):
        if included not in seen:
            found |= ids_of(included, seen + (name,))
    return found

def strip_comments(text):
    text = re.sub(r'/\*.*?\*/', '', text, flags=re.S)
    return re.sub(r'//[^\n]*', '', text)

problems = []
checked = 0
for java in sorted((main / 'java').rglob('*.java')):
    text = strip_comments(java.read_text(encoding='utf-8'))
    used_layouts = set(re.findall(r'\bR\.layout\.([A-Za-z0-9_]+)', text))
    if not used_layouts:
        continue
    available = set()
    for name in used_layouts:
        if name not in layouts:
            problems.append('%s: layout %s does not exist' % (java.name, name))
        available |= ids_of(name)
    for view in sorted(set(re.findall(r'findViewById\(\s*R\.id\.([A-Za-z0-9_]+)\s*\)', text))):
        checked += 1
        if view not in available:
            problems.append('%s: R.id.%s is in none of its layouts (%s)'
                            % (java.name, view, ', '.join(sorted(used_layouts))))

for problem in problems:
    print(problem)
print('ui_ids_check: %d lookups, %d problems' % (checked, len(problems)))
sys.exit(1 if problems else 0)
