# Help & User Guide — TREZER

**TREZER** is a completely autonomous encrypted vault for notes, documents, and tables. The application has no internet access and transmits nothing outside your device. The sole permission in the release APK is the microphone (`RECORD_AUDIO`) for offline voice dictation.

---

## 1. Containers and the Static Pool (`Pool v3`)

* **Static Pool:** On first launch, TREZER initializes a pool of `N` files of **256 MiB** each (default: 5 slots = 1.25 GiB), filled with `CSPRNG` random bytes. The number of files and their sizes never change over the lifetime of the installation, and occupied slots are indistinguishable from random noise.
* **Multiple Independent Containers:** Inside any open container, nothing is visible about other containers — no lists, no counters, no metadata.
* **FIFO Ring Overwrite When Full (Important):** To ensure the app never leaks how many slots are used, creating a new container beyond `N` operates as a FIFO ring buffer and **silently overwrites the oldest container** without warning. Create your primary working container last and always keep an external backup.
* **File Names & Timestamps:** Pool file names are random and independent of passphrases. Modification times (`mtime`) and headers across all pool files are updated synchronously on every save, passphrase change, duress wipe, and lock event.

---

## 2. Unlocking With a Passphrase

* Enter your 7 English words on the unlock screen using the built-in QWERTY keyboard and tap **Done**.
* **Normalization:** Letter case is normalized automatically; hyphens and extra spaces are ignored (`abacus-abide` and `abacus abide` resolve to the exact same passphrase).
* **No Recovery:** If you lose your 7-word passphrase, the container cannot be opened. Write your primary passphrase down on paper and store it safely.
* A passphrase cannot match the primary passphrase or duress passphrase of any other container in the pool.

---

## 3. Duress Passphrase (Emergency Wipe)

* Configured per container under **Security & Keys → Duress slot (panic passphrase)** and erases **only its own** container.
* Entering the duress passphrase on the unlock screen **immediately and irreversibly overwrites** the target container with `CSPRNG` cryptographic noise of the exact same size.
* The `.bin` file remains on disk, sibling containers remain untouched, and the screen displays the standard neutral error: **"Failed to open vault"**.
* **Critical Warning:** A duress passphrase looks identical to a normal 7-word passphrase and cannot be viewed after creation (only replaced). If you accidentally enter your duress passphrase instead of your primary one and tap **Done**, your container will be erased **irreversibly**. Keep your primary passphrase written on paper and store the duress passphrase only in memory.

---

## 4. Quick Screen Lock (6-Digit PIN)

* Configured or changed under **Security & Keys → Change 6-digit PIN** and stored inside the encrypted container.
* The quick-lock window is fixed at **3 minutes (180 seconds)** from screen-off or app backgrounding. Within this window, you can resume your session with the 6-digit PIN (`Argon2id`-protected).
* After **10 failed PIN attempts**, expiration of the 3-minute window, or tapping the red **Lock** button, all keys are completely wiped from RAM and the 7-word passphrase is required again. Your configured PIN is preserved inside the encrypted settings and automatically restored upon your next passphrase login.

---

## 5. Documents, Tables, and Editor

* **`.txt` and `.md` (UTF-8) Only:** Spreadsheet and office formats (`.csv`, `.tsv`, `.xlsx`, `.docx`, `.pdf`) as well as images are not opened or imported.
* **Plain Monospace Rendering:** Markdown syntax (`#` headings, `-` lists, `>` quotes) and tables are displayed as plain monospace text rather than rendered grids.
* **Cursor & Custom Keyboard:** Tap any word or character to move the cursor. Comma (`,`) and period (`.`) sit directly beside the spacebar, with newline (`↵`) at the bottom right.
* **Tables & Explicit Save:** Use **+ Table** and **+ Row** above the editor to insert Markdown table rows (`| Column 1 | Column 2 |`). Changes are written to the container only when you tap **Save**.

---

## 6. Offline Speech Dictation (`whisper.cpp`)

* Press and hold **Hold to dictate** — speech recognition runs **100% locally on your phone** with zero network access.
* Recording duration adapts automatically to the selected model class: up to **15 seconds** for compact models (**Fast** / **Minimum**) and up to **30 seconds** for larger models (**Max** / **Balance**).
* Official model repository: **`https://huggingface.co/URSco/trezer-en-whisper`** (direct download buttons and links are built into **Security & Keys → Speech recognition**). Download the desired `.en` `.bin` file in your browser and import it via **Import**; only exact-size `ggml` model files are accepted:
  * **Max** — `ggml-small.en-q8_0.bin` (`264,477,561` bytes / ~252 MB, SHA-256: `67a179f608ea6114bd3fdb9060e762b588a3fb3bd00c4387971be4d177958067`) — best accuracy on 8–12 GB RAM devices (up to 30 s);
  * **Balance** — `ggml-small.en-q5_1.bin` (`190,098,681` bytes / ~181 MB, SHA-256: `bfdff4894dcb76bbf647d56263ea2a96645423f1669176f4844a1bf8e478ad30`) — high accuracy on 6+ GB RAM devices (up to 30 s);
  * **Fast** — `ggml-base.en-q5_1.bin` (`59,721,011` bytes / ~59 MB, SHA-256: `4baf70dd0d7c4247ba2b81fafd9c01005ac77c2f9ef064e00dcf195d0e2fdd2f`) — optimal for 4 GB RAM devices (up to 15 s);
  * **Minimum** — `ggml-tiny.en-q5_1.bin` (`32,166,155` bytes / ~32 MB, SHA-256: `c77c5766f1cef09b6b7d47f21b546cbddd4157886b3b5d6d4f709e91e66c7c2b`) — smallest footprint for 3–4 GB RAM devices (up to 15 s).

---

## 7. Container Backups and File Export

* **Container Backup (Backup):** Exports the entire encrypted `.bin` container via Android's system file picker (to Downloads or external USB storage) with the device-bound `Android Keystore` envelope stripped in RAM. Without your 7-word passphrase, the backup cannot be read; it can be imported into TREZER on another phone or decrypted on a PC using **`TrezerDecryptor.exe`**.
* **Note Export (Transfer):** Exports selected notes exclusively into an encrypted `.trezer` archive protected by your 7-word passphrase (plaintext export is disabled) and verified against the active container before writing. Decrypt `.trezer` archives on a PC using **`TrezerDecryptor.exe`**. Batch text import accepts `.txt` and `.md` (UTF-8) files: up to 20 files at once, 512 KB per file, 4 MB per batch.
