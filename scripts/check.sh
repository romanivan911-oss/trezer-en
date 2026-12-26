#!/usr/bin/env bash
set -euo pipefail

echo "=== Verifying TREZER EN Architectural Invariants ==="

if [ -f "app/src/main/AndroidManifest.xml" ]; then
    if grep -q "android.permission.INTERNET" app/src/main/AndroidManifest.xml; then
        echo "ERROR: Forbidden INTERNET permission found in AndroidManifest.xml!"
        exit 1
    fi
    PERM_COUNT=$(grep "<uses-permission" app/src/main/AndroidManifest.xml | grep -v "tools:node" | wc -l | tr -d " ")
    if [ "$PERM_COUNT" -ne 1 ]; then
        echo "ERROR: AndroidManifest.xml must declare exactly 1 permission (RECORD_AUDIO), found: $PERM_COUNT"
        exit 1
    fi
    if ! grep -q "android.permission.RECORD_AUDIO" app/src/main/AndroidManifest.xml; then
        echo "ERROR: Mandatory RECORD_AUDIO permission missing from AndroidManifest.xml!"
        exit 1
    fi
fi

if [ "${1:-}" != "" ] && [ -f "$1" ]; then
    AAPT_BIN=$(command -v aapt 2>/dev/null || true)
    if [ -z "$AAPT_BIN" ] && [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME/build-tools" ]; then
        AAPT_BIN=$(find "$ANDROID_HOME/build-tools" -name "aapt.exe" -o -name "aapt" 2>/dev/null | sort -V | tail -n 1 || true)
    fi
    if [ -z "$AAPT_BIN" ] && [ -f "local.properties" ]; then
        SDK_DIR=$(grep "^sdk.dir=" local.properties | cut -d'=' -f2- | tr -d '\r' | sed 's|\\\\|/|g' | sed 's|\\:|:|g')
        if [ -n "$SDK_DIR" ] && [ -d "$SDK_DIR/build-tools" ]; then
            AAPT_BIN=$(find "$SDK_DIR/build-tools" -name "aapt.exe" -o -name "aapt" 2>/dev/null | sort -V | tail -n 1 || true)
        fi
    fi
    if [ -z "$AAPT_BIN" ]; then
        echo "ERROR: aapt tool not found in PATH or Android SDK (local.properties)!"
        exit 1
    fi
    APK_PERMS_LIST=$("$AAPT_BIN" dump permissions "$1" | grep "^uses-permission:" || true)
    APK_PERMS=$(echo "$APK_PERMS_LIST" | grep -c "^uses-permission:" || true)
    if [ "$APK_PERMS" -ne 1 ]; then
        echo "ERROR: APK declares $APK_PERMS permissions instead of 1!"
        exit 1
    fi
    if ! echo "$APK_PERMS_LIST" | grep -q "android.permission.RECORD_AUDIO"; then
        echo "ERROR: APK is missing android.permission.RECORD_AUDIO!"
        exit 1
    fi
    if echo "$APK_PERMS_LIST" | grep -q "android.permission.INTERNET"; then
        echo "ERROR: APK declares forbidden INTERNET permission!"
        exit 1
    fi
    if "$AAPT_BIN" dump badging "$1" | grep -q "application-debuggable"; then
        echo "ERROR: Release APK was built with debuggable=true!"
        exit 1
    fi
    echo "APK verified ($1): 1 permission (RECORD_AUDIO), no INTERNET, debuggable=false."
fi

if grep -rn "^import android\." core-*/src/main 2>/dev/null; then
    echo "ERROR: Forbidden android.* imports detected in core-* modules!"
    exit 1
fi

if grep -rnE "setUserAuthenticationRequired\s*\(\s*true\s*\)|BiometricPrompt" core-*/src platform-*/src feature-*/src app/src 2>/dev/null; then
    echo "ERROR: Forbidden biometrics / Keystore auth calls detected!"
    exit 1
fi

if grep -rnE "fun .*(password|passphrase|mnemonic|pin).*: String|fun .*\(.*(password|passphrase|mnemonic|pin)\s*:\s*String" core-crypto/src/main core-vault/src/main 2>/dev/null; then
    echo "ERROR: String type used for secrets in core-crypto / core-vault! Use CharArray."
    exit 1
fi

TEST_STUB_HITS=$(grep -rnE "\b(FixedRandom|InMemorySeqStore|TestRandom)\b" core-*/src/main platform-*/src/main feature-*/src/main app/src/main 2>/dev/null | grep -v "RandomSource.kt:.*class FixedRandom" | grep -v "LastSeq.kt:.*class InMemorySeqStore" || true)
if [ -n "$TEST_STUB_HITS" ]; then
    echo "ERROR: Test stubs (FixedRandom / InMemorySeqStore / TestRandom) found in production src/main:"
    echo "$TEST_STUB_HITS"
    exit 1
fi

if grep -rnE "android\.hardware\.camera|Camera2|CameraX|androidx\.camera|MediaStore\.ACTION_IMAGE_CAPTURE" core-*/src platform-*/src feature-*/src app/src 2>/dev/null; then
    echo "ERROR: Forbidden camera API references detected!"
    exit 1
fi

bash "$(dirname "$0")/check-wordlist.sh"

if [ "${1:-}" != "" ] && [ -f "$1" ] && [ -n "${AAPT_BIN:-}" ]; then
    if ! "$AAPT_BIN" dump badging "$1" | grep -q "application-label:'TREZER EN'"; then
        echo "ERROR: APK application-label is not 'TREZER EN'!"
        exit 1
    fi
    if "$AAPT_BIN" dump strings "$1" | grep -Eq "Aegis Vault"; then
        echo "ERROR: Legacy product name found in APK strings!"
        exit 1
    fi
fi

bash "$(dirname "$0")/check-ascii.sh"
echo "SUCCESS: All architectural checks passed!"
