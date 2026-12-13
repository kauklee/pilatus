#!/usr/bin/env python3
"""
Pilatus backup -> CSV

Reads an encrypted backup exported from the Pilatus app (the .vkbackup file), asks for the
master key, and writes a CSV file that the app can import again (Backup & import > Import from CSV).

    python pilatus_backup_to_csv.py                      (asks for the file)
    python pilatus_backup_to_csv.py Pilatus-backup-2026-12-10.vkbackup
    python pilatus_backup_to_csv.py backup.vkbackup -o passwords.csv
    python pilatus_backup_to_csv.py backup.vkbackup --per-category

No installation is needed. If the "cryptography" package happens to be installed it is used
(faster); otherwise a built-in pure-Python AES-GCM is used, which is plenty fast for a vault.

CSV layout (what the app expects):

    name, login name, password, key:value, key:value, ..., notes

THE CSV CONTAINS YOUR PASSWORDS IN PLAIN TEXT. Delete it (and empty the recycle bin) once you
have imported it.

Things to know:
  * The CSV has no category column. The app asks which category to import into. Use
    --per-category to write one CSV per category so each can be imported into the right place.
  * A ':' inside a note's key would be mistaken for the key/value separator, so it is replaced
    by '-' (the script tells you when this happens). A ':' inside a value is fine.
  * The app trims spaces at the start and end of every cell when it imports.
  * If the master key has non-ASCII characters it is read as UTF-8, as the app does.
"""

import argparse
import base64
import binascii
import csv
import getpass
import hashlib
import hmac
import json
import os
import re
import sys

# Must match Crypto.kt in the app. It still says "vaultkeeper" (the app's old name) on purpose:
# it is part of the encryption, and changing it would make existing backups unreadable.
AAD = b"vaultkeeper:v1"
KDF_NAME = "PBKDF2WithHmacSHA256"
MAX_ATTEMPTS = 3


class BackupError(Exception):
    """A problem with the file itself."""


class WrongKey(Exception):
    """The master key is wrong, or the file was damaged."""


# --------------------------------------------------------------------------------------------
# AES-256-GCM decryption (uses "cryptography" if present, otherwise pure Python)
# --------------------------------------------------------------------------------------------

_SBOX = []


def _build_sbox():
    sbox = [0] * 256
    p = q = 1
    while True:
        p = p ^ ((p << 1) & 0xFF) ^ (0x1B if p & 0x80 else 0)  # p *= 3
        q ^= (q << 1) & 0xFF
        q ^= (q << 2) & 0xFF
        q ^= (q << 4) & 0xFF
        if q & 0x80:
            q ^= 0x09  # q /= 3
        x = q ^ _rotl8(q, 1) ^ _rotl8(q, 2) ^ _rotl8(q, 3) ^ _rotl8(q, 4)
        sbox[p] = (x ^ 0x63) & 0xFF
        if p == 1:
            break
    sbox[0] = 0x63
    return sbox


def _rotl8(x, n):
    return ((x << n) | (x >> (8 - n))) & 0xFF


def _xtime(a):
    a <<= 1
    return (a ^ 0x11B) & 0xFF if a & 0x100 else a


def _expand_key(key):
    """AES-256 key schedule: 15 round keys of 16 bytes."""
    nk, nr = 8, 14
    w = [list(key[4 * i:4 * i + 4]) for i in range(nk)]
    rcon = 1
    for i in range(nk, 4 * (nr + 1)):
        t = list(w[i - 1])
        if i % nk == 0:
            t = [_SBOX[b] for b in t[1:] + t[:1]]
            t[0] ^= rcon
            rcon = _xtime(rcon)
        elif i % nk == 4:
            t = [_SBOX[b] for b in t]
        w.append([w[i - nk][j] ^ t[j] for j in range(4)])
    return [sum(w[4 * r:4 * r + 4], []) for r in range(nr + 1)]


def _encrypt_block(round_keys, block):
    s = [b ^ k for b, k in zip(block, round_keys[0])]
    for rnd in range(1, 15):
        s = [_SBOX[b] for b in s]
        # ShiftRows (state is column-major: index = 4 * column + row)
        s = [s[4 * ((c + r) % 4) + r] for c in range(4) for r in range(4)]
        if rnd != 14:  # MixColumns
            out = []
            for c in range(4):
                a0, a1, a2, a3 = s[4 * c:4 * c + 4]
                t = a0 ^ a1 ^ a2 ^ a3
                out += [
                    a0 ^ t ^ _xtime(a0 ^ a1),
                    a1 ^ t ^ _xtime(a1 ^ a2),
                    a2 ^ t ^ _xtime(a2 ^ a3),
                    a3 ^ t ^ _xtime(a3 ^ a0),
                ]
            s = out
        s = [b ^ k for b, k in zip(s, round_keys[rnd])]
    return bytes(s)


def _gf_mult(x, y):
    """Multiplication in GF(2^128) as defined for GCM."""
    r = 0xE1 << 120
    z = 0
    v = y
    for i in range(127, -1, -1):
        if (x >> i) & 1:
            z ^= v
        v = (v >> 1) ^ r if v & 1 else v >> 1
    return z


def _ghash(h, aad, ciphertext):
    def pad(b):
        return b + b"\x00" * (-len(b) % 16)

    data = pad(aad) + pad(ciphertext) + (len(aad) * 8).to_bytes(8, "big") + (len(ciphertext) * 8).to_bytes(8, "big")
    y = 0
    for i in range(0, len(data), 16):
        y = _gf_mult(y ^ int.from_bytes(data[i:i + 16], "big"), h)
    return y.to_bytes(16, "big")


def _gcm_decrypt_pure(key, nonce, data, aad):
    if len(data) < 16 or len(nonce) != 12 or len(key) != 32:
        raise WrongKey()
    ciphertext, tag = data[:-16], data[-16:]
    if not _SBOX:
        _SBOX.extend(_build_sbox())
    round_keys = _expand_key(key)
    h = int.from_bytes(_encrypt_block(round_keys, bytes(16)), "big")

    # Check the authentication tag first; never return unauthenticated data.
    j0 = nonce + b"\x00\x00\x00\x01"
    expected = bytes(a ^ b for a, b in zip(_ghash(h, aad, ciphertext), _encrypt_block(round_keys, j0)))
    if not hmac.compare_digest(expected, tag):
        raise WrongKey()

    out = bytearray()
    for block_no, i in enumerate(range(0, len(ciphertext), 16)):
        counter = nonce + (block_no + 2).to_bytes(4, "big")
        stream = _encrypt_block(round_keys, counter)
        chunk = ciphertext[i:i + 16]
        out += bytes(a ^ b for a, b in zip(chunk, stream))
    return bytes(out)


def aes_gcm_decrypt(key, nonce, data, aad):
    try:
        from cryptography.exceptions import InvalidTag
        from cryptography.hazmat.primitives.ciphers.aead import AESGCM
    except ImportError:
        return _gcm_decrypt_pure(key, nonce, data, aad)
    try:
        return AESGCM(key).decrypt(nonce, data, aad)
    except InvalidTag:
        raise WrongKey()


# --------------------------------------------------------------------------------------------
# Reading the backup
# --------------------------------------------------------------------------------------------

def load_backup(path):
    """Parses the backup file and checks it looks like a Pilatus vault. Does not decrypt."""
    try:
        with open(path, "rb") as f:
            raw = f.read(20 * 1024 * 1024 + 1)
    except OSError as e:
        raise BackupError("Could not read the file: %s" % e.strerror)
    if len(raw) > 20 * 1024 * 1024:
        raise BackupError("That file is too large to be a Pilatus backup.")
    try:
        o = json.loads(raw.decode("utf-8-sig"))
        if o["v"] != 1 or o.get("kdf") != KDF_NAME:
            raise ValueError
        iterations = int(o["iter"])
        salt = base64.b64decode(o["salt"], validate=True)
        nonce = base64.b64decode(o["nonce"], validate=True)
        data = base64.b64decode(o["data"], validate=True)
        if not (1_000 <= iterations <= 10_000_000 and len(salt) >= 8 and len(nonce) == 12 and len(data) >= 16):
            raise ValueError
    except (ValueError, KeyError, TypeError, binascii.Error, UnicodeDecodeError):
        raise BackupError("That file is not a Pilatus backup.")
    return {"iter": iterations, "salt": salt, "nonce": nonce, "data": data}


def decrypt_backup(backup, master):
    """Returns the vault as a dict. Raises WrongKey for a wrong master key or a damaged file."""
    key = hashlib.pbkdf2_hmac("sha256", master.encode("utf-8"), backup["salt"], backup["iter"], dklen=32)
    plain = aes_gcm_decrypt(key, backup["nonce"], backup["data"], AAD)
    try:
        vault = json.loads(plain.decode("utf-8"))
        vault["categories"], vault["entries"]
    except (ValueError, KeyError, TypeError):
        raise BackupError("The backup decrypted, but its contents are not in the expected format.")
    return vault


# --------------------------------------------------------------------------------------------
# Writing the CSV
# --------------------------------------------------------------------------------------------

def _sort_key(text):
    return (text or "").lower()


def clean_notes(entry, changed):
    """The entry's key/value notes as (key, value) pairs the app can read back from a CSV cell."""
    notes = []
    for n in entry.get("notes") or []:
        key = str(n.get("key", ""))
        value = str(n.get("value", ""))
        if not key.strip() and not value.strip():
            continue
        if ":" in key:
            key = key.replace(":", "-")
            changed.add(str(entry.get("name", "")))
        notes.append((key, value))
    return notes


def build_rows(entries, changed):
    """[(name, login, password, [(key, value), ...], paragraph), ...] in the app's order."""
    rows = []
    for e in entries:
        rows.append((
            str(e.get("name", "")),
            str(e.get("loginName", "")),
            str(e.get("password", "")),
            clean_notes(e, changed),
            str(e.get("paragraph", "")),
        ))
    return rows


def write_csv(path, rows, force):
    slots = max([len(r[3]) for r in rows], default=0)
    flags = os.O_WRONLY | os.O_CREAT | (os.O_TRUNC if force else os.O_EXCL)
    try:
        fd = os.open(path, flags, 0o600)  # readable only by you (on systems that support it)
    except FileExistsError:
        raise BackupError("%s already exists. Choose another name with -o, or add --force." % path)
    except OSError as e:
        raise BackupError("Could not create %s: %s" % (path, e.strerror))
    # utf-8-sig adds a byte-order mark so Excel shows accented characters correctly. The app ignores it.
    with os.fdopen(fd, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.writer(f, lineterminator="\r\n")
        w.writerow(["name", "login name", "password"] + ["key:value"] * slots + ["notes"])
        for name, login, password, notes, paragraph in rows:
            cells = [name, login, password]
            cells += ["%s:%s" % (k, v) for k, v in notes]
            cells += [""] * (slots - len(notes))  # keep every row the same width
            cells.append(paragraph)
            w.writerow(cells)


def safe_filename(text):
    cleaned = re.sub(r'[\\/:*?"<>|\x00-\x1f]+', "_", text).strip(" .")
    return cleaned or "category"


# --------------------------------------------------------------------------------------------
# Command line
# --------------------------------------------------------------------------------------------

def ask_for_path():
    path = input("Path to the exported backup file (.vkbackup): ").strip()
    # Dragging a file into a Windows terminal wraps the path in quotes.
    if len(path) >= 2 and path[0] == path[-1] and path[0] in "\"'":
        path = path[1:-1]
    return path


def main(argv=None):
    ap = argparse.ArgumentParser(description="Convert an encrypted Pilatus backup into a CSV the app can import.")
    ap.add_argument("backup", nargs="?", help="the exported .vkbackup file")
    ap.add_argument("-o", "--output", help="CSV file to write (default: next to the backup)")
    ap.add_argument("--per-category", action="store_true",
                    help="write one CSV per category into a folder, so each imports into the right category")
    ap.add_argument("--force", action="store_true", help="overwrite existing output")
    args = ap.parse_args(argv)

    path = args.backup or ask_for_path()
    try:
        backup = load_backup(path)

        vault = None
        for attempt in range(1, MAX_ATTEMPTS + 1):
            master = getpass.getpass("Master key (typing is hidden): ")
            print("Decrypting (this takes a moment)...", flush=True)
            try:
                vault = decrypt_backup(backup, master)
                break
            except WrongKey:
                left = MAX_ATTEMPTS - attempt
                print("Wrong master key for this backup, or the file is damaged.%s"
                      % (" Try again." if left else ""), file=sys.stderr)
        if vault is None:
            return 1

        categories = {c["id"]: c for c in vault["categories"]}
        entries = sorted(
            vault["entries"],
            key=lambda e: (_sort_key(categories.get(e.get("categoryId"), {}).get("name")), _sort_key(e.get("name"))),
        )
        if not entries:
            print("The backup is empty. Nothing to write.")
            return 0

        stem = os.path.splitext(path)[0]
        changed = set()
        written = []
        if args.per_category:
            folder = args.output or (stem + "-csv")
            try:
                os.makedirs(folder, exist_ok=True)
            except OSError as e:
                raise BackupError("Could not create folder %s: %s" % (folder, e.strerror))
            groups = {}
            for e in entries:
                cat = categories.get(e.get("categoryId"), {}).get("name") or "Uncategorised"
                groups.setdefault(cat, []).append(e)
            for cat, items in groups.items():
                out = os.path.join(folder, safe_filename(cat) + ".csv")
                write_csv(out, build_rows(items, changed), args.force)
                written.append((out, len(items)))
        else:
            out = args.output or (stem + ".csv")
            write_csv(out, build_rows(entries, changed), args.force)
            written.append((out, len(entries)))
    except BackupError as e:
        print("Error: %s" % e, file=sys.stderr)
        return 1
    except (KeyboardInterrupt, EOFError):
        print("\nCancelled.", file=sys.stderr)
        return 1

    print()
    for out, count in written:
        print("Wrote %d %s to %s" % (count, "name" if count == 1 else "names", out))
    if changed:
        print("Note: a ':' in a note's key was replaced by '-' for: " + ", ".join(sorted(changed)))
    print()
    print("WARNING: the CSV holds your passwords in plain text. In the app use")
    print("Backup & import > Import from CSV, then delete the CSV and empty the recycle bin.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
