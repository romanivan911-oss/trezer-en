# TREZER EN Security Model

## Permissions and Attack Surface

The sole permission in the release APK is the microphone (`RECORD_AUDIO`), used exclusively for local offline voice dictation. There is no camera permission: recovery cards are printed or written down on paper, and recovery is performed manually via the built-in keyboard.

## Locking and Session Protection

Switching away from the app or **30 seconds** of inactivity (`PIN_IDLE_MS = 30_000`) activates the 6-digit PIN overlay (`Argon2id`, 10 attempts max), while returning from the background within **180 seconds (3 minutes)** unlocks via PIN without re-entering the 7-word passphrase. After **180 seconds** or upon tapping the red **Lock** button, the `DEK` is immediately zeroed in RAM and the full 7-word passphrase is required again.

A PIN overlay does not protect against someone beside you demanding that you unlock the phone; only the immediate **Lock** button and zeroing the key in RAM protect against that scenario.

## Release Build and Artifact Verification

Release builds (`assembleRelease`) are compiled with R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) and `debuggable = false`, and are verified by `scripts/check.sh` directly against the packaged APK via `aapt dump permissions` and `aapt dump badging`.

## Built-in Keyboard and Passphrase Entry Isolation

The system IME is blocked at the Compose level in favor of the isolated `VaultKeyboard` (fixed 26-letter QWERTY layout with dictionary suggestions drawn exclusively from the 4,096-word English wordlist without learning history, so screen observations never leak whether a word belongs to the dictionary).

## Container Backups and Portability

Creating a backup strips the device-bound `Android Keystore` envelope strictly in RAM and produces an encrypted `AEGS v2` file with the same salt and Argon2id cost. A duress passphrase inside a backup triggers the duress marker rather than deriving a decryption key.

Backups can safely be stored on USB drives or cloud folders: a storage provider can only see file size, modification timestamps, and update frequency—never note contents or file names.

Wiping a container destroys it on the current device; previously exported external backups remain intact until destroyed along with the passphrase.

## Whisper Model Import Policy, Anti-Rollback, and Session Timers

* **Zero Network Permissions (`INTERNET`) and SHA-256 Pinning:** Quantized `ggml-*.en-*.bin` models are downloaded by the user via the system browser (`Intent.ACTION_VIEW`) and imported locally via SAF (`OpenDocument`). Upon import, the app verifies the `ggml` magic header, exact byte size (`expectedBytes`), and pinned `SHA-256` digest (`expectedSha256`) for the selected profile (`tiny.en` / `base.en` / `small.en`).
* **Session Timers and USB Data Guard:** Quick 6-digit PIN overlay (`Argon2id`, stored as `v1:<salt>:<tag>` inside encrypted vault settings) engages when backgrounding the app or after `30 seconds` of inactivity (`PIN_IDLE_MS = 30_000`). Full cryptographic lock with `DEK` zeroing in RAM triggers after `180 seconds` (`3 minutes`, `CRYPTO_IDLE_MS = 180_000`), configurable inactivity timeout (`1 / 3 / 5 minutes`), `10` failed PIN attempts, or USB data connection (`MTP/PTP/ADB/RNDIS` via `UsbGuardMonitor`, deferred until `onStop` if the app is in the foreground). The isolated speech recognition process terminates after `30 minutes` of idle time (`LLM_IDLE_MS = 1_800_000`).
* **Anti-Rollback Guard (`seq-guard`):** Monotonic sequence counters are stored in `.trezer_seq_guard` inside `noBackupFilesDir` (kept outside container files so rolling back a pool file cannot roll back the `seq` watermark) using atomic `fsync` writes and a `.trezer_seq_guard.bak` fallback.
* **Standalone Desktop Decryption:** Cross-platform `docs/decryptor.py` and standalone `TrezerDecryptor.exe` (`docs/decryptor_gui.py`) decrypt container backups (`.bin`) and selective archives (`.trezer`) offline without requiring Python on the target Windows machine.
