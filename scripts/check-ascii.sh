#!/usr/bin/env bash
# TREZER EN: repo hygiene check (no Cyrillic in content or file names, no BOM).
# Usage: bash scripts/check-ascii.sh
set -uo pipefail

$(python3 --version >/dev/null 2>&1 && echo python3 || echo python) - <<'PY'
import subprocess, sys, re

CYR = re.compile('[\u0400-\u04FF]')
TEXT = ('.md', '.kt', '.kts', '.py', '.xml', '.yml', '.yaml', '.json', '.txt',
        '.sh', '.properties', '.pro', '.gitignore', '.gitattributes')

def git(*args):
    return subprocess.run(('git',) + args, capture_output=True, text=True).stdout.splitlines()

files = git('-c', 'core.quotepath=false', 'ls-files')
problems = 0

for f in files:
    if any(ord(c) > 127 for c in f):
        print('FILENAME non-ASCII: ' + f)
        problems += 1

for f in files:
    if not f.endswith(TEXT):
        continue
    try:
        raw = open(f, 'rb').read()
    except (IsADirectoryError, FileNotFoundError):
        continue
    if raw.startswith(b'\xef\xbb\xbf'):
        print('BOM: ' + f)
        problems += 1
    try:
        text = raw.decode('utf-8')
    except UnicodeDecodeError:
        print('NOT UTF-8: ' + f)
        problems += 1
        continue
    for i, line in enumerate(text.splitlines(), 1):
        if CYR.search(line):
            print('CYRILLIC: %s:%d: %s' % (f, i, line.strip()[:90]))
            problems += 1
            break

print('SUCCESS: no Cyrillic, no BOM' if problems == 0 else 'FAILED: %d problem(s)' % problems)
sys.exit(1 if problems else 0)
PY
