# TREZER Decryptor (`docs/decryptor.py` / `docs/decryptor_gui.py`)

Standalone offline utility for decrypting TREZER / Aegis Vault v2 container backups (`.bin`) and selective archives (`.trezer`) on a desktop PC and exporting notes to `.md` / `.txt` files.

## Installation on Your Machine

1. Install Python 3.11 or newer.
2. Install the cryptographic dependencies:
   ```bash
   pip install argon2-cffi pynacl cryptography
   ```
3. Verify the installation:
   ```bash
   python docs/decryptor.py --version
   ```

> **Important:** Decrypting on an untrusted computer is not recommended. Your 7-word passphrase is entered via keyboard and could be captured by a keylogger or screen recorder on a compromised machine.

## Passphrase Input Security

- There is intentionally **no** `--phrase` CLI argument so that your passphrase never leaks into shell history (`~/.bash_history`, PowerShell history) or process lists (`ps`).
- By default, the passphrase is prompted interactively via `getpass.getpass()` with echo disabled.
- `--phrase-stdin` is supported for automated cross-platform verification tests.

## Usage

- Export only new and modified notes (recommended daily workflow):
  ```bash
  python docs/decryptor.py --vault vault-2026-12-15-seq001.bin --out ~/notes --new-only
  ```
- Save only newly added paragraphs into a separate `<name>-new-<date>.md` file:
  ```bash
  python docs/decryptor.py --vault vault-2026-12-15-seq001.bin --out ~/notes --new-only --diff
  ```
- List documents inside a backup without extracting contents:
  ```bash
  python docs/decryptor.py --vault vault-2026-12-15-seq001.bin --list
  ```
- Launch the desktop GUI (`TrezerDecryptor.exe` source):
  ```bash
  python docs/decryptor_gui.py
  ```
