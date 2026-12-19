#!/usr/bin/env bash
set -euo pipefail

WORDLIST_FILE="core-crypto/src/main/resources/wordlist_en.txt"
INVARIANT_TEST="core-crypto/src/test/kotlin/app/aegis/vault/WordlistInvariantsTest.kt"
STOPWORDS_FILE="scripts/stop-words.txt"

if [ ! -f "$WORDLIST_FILE" ]; then
    echo "ERROR: Wordlist file $WORDLIST_FILE not found!"
    exit 1
fi

LINE_COUNT=$(wc -l < "$WORDLIST_FILE" | tr -d ' ')
if [ "$LINE_COUNT" -ne 4096 ]; then
    echo "ERROR: $WORDLIST_FILE contains $LINE_COUNT lines instead of 4096!"
    exit 1
fi

ACTUAL_SHA=$(sha256sum "$WORDLIST_FILE" | awk '{print $1}')
EXPECTED_SHA=$(grep 'const val EXPECTED_SHA256' "$INVARIANT_TEST" | sed -E 's/.*"([0-9a-f]{64})".*/\1/')
if [ -z "$EXPECTED_SHA" ] || [ "$ACTUAL_SHA" != "$EXPECTED_SHA" ]; then
    echo "ERROR: Wordlist SHA-256 ($ACTUAL_SHA) does not match expected constant ($EXPECTED_SHA)!"
    exit 1
fi

if [ -f "$STOPWORDS_FILE" ]; then
    HITS=$(grep -Fxf "$STOPWORDS_FILE" "$WORDLIST_FILE" || true)
    if [ -n "$HITS" ]; then
        echo "ERROR: Forbidden stop-words found in wordlist: $HITS"
        exit 1
    fi
fi

echo "Wordlist verified ($WORDLIST_FILE): 4096 lines, SHA-256 ($ACTUAL_SHA) matches, zero stop-words."
