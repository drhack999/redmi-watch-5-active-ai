import argparse
import datetime
import hashlib
import hmac
import json
import os
import struct
import sys
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

parser = argparse.ArgumentParser(
    description="Decrypt Xiaomi SPP V2 traffic from an Android btsnoop_hci.log capture."
)
parser.add_argument("btsnoop_path", help="Path to btsnoop_hci.log")
parser.add_argument(
    "auth_key",
    nargs="?",
    default=os.environ.get("XIAOMI_AUTH_KEY", ""),
    help="32-hex watch Auth Key (or set XIAOMI_AUTH_KEY env var)",
)
parser.add_argument(
    "--out-dir",
    default="",
    help="Directory for decoded_packets.txt and voice_ch3_chunks.json (default: alongside input file)",
)
args = parser.parse_args()

BTSNOOP_PATH = os.path.abspath(args.btsnoop_path)
OUT_DIR = os.path.abspath(args.out_dir) if args.out_dir else os.path.join(os.path.dirname(BTSNOOP_PATH), "decoded_out")
os.makedirs(OUT_DIR, exist_ok=True)
AUTH_KEY_HEX = args.auth_key.strip()

if not AUTH_KEY_HEX:
    raise SystemExit("Pass 32-hex auth key as arg2 or XIAOMI_AUTH_KEY environment variable")

AUTH_KEY = bytes.fromhex(AUTH_KEY_HEX)


def ts_to_str(ts_us_1970_epoch):
    us = ts_us_1970_epoch - 0x00dcddb30f2f8000
    dt = datetime.datetime(1970, 1, 1, tzinfo=datetime.timezone.utc) + datetime.timedelta(microseconds=us)
    return dt.strftime("%H:%M:%S.%f")[:-3]


def parse_l2cap_from_btsnoop(path, target_handle=0x0002):
    data = open(path, "rb").read()
    off = 16
    reassembly = {}
    pdus = []
    idx = 0
    while off + 24 <= len(data):
        orig_len, incl_len, flags, drops, ts = struct.unpack(">IIIIQ", data[off:off + 24])
        pkt = data[off + 24:off + 24 + incl_len]
        off += 24 + incl_len
        idx += 1
        if not pkt or pkt[0] != 2 or len(pkt) < 5:
            continue
        direction = "RX" if (flags & 1) else "TX"
        h_pb_bc, dlen = struct.unpack("<HH", pkt[1:5])
        h = h_pb_bc & 0x0FFF
        pb = (h_pb_bc >> 12) & 0x03
        payload = pkt[5:5 + dlen]
        if pb in (0x00, 0x02) and len(payload) >= 4:
            l2len, cid = struct.unpack("<HH", payload[:4])
            reassembly[h] = [l2len, cid, bytearray(payload[4:]), direction, idx, ts]
        elif pb == 0x01 and h in reassembly:
            reassembly[h][2].extend(payload)
        if h in reassembly and len(reassembly[h][2]) >= reassembly[h][0]:
            l2len, cid, l2data, d0, i0, ts0 = reassembly.pop(h)
            if h == target_handle:
                pdus.append((i0, ts0, d0, cid, bytes(l2data[:l2len])))
    return pdus


def extract_rfcomm_uih_payload(l2data):
    if len(l2data) < 4:
        return None
    addr = l2data[0]
    ctrl = l2data[1]
    ftype = ctrl & 0xEF
    pf = (ctrl >> 4) & 1
    if ftype != 0xEF:  # UIH
        return None
    dlci = addr >> 2
    pos = 2
    len0 = l2data[pos]
    pos += 1
    if (len0 & 1) == 0:
        if pos >= len(l2data):
            return None
        len1 = l2data[pos]
        pos += 1
        info_len = (len0 >> 1) | (len1 << 7)
    else:
        info_len = len0 >> 1
    if pf == 1:
        pos += 1  # credit byte
    info = l2data[pos:pos + info_len]
    return dlci, info


def crc16_arc(payload):
    crc = 0
    for b in payload:
        for j in range(8):
            crc <<= 1
            if (((crc >> 16) & 1) ^ ((b >> j) & 1)) == 1:
                crc ^= 0x8005
    rev = 0
    for j in range(16):
        if (crc >> j) & 1:
            rev |= 1 << (15 - j)
    return rev & 0xFFFF


def compute_session_keys(auth_key, phone_nonce, watch_nonce):
    salt = phone_nonce + watch_nonce
    prk = hmac.new(salt, auth_key, hashlib.sha256).digest()
    out = bytearray()
    tmp = b""
    b = 1
    while len(out) < 64:
        tmp = hmac.new(prk, tmp + b"miwear-auth" + bytes([b]), hashlib.sha256).digest()
        out.extend(tmp)
        b += 1
    out = bytes(out[:64])
    return out[0:16], out[16:32], out[32:36], out[36:40]


def aes_ctr(key, data):
    cipher = Cipher(algorithms.AES(key), modes.CTR(key))
    dec = cipher.decryptor()
    return dec.update(data) + dec.finalize()


def read_varint(buf, pos):
    val = 0
    shift = 0
    while pos < len(buf):
        b = buf[pos]
        pos += 1
        val |= (b & 0x7F) << shift
        if not (b & 0x80):
            return val, pos
        shift += 7
    raise ValueError("Truncated varint")


def parse_pb_generic(buf, depth=0):
    pos = 0
    fields = []
    while pos < len(buf):
        tag, pos = read_varint(buf, pos)
        fn = tag >> 3
        wt = tag & 7
        if wt == 0:
            v, pos = read_varint(buf, pos)
            fields.append((fn, "varint", v))
        elif wt == 1:
            v = struct.unpack("<Q", buf[pos:pos + 8])[0]
            pos += 8
            fields.append((fn, "fixed64", v))
        elif wt == 2:
            ln, pos = read_varint(buf, pos)
            if pos + ln > len(buf):
                raise ValueError("Truncated length-delimited field")
            raw = buf[pos:pos + ln]
            pos += ln
            # Check if printable UTF-8 or nested protobuf
            parsed_sub = None
            if ln > 0:
                try:
                    s = raw.decode("utf-8")
                    if all(32 <= ord(c) < 127 or c in "\r\n\t" or ord(c) >= 128 for c in s):
                        parsed_sub = s
                except UnicodeDecodeError:
                    pass
                if parsed_sub is None and depth < 4:
                    try:
                        sub = parse_pb_generic(raw, depth + 1)
                        if sub:
                            parsed_sub = sub
                    except Exception:
                        pass
            if parsed_sub is not None:
                fields.append((fn, "msg/str", parsed_sub, raw.hex()))
            else:
                fields.append((fn, "bytes", raw.hex()))
        elif wt == 5:
            v = struct.unpack("<I", buf[pos:pos + 4])[0]
            pos += 4
            fields.append((fn, "fixed32", v))
        else:
            raise ValueError(f"Unsupported wire type {wt}")
    return fields


def pb_to_pretty(fields):
    out = {}
    for item in fields:
        fn = str(item[0])
        kind = item[1]
        if kind == "msg/str":
            val = pb_to_pretty(item[2]) if isinstance(item[2], list) else item[2]
        else:
            val = item[2]
        if fn in out:
            if not isinstance(out[fn], list):
                out[fn] = [out[fn]]
            out[fn].append(val)
        else:
            out[fn] = val
    return out


pdus = parse_l2cap_from_btsnoop(BTSNOOP_PATH)
streams = {("TX", 4): bytearray(), ("RX", 4): bytearray()}  # DLCI 4 = channel 2 (BTS2 SPPA)
events = []

for i0, ts0, d0, cid, l2data in pdus:
    if cid not in (0x0041, 0x00FA):
        continue
    res = extract_rfcomm_uih_payload(l2data)
    if not res:
        continue
    dlci, info = res
    if dlci != 4 or not info:
        continue
    buf = streams.setdefault((d0, dlci), bytearray())
    buf.extend(info)

    # Extract complete frames
    while len(buf) >= 2:
        if buf[:2] == b"\xba\xdc":
            p = buf.find(b"\xa5\xa5")
            if p == -1:
                events.append((i0, ts0, d0, "V1_VERSION", bytes(buf)))
                buf.clear()
                break
            events.append((i0, ts0, d0, "V1_VERSION", bytes(buf[:p])))
            del buf[:p]
        elif buf[:2] == b"\xa5\xa5":
            if len(buf) < 8:
                break
            plen = struct.unpack("<H", buf[4:6])[0]
            total = 8 + plen
            if len(buf) < total:
                break
            frame = bytes(buf[:total])
            del buf[:total]
            events.append((i0, ts0, d0, "V2", frame))
        else:
            # Resync
            p = buf.find(b"\xa5\xa5")
            if p == -1:
                buf.clear()
            else:
                del buf[:p]

dec_key = None
enc_key = None
dec_nonce = None
enc_nonce = None
phone_nonce = None
watch_nonce = None

voice_chunks = []
decoded_log = []

for i0, ts0, d0, kind, frame in events:
    tstr = ts_to_str(ts0)
    if kind != "V2":
        decoded_log.append(f"[{i0:04d}] {tstr} {d0} {kind} raw={frame.hex()}")
        continue

    ptype = frame[2] & 0x0F
    seq = frame[3]
    plen, given_crc = struct.unpack("<HH", frame[4:8])
    payload = frame[8:8 + plen]
    calc_crc = crc16_arc(payload)
    crc_ok = (calc_crc == given_crc)

    if ptype == 1:  # ACK
        continue
    if ptype == 0:
        decoded_log.append(f"[{i0:04d}] {tstr} {d0} NACK seq={seq}")
        continue
    if ptype == 2:
        op = payload[0] if payload else -1
        decoded_log.append(f"[{i0:04d}] {tstr} {d0} SESSION_CONFIG seq={seq} op={op} crc={crc_ok} data={payload.hex()}")
        continue
    if ptype != 3:
        decoded_log.append(f"[{i0:04d}] {tstr} {d0} TYPE_{ptype} seq={seq} data={payload.hex()}")
        continue

    if len(payload) < 2:
        continue
    ch = payload[0] & 0x0F
    op = payload[1]
    body = payload[2:]

    if op == 2:
        key = dec_key if d0 == "RX" else enc_key
        if key is None:
            decoded_log.append(f"[{i0:04d}] {tstr} {d0} ch={ch} ENCRYPTED_NO_KEY len={len(body)}")
            continue
        plain = aes_ctr(key, body)
    else:
        plain = body

    if ch == 1:
        try:
            pb = pb_to_pretty(parse_pb_generic(plain))
            # Check auth nonces
            if pb.get("1") == 1 and pb.get("2") == 26:
                auth = pb.get("3", {})
                if "30" in auth and "1" in auth["30"]:
                    phone_nonce = bytes.fromhex(auth["30"]["1"])
                if "31" in auth and "1" in auth["31"]:
                    watch_nonce = bytes.fromhex(auth["31"]["1"])
                    watch_hmac = bytes.fromhex(auth["31"]["2"])
                    dec_key, enc_key, dec_nonce, enc_nonce = compute_session_keys(AUTH_KEY, phone_nonce, watch_nonce)
                    confirm = hmac.new(dec_key, watch_nonce + phone_nonce, hashlib.sha256).digest()
                    decoded_log.append(f"  >>> AUTH KEY VERIFIED={confirm == watch_hmac} decKey={dec_key.hex()} encKey={enc_key.hex()}")
            decoded_log.append(f"[{i0:04d}] {tstr} {d0} ch={ch} op={op} seq={seq} PB={json.dumps(pb, ensure_ascii=False)}")
        except Exception as e:
            decoded_log.append(f"[{i0:04d}] {tstr} {d0} ch={ch} op={op} seq={seq} PB_ERR={e} plain={plain.hex()}")
    else:
        decoded_log.append(f"[{i0:04d}] {tstr} {d0} ch={ch} op={op} seq={seq} len={len(plain)} RAW={plain[:64].hex()}")
        if ch == 3:
            voice_chunks.append((i0, tstr, d0, plain))

out_log_path = os.path.join(OUT_DIR, "decoded_packets.txt")
with open(out_log_path, "w", encoding="utf-8") as f:
    f.write("\n".join(decoded_log))

voice_bin_path = os.path.join(OUT_DIR, "voice_ch3_chunks.json")
with open(voice_bin_path, "w", encoding="utf-8") as f:
    json.dump([{"idx": i, "time": t, "dir": d, "len": len(p), "hex": p.hex()} for i, t, d, p in voice_chunks], f, indent=2)

print(f"Wrote {len(decoded_log)} lines to {out_log_path}")
print(f"Captured {len(voice_chunks)} ch=3 voice chunks to {voice_bin_path}")
print("\n--- SAMPLE DECODED LINES ---")
for line in decoded_log[:120]:
    print(line[:220])
