#!/usr/bin/env bash
set -euo pipefail

WORDLIST_FILE="core-crypto/src/main/resources/wordlist_en.txt"
INVARIANT_TEST="core-crypto/src/test/kotlin/app/aegis/vault/WordlistInvariantsTest.kt"
STOPWORDS_FILE="scripts/stop-words.txt"

if [ ! -f "$WORDLIST_FILE" ]; then
    echo "ОШИБКА: Файл словаря $WORDLIST_FILE не найден!"
    exit 1
fi

# 1. Ровно 4096 строк (wc -l)
LINE_COUNT=$(wc -l < "$WORDLIST_FILE" | tr -d ' ')
if [ "$LINE_COUNT" -ne 4096 ]; then
    echo "ОШИБКА: В $WORDLIST_FILE найдено $LINE_COUNT строк вместо 4096!"
    exit 1
fi

# 2. Сверка sha256 с эталонной константой, записанной в коде
ACTUAL_SHA=$(sha256sum "$WORDLIST_FILE" | awk '{print $1}')
EXPECTED_SHA=$(grep 'const val EXPECTED_SHA256' "$INVARIANT_TEST" | sed -E 's/.*"([0-9a-f]{64})".*/\1/')
if [ -z "$EXPECTED_SHA" ] || [ "$ACTUAL_SHA" != "$EXPECTED_SHA" ]; then
    echo "ОШИБКА: SHA-256 словаря ($ACTUAL_SHA) не совпадает с кодом ($EXPECTED_SHA)!"
    exit 1
fi

# 3. Отсутствие точных совпадений со scripts/stop-words.txt
if [ -f "$STOPWORDS_FILE" ]; then
    HITS=$(grep -Fxf "$STOPWORDS_FILE" "$WORDLIST_FILE" || true)
    if [ -n "$HITS" ]; then
        echo "ОШИБКА: В словаре найдены запрещённые слова из $STOPWORDS_FILE: $HITS"
        exit 1
    fi
fi

echo "Словарь проверен ($WORDLIST_FILE): 4096 строк, SHA-256 ($ACTUAL_SHA) совпадает, стоп-слов нет."
