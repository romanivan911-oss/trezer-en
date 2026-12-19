#!/usr/bin/env python3
"""TREZER GUI Decryptor for Windows (.bin and .trezer)."""

import io
import os
import struct
import sys
import tkinter as tk
import zipfile
from pathlib import Path
from tkinter import filedialog, messagebox

sys.path.insert(0, str(Path(__file__).resolve().parent))
import decryptor as core

try:
    from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    from cryptography.hazmat.primitives.hashes import SHA256
    from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC
except ImportError:
    AESGCM = None

EXP_MAGIC = b"TRZEXP01"


def decrypt_trezer_export(blob: bytes, norm_phrase: bytes, out_dir: Path) -> list[str]:
    if AESGCM is None:
        raise RuntimeError("The 'cryptography' package is not installed")
    if len(blob) < 8 + 16 + 12 + 16:
        raise ValueError("Corrupted or truncated .trezer file")
    salt = blob[8:24]
    iv = blob[24:36]
    ct = blob[36:]
    kdf = PBKDF2HMAC(algorithm=SHA256(), length=32, salt=salt, iterations=200_000)
    key = bytearray(kdf.derive(norm_phrase))
    try:
        zip_raw = AESGCM(bytes(key)).decrypt(iv, ct, None)
    except Exception as exc:
        raise ValueError("Invalid passphrase or corrupted .trezer archive") from exc
    finally:
        for i in range(len(key)):
            key[i] = 0
    extracted = []
    out_dir.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(io.BytesIO(zip_raw), "r") as zf:
        for info in zf.infolist():
            if info.is_dir():
                continue
            safe_name = Path(info.filename).name
            if not safe_name:
                continue
            (out_dir / safe_name).write_bytes(zf.read(info.filename))
            extracted.append(safe_name)
    return extracted


class TrezerDecryptorApp(tk.Tk):
    def __init__(self):
        super().__init__()
        self.title("TREZER — Container Decryptor (.bin / .trezer)")
        self.geometry("660x540")
        self.configure(bg="#1A1D24")
        self.show_words = tk.BooleanVar(value=False)
        self.vault_var = tk.StringVar()
        self.out_var = tk.StringVar(value=str(Path.home() / "Desktop" / "TREZER_DECRYPTED"))
        self.word_vars = [tk.StringVar() for _ in range(7)]
        self.entries = []
        self._build_ui()

    def _build_ui(self):
        fg = "#F2F4F8"
        bg = "#1A1D24"
        card = "#252932"
        accent = "#7C5CFF"
        tk.Label(self, text="TREZER — Decrypt Containers & Archives", font=("Segoe UI", 14, "bold"), bg=bg, fg=fg).pack(pady=(14, 8))

        f1 = tk.Frame(self, bg=bg)
        f1.pack(fill="x", padx=18, pady=4)
        tk.Label(f1, text="File (.bin or .trezer):", width=20, anchor="w", bg=bg, fg=fg).pack(side="left")
        tk.Entry(f1, textvariable=self.vault_var, bg=card, fg=fg, insertbackground=fg, relief="flat").pack(side="left", fill="x", expand=True, ipady=4, padx=6)
        tk.Button(f1, text="Browse…", command=self.pick_file, bg=card, fg=fg, relief="flat", padx=10).pack(side="left")

        f2 = tk.Frame(self, bg=bg)
        f2.pack(fill="x", padx=18, pady=4)
        tk.Label(f2, text="Output folder:", width=20, anchor="w", bg=bg, fg=fg).pack(side="left")
        tk.Entry(f2, textvariable=self.out_var, bg=card, fg=fg, insertbackground=fg, relief="flat").pack(side="left", fill="x", expand=True, ipady=4, padx=6)
        tk.Button(f2, text="Folder…", command=self.pick_out, bg=card, fg=fg, relief="flat", padx=10).pack(side="left")

        tk.Label(self, text="Passphrase (7 words):", font=("Segoe UI", 10, "bold"), bg=bg, fg=fg).pack(anchor="w", padx=18, pady=(10, 4))
        grid = tk.Frame(self, bg=bg)
        grid.pack(fill="x", padx=18)
        for i in range(7):
            row = tk.Frame(grid, bg=bg)
            row.pack(fill="x", pady=2)
            tk.Label(row, text=f"{i+1}.", width=3, bg=bg, fg="#A6B0C3").pack(side="left")
            ent = tk.Entry(row, textvariable=self.word_vars[i], show="•", bg=card, fg=fg, insertbackground=fg, relief="flat", font=("Consolas", 11))
            ent.pack(side="left", fill="x", expand=True, ipady=4)
            ent.bind("<space>", lambda e, idx=i: self._next_word(idx))
            self.entries.append(ent)

        opts = tk.Frame(self, bg=bg)
        opts.pack(fill="x", padx=18, pady=6)
        tk.Checkbutton(opts, text="Show passphrase words", variable=self.show_words, command=self.toggle_mask, bg=bg, fg=fg, selectcolor=card, activebackground=bg, activeforeground=fg).pack(side="left")
        tk.Button(opts, text="Clear words", command=self.clear_words, bg=card, fg=fg, relief="flat", padx=10).pack(side="right")

        btns = tk.Frame(self, bg=bg)
        btns.pack(fill="x", padx=18, pady=8)
        tk.Button(btns, text="List documents", command=lambda: self.run_action(list_only=True), bg=card, fg=fg, font=("Segoe UI", 10, "bold"), relief="flat", pady=8).pack(side="left", fill="x", expand=True, padx=(0, 6))
        tk.Button(btns, text="Decrypt & Save", command=lambda: self.run_action(list_only=False), bg=accent, fg="#FFFFFF", font=("Segoe UI", 10, "bold"), relief="flat", pady=8).pack(side="left", fill="x", expand=True, padx=(6, 0))

        self.log_box = tk.Text(self, height=8, bg=card, fg=fg, relief="flat", font=("Consolas", 9))
        self.log_box.pack(fill="both", expand=True, padx=18, pady=(4, 14))

    def _next_word(self, idx):
        if idx < 6:
            self.entries[idx + 1].focus_set()
        return "break"

    def toggle_mask(self):
        ch = "" if self.show_words.get() else "•"
        for e in self.entries:
            e.config(show=ch)

    def clear_words(self):
        for v in self.word_vars:
            v.set("")

    def pick_file(self):
        p = filedialog.askopenfilename(title="Select .bin container or .trezer archive", filetypes=[("TREZER containers", "*.bin *.trezer"), ("All files", "*.*")])
        if p:
            self.vault_var.set(p)

    def pick_out(self):
        p = filedialog.askdirectory(title="Select output directory for decrypted notes")
        if p:
            self.out_var.set(p)

    def log(self, msg: str):
        self.log_box.insert("end", msg + "\n")
        self.log_box.see("end")

    def run_action(self, list_only: bool):
        self.log_box.delete("1.0", "end")
        vault_path = Path(self.vault_var.get().strip())
        out_dir = Path(self.out_var.get().strip())
        words = [v.get().strip() for v in self.word_vars]
        if not vault_path.is_file():
            messagebox.showerror("Error", "Select an existing .bin or .trezer file")
            return
        if any(not w for w in words):
            messagebox.showerror("Error", "Enter all 7 words of your passphrase")
            return
        norm = core.normalize_phrase(" ".join(words))
        try:
            head = vault_path.read_bytes()[:8]
            if head == EXP_MAGIC:
                files = decrypt_trezer_export(vault_path.read_bytes(), norm, out_dir if not list_only else out_dir / "_tmp_list")
                if list_only:
                    self.log(f".trezer archive, documents: {len(files)}")
                    for n in files:
                        self.log(f"  - {n}")
                else:
                    self.log(f"Done! Extracted {len(files)} file(s) to: {out_dir}")
                    for n in files:
                        self.log(f"  + {n}")
            else:
                with vault_path.open("rb") as f:
                    hb = f.read(core.HEADER_SIZE)
                    header = core.parse_header(hb)
                    sb = core.pick_latest_superblock(header["sb_a"], header["sb_b"])
                    dek = core.unwrap_dek(header, norm)
                    entries = core.read_decrypted_index(f, header, sb, dek)
                    if list_only:
                        self.log(f"AEGS container seq={sb['seq']}, documents: {len(entries)}")
                        for e in entries:
                            self.log(f"  - {e['name']} ({e['size_bytes']} bytes)")
                    else:
                        out_dir.mkdir(parents=True, exist_ok=True)
                        for e in entries:
                            data = core.read_document_bytes(f, header, e, dek)
                            (out_dir / e["name"]).write_bytes(data)
                            self.log(f"  + {e['name']} ({len(data)} bytes)")
                        self.log(f"Done! Saved {len(entries)} file(s) to: {out_dir}")
        except Exception as exc:
            self.log(f"ERROR: {exc}")
            messagebox.showerror("Decryption Error", str(exc))


if __name__ == "__main__":
    TrezerDecryptorApp().mainloop()
