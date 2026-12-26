#!/usr/bin/env bash
set -euo pipefail

DIR="${1:-.}"
if [ ! -d "$DIR" ]; then
    echo "Usage: $0 <release-artifacts-dir>"
    exit 1
fi

cd "$DIR"
rm -f SHA256SUMS.txt

FILES=()
for f in *.apk *.exe decryptor.py wordlist_*.txt *-source.zip; do
    [ -f "$f" ] && FILES+=("$f")
done

if [ ${#FILES[@]} -eq 0 ]; then
    echo "ERROR: No release artifacts found in $DIR"
    exit 1
fi

sha256sum "${FILES[@]}" > SHA256SUMS.txt
sha256sum -c SHA256SUMS.txt
echo "Generated SHA256SUMS.txt (${#FILES[@]} files)"
