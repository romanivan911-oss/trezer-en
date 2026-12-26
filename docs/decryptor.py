#!/usr/bin/env python3
"""Standalone offline decryptor for TREZER / Aegis Vault v2 containers on desktop PCs."""

import argparse
import datetime
import difflib
import getpass
import hashlib
import json
import os
import struct
import sys
import unicodedata
import zlib
from pathlib import Path

try:
    from argon2.low_level import Type, hash_secret_raw
    from nacl.bindings import crypto_aead_xchacha20poly1305_ietf_decrypt
except ImportError as exc:
    sys.stderr.write(
        "Missing dependencies. Install them with:\n"
        "  pip install argon2-cffi pynacl\n"
    )
    raise SystemExit(1) from exc

VERSION = "1.0.0"
MAGIC = b"AEGS"
FORMAT_VERSION = 2
CHUNK_SIZE = 65_536
HEADER_SIZE = 8_192
SLOT_COUNT = 4
SLOT_SIZE = 128
SB_SIZE = 512
SB_A_AT = 1024
SB_B_AT = 1536
CRC_AT = 8188
INDEX_MAGIC = 0x41494458
INDEX_VERSION_V1 = 1
INDEX_VERSION = 2
WIPE_MARKER = b"\xff" * 32


def normalize_phrase(raw: str) -> bytes:
    nfc = unicodedata.normalize("NFC", raw)
    words = []
    for token in nfc.strip().split():
        cleaned = "".join(
            ch
            for ch in token.lower()
            if ch != "-" and not ch.isspace()
        )
        if cleaned:
            words.append(cleaned)
    return " ".join(words).encode("utf-8")


def crc32_le(data: bytes) -> int:
    return zlib.crc32(data) & 0xFFFFFFFF


def derive_chunk_nonce(base_nonce: bytes, counter: int) -> bytes:
    out = bytearray(base_nonce)
    ctr_bytes = struct.pack(">Q", counter)
    for i in range(8):
        out[16 + i] ^= ctr_bytes[i]
    return bytes(out)


def chunk_aad(geom_hash: bytes, index: int) -> bytes:
    return geom_hash + struct.pack("<Q", index)


def parse_header(hb: bytes) -> dict:
    if len(hb) < HEADER_SIZE:
        raise ValueError("Corrupted file: size is smaller than 8192 bytes")
    if hb[0:4] != MAGIC:
        raise ValueError("Invalid container magic (expected AEGS)")
    version = struct.unpack("<I", hb[4:8])[0]
    if version != FORMAT_VERSION:
        raise ValueError(f"Unsupported format version: {version}")
    expected_crc = struct.unpack("<I", hb[CRC_AT:CRC_AT + 4])[0]
    actual_crc = crc32_le(hb[0:CRC_AT])
    if actual_crc != expected_crc:
        raise ValueError("Header checksum (CRC-32) mismatch")

    geom_hash = hb[24:56]
    calc_geom_new = hashlib.sha256(hb[0:16] + hb[88:128]).digest()
    calc_geom_old = hashlib.sha256(hb[0:24] + hb[88:128]).digest()
    if geom_hash not in (calc_geom_new, calc_geom_old):
        raise ValueError("Header geometry hash (geomHash) corrupted")

    salt = hb[56:72]
    m_kib, t_iter, p_par = struct.unpack("<III", hb[72:84])
    base_nonce = hb[88:112]
    slots = [hb[128 + i * SLOT_SIZE : 128 + (i + 1) * SLOT_SIZE] for i in range(SLOT_COUNT)]
    sb_a = hb[SB_A_AT : SB_A_AT + SB_SIZE]
    sb_b = hb[SB_B_AT : SB_B_AT + SB_SIZE]
    return {
        "version": version,
        "geom_hash": geom_hash,
        "salt": salt,
        "m_kib": m_kib,
        "t_iter": t_iter,
        "p_par": p_par,
        "base_nonce": base_nonce,
        "slots": slots,
        "sb_a": sb_a,
        "sb_b": sb_b,
    }


def parse_superblock(sb: bytes) -> dict | None:
    if len(sb) != SB_SIZE:
        return None
    expected_crc = struct.unpack("<I", sb[508:512])[0]
    if crc32_le(sb[0:508]) != expected_crc:
        return None
    seq = struct.unpack("<Q", sb[0:8])[0]
    index_at = struct.unpack("<Q", sb[8:16])[0]
    index_len = struct.unpack("<I", sb[16:20])[0]
    bitmap_hash = sb[20:52]
    nonce0 = sb[52:76]
    nonce1 = sb[76:100]
    return {
        "seq": seq,
        "index_at": index_at,
        "index_len": index_len,
        "bitmap_hash": bitmap_hash,
        "nonces": [nonce0, nonce1],
    }


def pick_latest_superblock(sb_a_raw: bytes, sb_b_raw: bytes) -> dict:
    a = parse_superblock(sb_a_raw)
    b = parse_superblock(sb_b_raw)
    if a is not None and b is not None:
        return a if a["seq"] >= b["seq"] else b
    if a is not None:
        return a
    if b is not None:
        return b
    raise ValueError("Both superblocks are corrupted (CRC-32 error)")


def unwrap_dek(header: dict, phrase_bytes: bytes) -> bytes:
    kek = bytearray(
        hash_secret_raw(
            secret=phrase_bytes,
            salt=header["salt"],
            time_cost=header["t_iter"],
            memory_cost=header["m_kib"],
            parallelism=header["p_par"],
            hash_len=32,
            type=Type.ID,
        )
    )
    try:
        found_dek = None
        for idx, slot in enumerate(header["slots"]):
            if slot[0] == 0:
                continue
            slot_params = slot[36:48]
            slot_nonce = slot[48:72]
            ct_and_tag = slot[72:120]
            aad = MAGIC + struct.pack("<HB", FORMAT_VERSION, idx) + slot_params + header["geom_hash"]
            try:
                plain = crypto_aead_xchacha20poly1305_ietf_decrypt(ct_and_tag, aad, slot_nonce, bytes(kek))
            except Exception:
                continue
            if plain == WIPE_MARKER:
                raise PermissionError("This passphrase does not unlock data (duress marker triggered)")
            if found_dek is None:
                found_dek = plain
        if found_dek is None:
            raise ValueError("Invalid passphrase: no slot could be decrypted")
        return found_dek
    finally:
        for i in range(len(kek)):
            kek[i] = 0


def decode_index(raw: bytes) -> list[dict]:
    if len(raw) < 13:
        raise ValueError("Corrupted index: buffer too short")
    magic, ver, count = struct.unpack("<IBI", raw[0:9])
    if magic != INDEX_MAGIC or ver not in (INDEX_VERSION_V1, INDEX_VERSION):
        raise ValueError("Invalid AIDX index header")
    pos = 9
    entries = []
    for _ in range(count):
        if pos + 10 > len(raw):
            raise ValueError("Index out of bounds while reading entry")
        doc_id, name_len = struct.unpack("<QH", raw[pos : pos + 10])
        pos += 10
        if pos + name_len + 5 > len(raw):
            raise ValueError("Index out of bounds while reading file name")
        name = raw[pos : pos + name_len].decode("utf-8")
        pos += name_len
        fmt = raw[pos]
        pos += 1
        chunk_count = struct.unpack("<I", raw[pos : pos + 4])[0]
        pos += 4
        if pos + chunk_count * 4 + 17 > len(raw):
            raise ValueError("Index out of bounds while reading chunks")
        chunks = list(struct.unpack(f"<{chunk_count}I", raw[pos : pos + chunk_count * 4]))
        pos += chunk_count * 4
        nonces = []
        if ver == INDEX_VERSION:
            if pos + chunk_count * 24 + 17 > len(raw):
                raise ValueError("Index out of bounds while reading nonce")
            for _ in range(chunk_count):
                nonces.append(raw[pos : pos + 24])
                pos += 24
        size_bytes, updated_at, deleted = struct.unpack("<QQB", raw[pos : pos + 17])
        pos += 17
        entries.append(
            {
                "id": doc_id,
                "name": name,
                "format": fmt,
                "chunks": chunks,
                "nonces": nonces,
                "size_bytes": size_bytes,
                "updated_at": updated_at,
                "deleted": deleted != 0,
            }
        )
    return [e for e in entries if not e["deleted"] and e["name"] != "__settings" and e["format"] != 0x7F]


def read_decrypted_index(f, header: dict, sb: dict, dek: bytes) -> list[dict]:
    plain_per_chunk = CHUNK_SIZE - 16
    idx_start = sb["index_at"]
    idx_len = max(1, sb["index_len"])
    buf = bytearray(idx_len * plain_per_chunk)
    offset = 0
    for k in range(idx_len):
        ci = idx_start + k
        f.seek(ci * CHUNK_SIZE)
        cipher = f.read(CHUNK_SIZE)
        if len(cipher) != CHUNK_SIZE:
            raise ValueError(f"Truncated index chunk #{ci}")
        cand = sb.get("nonces", [])[k] if k < len(sb.get("nonces", [])) else b""
        idx_nonce = cand if len(cand) == 24 and any(b != 0 for b in cand) else derive_chunk_nonce(header["base_nonce"], ci)
        opened = crypto_aead_xchacha20poly1305_ietf_decrypt(
            cipher,
            chunk_aad(header["geom_hash"], ci),
            idx_nonce,
            dek,
        )
        n = min(len(opened), len(buf) - offset)
        buf[offset : offset + n] = opened[:n]
        offset += n
    payload_len = struct.unpack("<I", buf[0:4])[0]
    if payload_len > offset - 4:
        raise ValueError("Invalid index payload length")
    encoded = bytes(buf[4 : 4 + payload_len])
    if hashlib.sha256(encoded).digest() != sb["bitmap_hash"]:
        raise ValueError("Index bitmapHash mismatch")
    return decode_index(encoded)


def read_document_bytes(f, header: dict, entry: dict, dek: bytes) -> bytes:
    out = bytearray(entry["size_bytes"])
    off = 0
    for p_idx, ci in enumerate(entry["chunks"]):
        f.seek(ci * CHUNK_SIZE)
        cipher = f.read(CHUNK_SIZE)
        n_list = entry.get("nonces", [])
        cand = n_list[p_idx] if p_idx < len(n_list) else b""
        doc_nonce = cand if len(cand) == 24 and any(b != 0 for b in cand) else derive_chunk_nonce(header["base_nonce"], ci)
        opened = crypto_aead_xchacha20poly1305_ietf_decrypt(
            cipher,
            chunk_aad(header["geom_hash"], ci),
            doc_nonce,
            dek,
        )
        n = min(len(opened), len(out) - off)
        out[off : off + n] = opened[:n]
        off += n
    return bytes(out)


def print_no_args_guide() -> None:
    print(
        "TREZER Decryptor — offline decryption of your vault backup on a PC.\n\n"
        "Required & optional arguments:\n"
        "  --vault <path_to_vault.bin>  Path to the container copied from your phone\n"
        "  --out <output_dir>           Directory to save decrypted notes\n"
        "  --new-only                   Export only new and modified files (recommended)\n"
        "  --diff                       Save added paragraphs to <name>-new-<date>.md\n"
        "  --list                       List documents without decrypting contents\n\n"
        "The 7-word passphrase is prompted interactively without echoing on screen.\n"
        "Example:\n"
        "  python decryptor.py --vault vault-2026-12-15-seq001.bin --out ~/notes --new-only"
    )


def obtain_phrase(use_stdin: bool) -> bytearray:
    if use_stdin:
        raw = sys.stdin.buffer.readline().decode("utf-8")
    else:
        raw = getpass.getpass("Enter 7-word passphrase: ")
    norm = normalize_phrase(raw)
    if not norm:
        raise ValueError("Passphrase cannot be empty")
    return bytearray(norm)


def extract_new_paragraphs(old_text: str, new_text: str) -> str:
    old_paras = [p.strip() for p in old_text.split("\n\n") if p.strip()]
    new_paras = [p.strip() for p in new_text.split("\n\n") if p.strip()]
    sm = difflib.SequenceMatcher(None, old_paras, new_paras)
    added = []
    for tag, _i1, _i2, j1, j2 in sm.get_opcodes():
        if tag in ("insert", "replace"):
            added.extend(new_paras[j1:j2])
    return "\n\n".join(added)


def main(argv: list[str] | None = None) -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    if hasattr(sys.stderr, "reconfigure"):
        sys.stderr.reconfigure(encoding="utf-8")
    if argv is None:
        argv = sys.argv[1:]
    if not argv:
        print_no_args_guide()
        return 0

    parser = argparse.ArgumentParser(prog="decryptor.py", add_help=True)
    parser.add_argument("--version", action="version", version=f"%(prog)s {VERSION}")
    parser.add_argument("--vault", type=Path, required=True, help="Path to container file")
    parser.add_argument("--out", type=Path, help="Output directory")
    parser.add_argument("--new-only", action="store_true", help="Write only new and modified files")
    parser.add_argument("--diff", action="store_true", help="Save added paragraphs to *-new-<date>.md")
    parser.add_argument("--list", action="store_true", help="List documents without decrypting")
    parser.add_argument("--phrase-stdin", action="store_true", help="Read passphrase from stdin")
    args = parser.parse_args(argv)

    if not args.list and args.out is None:
        sys.stderr.write("Error: specify --out <dir> or --list\n")
        return 1

    phrase_buf = None
    dek_buf = None
    try:
        with args.vault.open("rb") as f:
            hb = f.read(HEADER_SIZE)
            header = parse_header(hb)
            sb = pick_latest_superblock(header["sb_a"], header["sb_b"])

            phrase_buf = obtain_phrase(args.phrase_stdin)
            dek = unwrap_dek(header, bytes(phrase_buf))
            dek_buf = bytearray(dek)

            entries = read_decrypted_index(f, header, sb, bytes(dek_buf))
            if args.list:
                print(f"Container seq={sb['seq']}, documents: {len(entries)}")
                for e in entries:
                    dt = datetime.datetime.fromtimestamp(e["updated_at"] / 1000.0).strftime("%Y-%m-%d %H:%M")
                    print(f"  - {e['name']} ({e['size_bytes']} bytes, {dt})")
                return 0

            out_root: Path = args.out
            out_root.mkdir(parents=True, exist_ok=True)
            state_file = out_root / ".decryptor-state.json"
            prev_state = {}
            if state_file.exists():
                prev_state = json.loads(state_file.read_text(encoding="utf-8"))
            prev_docs: dict = prev_state.get("docs", {})
            next_docs: dict = dict(prev_docs)

            written = 0
            for e in entries:
                raw_doc = read_document_bytes(f, header, e, bytes(dek_buf))
                doc_sha = hashlib.sha256(raw_doc).hexdigest()
                doc_name = e["name"]
                date_folder = datetime.datetime.fromtimestamp(
                    (e["updated_at"] or 0) / 1000.0
                ).strftime("%Y-%m-%d")

                if args.new_only and prev_docs.get(doc_name, {}).get("sha256") == doc_sha:
                    continue

                target_dir = out_root / date_folder
                target_dir.mkdir(parents=True, exist_ok=True)
                stem = Path(doc_name).stem
                target_file = target_dir / f"{stem}.md"

                if args.diff and target_file.exists():
                    old_txt = target_file.read_text(encoding="utf-8")
                    new_txt = raw_doc.decode("utf-8")
                    diff_txt = extract_new_paragraphs(old_txt, new_txt)
                    if diff_txt:
                        diff_file = target_dir / f"{stem}-new-{date_folder}.md"
                        diff_file.write_text(diff_txt + "\n", encoding="utf-8")

                target_file.write_bytes(raw_doc)
                next_docs[doc_name] = {"seq": sb["seq"], "sha256": doc_sha}
                written += 1

            state_file.write_text(
                json.dumps({"seq": sb["seq"], "docs": next_docs}, ensure_ascii=False, indent=2),
                encoding="utf-8",
            )
            print(f"Done: files written: {written} (seq={sb['seq']})")
            return 0
    except Exception as exc:
        sys.stderr.write(f"Error: {exc}\n")
        return 1
    finally:
        if phrase_buf is not None:
            for i in range(len(phrase_buf)):
                phrase_buf[i] = 0
        if dek_buf is not None:
            for i in range(len(dek_buf)):
                dek_buf[i] = 0


if __name__ == "__main__":
    raise SystemExit(main())
