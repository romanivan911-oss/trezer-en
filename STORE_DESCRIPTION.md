# Store Listing (Google Play / F-Droid / GitHub Releases)

## Title
**TREZER EN — Offline Crypto Vault**

## Short Description (up to 80 characters)
Offline encrypted vault for notes, tables, and voice with an indistinguishable pool.

## Full Description
**TREZER EN** is a 100% offline cryptographic vault for confidential notes, Markdown tables, documents, and voice dictation on Android. The app has **no Internet permission**, zero trackers, and no cloud sync—all data and speech recognition stay strictly on your device.

### Why It Exists
TREZER EN is a prototype of a secure notebook for an ordinary Android smartphone, built for the threats of coercion and against forensic toolkits of the Cellebrite class and similar.

### Static Storage Pool & Cryptography
* **Static Storage Pool (`N × 256 MiB`):** On first launch, TREZER EN allocates a fixed pool of files (`3`, `5`, or `8` slots of `256 MiB`; `5` slots = `1.25 GiB` by default) filled with `CSPRNG` cryptographic noise. File count and file sizes never change over the lifetime of the installation.
* **Steganographic Header Envelope (`XChaCha20-Poly1305`):** Plaintext magic bytes and unkeyed checksums are completely absent from disk—occupied, empty, and wiped slots are byte-for-byte indistinguishable from random noise. The envelope key is protected by Android Keystore, and every commit rotates all pool headers and aligns timestamps.
* **Strong Authenticated Encryption:** Keys are derived from a 7-word English passphrase (`84 bits` of entropy) via `Argon2id` (`64 MiB`), and all blocks and files are encrypted with `XChaCha20-Poly1305`.
* **Multiple Isolated Containers & Zero-Trace Duress Wipe:** Each 7-word passphrase opens its own independent container. A second duress passphrase immediately overwrites keys and headers with `CSPRNG` noise without leaving any wipe flag or trace, while leaving sibling containers untouched.
* **Portable Backups & Desktop Decryptor:** Export encrypted `.bin` backups or `.trezer` archives to USB drives or external storage and decrypt them offline on Windows with `TrezerDecryptor.exe` or import them onto another device.

### UI Isolation & Offline Dictation
* **Built-in Isolated QWERTY Keyboard:** System keyboards and cloud predictions are disabled—passphrases, PINs, and notes go directly into protected app memory.
* **Screen Protection & Quick PIN:** Screenshot blocking and Recents preview hiding (`FLAG_SECURE`), automatic lock on backgrounding, and quick unlock within 180 seconds via a 6-digit PIN (with full wipe from RAM after 10 failed attempts).
* **Offline Voice Dictation (`whisper.cpp`):** Local English speech-to-text powered by quantized `whisper.cpp` `.en` models with zero network access.

### Important Warnings
* **A forgotten 7-word passphrase cannot be recovered.**
* **Factory-resetting your device or uninstalling the app permanently destroys the Android Keystore envelope key**, making local pool data unrecoverable even with your 7-word passphrase. Keep regular external backups.

### Permissions
* **Microphone (`RECORD_AUDIO`):** Used only while holding the dictation button for local offline speech recognition.
* Zero network or location permissions.
