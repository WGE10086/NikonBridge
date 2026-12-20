#!/usr/bin/env python3
"""
NikonBridge PTP/IP wire-format simulator.

Mirrors the byte-level logic in Kotlin (PtpIo.kt / PtpClient.kt) against an
in-process fake camera, to verify:
  * Init_Command / Init_Event handshake framing
  * OperationRequest layout (dataPhase, u16 op, u32 txn, params)
  * data phase (StartData / Data / EndData with txn prefix)
  * OperationResponse layout (u16 code + u32 txn + u32 params)
  * GetDeviceInfo / GetObjectHandles dataset parsing

This validates protocol logic without a physical camera or Android SDK.
"""
import struct

PORT = 15740
PKT_INIT_COMMAND_REQUEST, PKT_INIT_COMMAND_ACK = 1, 2
PKT_INIT_EVENT_REQUEST, PKT_INIT_EVENT_ACK = 3, 4
PKT_OPERATION_REQUEST, PKT_OPERATION_RESPONSE = 6, 7
PKT_START_DATA, PKT_DATA, PKT_END_DATA = 9, 10, 12

OP_GET_DEVICE_INFO, OP_OPEN_SESSION = 0x1001, 0x1002
OP_GET_OBJECT_HANDLES, OP_GET_PARTIAL_OBJECT = 0x1007, 0x101B
RESP_OK = 0x2001

# ---- little-endian helpers (mirror of Le) --------------------------------
def u16(v): return struct.pack('<H', v & 0xFFFF)
def u32(v): return struct.pack('<I', v & 0xFFFFFFFF)
def u64(v): return struct.pack('<Q', v & 0xFFFFFFFFFFFFFFFF)
def rd_u16(b, o): return struct.unpack_from('<H', b, o)[0]
def rd_u32(b, o): return struct.unpack_from('<I', b, o)[0]

def ptp_string(s):
    # PTP string: u8 character count (incl. terminator) + UTF-16LE code units
    units = list(s) + [chr(0)]
    return struct.pack('B', len(units)) + b''.join(u16(ord(c)) for c in units)

def frame(pkt_type, payload):
    return u32(8 + len(payload)) + u32(pkt_type) + payload

def parse_frame(buf, off):
    length, ptype = rd_u32(buf, off), rd_u32(buf, off + 4)
    return ptype, buf[off + 8: off + length], off + length

# ---- fake camera ----------------------------------------------------------
def fake_device_info():
    # Correct PTP DeviceInfo layout (matches Datasets.deviceInfo)
    ops = [OP_GET_DEVICE_INFO, OP_OPEN_SESSION, OP_GET_OBJECT_HANDLES, OP_GET_PARTIAL_OBJECT]
    def u16arr(vals): return u32(len(vals)) + b''.join(u16(v) for v in vals)
    data = (u16(100) +          # standard version
            u32(0) +            # vendor extension id
            u16(0) +            # vendor extension version
            ptp_string('') +    # vendor extension description
            u16(0) +            # functional mode
            u16arr(ops) +       # operations supported (u16 array)
            u16arr([]) +        # events
            u16arr([]) +        # device properties
            u16arr([]) +        # capture formats
            u16arr([]) +        # image formats
            ptp_string('NIKON CORPORATION') +
            ptp_string('NIKON Z6II') +
            ptp_string('1.00') +
            ptp_string('123456'))
    return data

def op_response(txn, code=RESP_OK, params=None):
    params = params or []
    payload = u16(code) + u32(txn) + b''.join(u32(p) for p in params)
    return frame(PKT_OPERATION_RESPONSE, payload)

def data_phase(txn, data):
    # StartData carries txn + u64 total; Data/EndData carry txn prefix
    out = frame(PKT_START_DATA, u32(txn) + u64(len(data)))
    chunk = 64 * 1024
    for i in range(0, len(data), chunk):
        out += frame(PKT_DATA, u32(txn) + data[i:i + chunk])
    out += frame(PKT_END_DATA, u32(txn))
    return out

# ---- client-side encode (mirror of Kotlin) --------------------------------
def operation_request(op, txn, params, has_data_out=False):
    payload = u32(2 if has_data_out else 1) + u16(op) + u32(txn)
    payload += b''.join(u32(p) for p in params)
    return frame(PKT_OPERATION_REQUEST, payload)

# ---- tests ----------------------------------------------------------------
def test_handshake():
    guid = bytes(range(16))
    name = 'NikonBridge'.encode('utf-16-le') + b'\x00\x00'
    payload = guid + name + u32(0x00010000)
    pkt = frame(PKT_INIT_COMMAND_REQUEST, payload)
    ptype, body, _ = parse_frame(pkt, 0)
    assert ptype == PKT_INIT_COMMAND_REQUEST
    assert body[:16] == guid
    assert rd_u32(body, len(body) - 4) == 0x00010000
    ack = frame(PKT_INIT_COMMAND_ACK, u32(1) + guid + ptp_string('NIKON Z6II'))
    atype, abody, _ = parse_frame(ack, 0)
    assert atype == PKT_INIT_COMMAND_ACK and rd_u32(abody, 0) == 1
    print('  [OK] handshake framing')

def test_operation_request():
    req = operation_request(OP_GET_OBJECT_HANDLES, 7, [0xFFFFFFFF, 0, 0])
    ptype, body, _ = parse_frame(req, 0)
    assert ptype == PKT_OPERATION_REQUEST
    assert rd_u32(body, 0) == 1          # no data out
    assert rd_u16(body, 4) == OP_GET_OBJECT_HANDLES
    assert rd_u32(body, 6) == 7
    assert rd_u32(body, 10) == 0xFFFFFFFF
    print('  [OK] operation request layout')

def test_data_phase_and_response():
    txn = 3
    data = fake_device_info()
    # PTP/IP device-to-host order: StartData -> Data -> EndData -> OperationResponse
    stream = data_phase(txn, data) + op_response(txn)
    collected = b''
    off = 0
    saw_response = False
    while off < len(stream):
        ptype, body, off = parse_frame(stream, off)
        if ptype == PKT_START_DATA:
            assert rd_u32(body, 0) == txn
            assert struct.unpack_from('<Q', body, 4)[0] == len(data)
        elif ptype in (PKT_DATA, PKT_END_DATA):
            assert rd_u32(body, 0) == txn
            collected += body[4:]
        elif ptype == PKT_OPERATION_RESPONSE:
            assert rd_u16(body, 0) == RESP_OK
            saw_response = True
    assert collected == data
    assert saw_response
    print('  [OK] data phase + response (data before response)')

def test_device_info_parse():
    raw = fake_device_info()
    off = 0
    rd_u16(raw, off); off += 2    # standard version
    rd_u32(raw, off); off += 4    # vendor extension id
    rd_u16(raw, off); off += 2    # vendor extension version
    def skip_str(buf, o):
        n = buf[o]                # u8 char count
        return o + 1 + n * 2
    def read_str(buf, o):
        n = buf[o]
        enc = buf[o + 1: o + 1 + (n - 1) * 2]  # drop terminator
        return enc.decode('utf-16-le')
    off = skip_str(raw, off)      # vendor desc
    rd_u16(raw, off); off += 2    # functional mode
    def skip_u16arr(buf, o):
        n = rd_u32(buf, o)
        return o + 4 + n * 2
    op_count = rd_u32(raw, off)
    ops = [rd_u16(raw, off + 4 + 2 * i) for i in range(op_count)]
    off = skip_u16arr(raw, off)
    for _ in range(4):            # events, props, capture, image formats
        off = skip_u16arr(raw, off)
    maker = read_str(raw, off); off = skip_str(raw, off)
    model = read_str(raw, off); off = skip_str(raw, off)
    assert model == 'NIKON Z6II' and maker == 'NIKON CORPORATION'
    assert OP_GET_DEVICE_INFO in ops
    print('  [OK] device info dataset parsing', f'(model={model}, ops={len(ops)})')

def test_partial_object():
    txn = 9
    payload = data_phase(txn, b'JPEGDATA' * 100)
    # client uses GetPartialObject -> data phase then response params carry byte count
    stream = payload + op_response(txn, RESP_OK, [800])
    total = 0
    reported = None
    off = 0
    while off < len(stream):
        ptype, body, off = parse_frame(stream, off)
        if ptype in (PKT_DATA, PKT_END_DATA):
            total += len(body) - 4
        elif ptype == PKT_OPERATION_RESPONSE:
            reported = rd_u32(body, 6)
    assert reported == 800
    assert total == 800
    print('  [OK] partial object streaming (reported=800, read=800)')

if __name__ == '__main__':
    print('PTP/IP simulator (mirrors NikonBridge Kotlin wire logic)')
    test_handshake()
    test_operation_request()
    test_data_phase_and_response()
    test_device_info_parse()
    test_partial_object()
    print('ALL PROTOCOL TESTS PASSED')
