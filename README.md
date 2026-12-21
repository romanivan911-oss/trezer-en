# TREZER EN (v1.0.1-en · Pool v3)

[![VirusTotal](https://img.shields.io/badge/VirusTotal-0%2F66%20clean-brightgreen)](https://https://virustotal.com/gui/file/9221c7960d8c7fefc415f925e5d644d5c4dd66c0c78d6c9a1a72b44fe39bcbca) [![Exodus Trackers](https://img.shields.io/badge/Trackers-0%2F432%20(Exodus%20DB)-brightgreen)](https://reports.exodus-privacy.eu.org/en)

**TREZER** is an autonomous, 100% offline cryptographic vault for Android (notes, documents, tables, and offline speech-to-text powered by `whisper.cpp`) built around a **static pool of indistinguishable storage slots**, a steganographic header envelope, FIFO ring rotation without occupancy oracles, instant zero-trace duress erasure, and an isolated custom keyboard.

> **User Guide:** See [docs/HELP_EN.md](docs/HELP_EN.md) for complete step-by-step instructions.

> **Not compatible with the Russian build:** TREZER EN uses a different 4,096-word English wordlist, a separate Android package ID, and a distinct signing key. Containers and passphrases from the EN build cannot be opened by the Russian build (`ru-v1.1.1`) and vice versa.

---

## Key Architectural Properties

* **Static Storage Pool (`Pool v3`, `N × 256 MiB`):**
  * On first launch, TREZER allocates a fixed pool of `N` files (`3 × 256 MiB = 768 MiB`, `5 × 256 MiB = 1.25 GiB` by default, or `8 × 256 MiB = 2.0 GiB`), completely filled with `CSPRNG` cryptographic noise.
  * The file count and file sizes (`256 MiB`) never change throughout the lifetime of the installation.
* **FIFO Ring Overwrite Without Occupancy Oracles:**
  * The app never reveals how many of the `N` slots are occupied and never displays a "pool full" screen.
  * While free slots exist, a new container picks an empty slot randomly (`CSPRNG`). Once all `N` slots are occupied, creating the `(N + 1)`-th container silently overwrites the oldest container according to its encrypted `createdSeq` counter.
* **Steganographic Header Envelope (`8,232 bytes`):**
  * Plaintext `AEGS` magic headers and unkeyed `CRC-32` checksums are completely removed from disk. Each slot header is sealed inside an `XChaCha20-Poly1305` envelope (fresh 24-byte `nonce` per write, `AAD = "trezer-hdr" || fileIndex`), and unused regions are filled with `CSPRNG` noise.
  * Occupied, empty, and wiped slots are byte-for-byte and statistically indistinguishable from random noise (`IND-RAND`).
* **Hardware Binding to Android Keystore & Full Pool Rotation:**
  * The envelope key and fast slot-selection tags are derived via `HmacSHA256(Android Keystore) -> HKDF-SHA256 -> XChaCha20-Poly1305`, exposing `KeyInfo.securityLevel` (`STRONGBOX` / `TEE` / `SOFTWARE`).
  * Every header commit synchronously re-encrypts **all `N` pool headers** with fresh nonces in a single pass (`sealWithKey`) and aligns file modification timestamps (`mtime`) across the entire pool.
* **Zero-Trace Duress Erasure & Timing Equalization:**
  * A 7-word English passphrase (`84 bits` of entropy) unlocks its container, while a second 7-word duress passphrase immediately overwrites chunk `0` (header, keys, slots, superblocks) with fresh `CSPRNG` bytes without setting any wipe flag, rotates all sibling headers, and scrubs the remaining body in the background (`Dispatchers.IO`).
  * `MultiUnlockCoordinator` equalizes response latency across all three paths (valid unlock, invalid passphrase with full `Argon2id` derivation, and duress wipe).
* **Portable External Backups & Standalone PC Decryptor:**
  * Exporting a container backup (`.bin`) or selective archive (`.trezer`) strips the hardware `Android Keystore` envelope strictly in RAM (zeroing all buffers in `finally` with no temporary disk files), producing standard `AEGS v2` containers compatible with **`TrezerDecryptor.exe`** (`docs/decryptor_gui.py`, `docs/decryptor.py`) or import into another device.
* **System Isolation & Offline Dictation (`whisper.cpp`):**
  * `AndroidManifest.xml` contains **no `INTERNET` permission** (the sole permission in the release APK is `RECORD_AUDIO`). Cloud backups, D2D transfers (`data_extraction_rules.xml`), and system `savedInstanceState` are disabled.
  * Android's system IME is blocked at the Compose level in favor of the built-in `VaultKeyboard`; screenshots are blocked via `FLAG_SECURE`; inactivity over **30 s** or returning from the background within **3 minutes (180 s)** requires a 6-digit PIN overlay (`Argon2id`, 10 attempts max).
  * Offline speech recognition runs locally via native `whisper.cpp` with `volatile` memory zeroing (`whisper_jni.cpp`), energy-based VAD silence gating, RAM-tier auto-selection (`4 GB` to `12 GB`), and adaptive recording caps (**15 s** for `tiny`/`base`, **30 s** for `small`).

---

## Honest Limitations (Threat Model)

* **Ring Overwrite Beyond `N` Containers:** If all `N` slots are occupied, creating another container overwrites the oldest slot without warning. Always create your primary working container last and keep an external backup.
* **"Failed Poly1305 = Free Slot" Rule:** Any slot whose envelope fails `Poly1305` authentication (an empty noise slot or flash corruption) is treated as free, because a corrupted ciphertext cannot be distinguished from `CSPRNG` noise without an occupancy flag.
* **Adversary With a Pre-Coercion Disk Image:** If an adversary already holds a bit-for-bit image of storage captured before coercion, comparing images will reveal that pool files changed (though decryption after chunk `0` overwrite remains impossible).
* **Factory Reset or App Reinstall:** Destroys the envelope key inside `Android Keystore` irreversibly — local pool data can no longer be decrypted even with the 7-word passphrase. Keep regular external backups.
* **Forgotten 7-Word Passphrase:** There is no password recovery.

---

## Installation & Verification

Download `TREZER-EN-v1.0.1-signed.apk` and `SHA256SUMS.txt` from the [`en-v1.0.1` release](https://github.com/romanivan911-oss/trezer-en/releases/tag/en-v1.0.1).

Verify checksums and APK permissions:

```bash
sha256sum -c SHA256SUMS.txt
aapt2 dump permissions TREZER-EN-v1.0.1-signed.apk
```

The only declared permission in the release APK is `android.permission.RECORD_AUDIO` (no `INTERNET`).

## Building from Source

```bash
git clone --recursive https://github.com/romanivan911-oss/trezer-en.git
cd trezer-en
# in an existing clone:
# git submodule update --init --recursive
./gradlew testDebugUnitTest assembleRelease
```

`whisper.cpp` is included as a git submodule (`platform-llm/src/main/cpp/whisper`); `--recursive` (or `git submodule update --init --recursive`) is required, otherwise the native build fails.

Sign the unsigned release APK with `apksigner` using your own keystore.

---

## Support & Donate

TREZER is free and open-source software with no ads, trackers, or subscriptions. If you find the project useful, you can support ongoing development with a voluntary crypto donation:

* **TON / USDT-TON:** `UQANLVlFWlexP51IUBL-rIcP9KwPHXDsF8UCs2NDyvutmJ2-`

Networks, warnings and details: [DONATE.md](DONATE.md).

## License & Contact

Copyright © 2026 **URSco**.

* TREZER source code is licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)** (see [LICENSE](LICENSE)).
* Embedded `whisper.cpp` and `ggml` components are licensed under the **MIT License** (see [NOTICE](NOTICE)).
* For commercial licensing inquiries (use in proprietary products without GPL obligations): **ursco@inbox.ru**.
