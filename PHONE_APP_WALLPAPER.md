# Phone app → car: send a wallpaper over BLE

*For the phone app developer. Everything the app needs to send a picture that becomes a background in the cockpit (Settings > Background).*

## 1. Connect

| | |
|---|---|
| Advertised name | `Visteon-Cluster` |
| Advertised service UUID | `7f510000-9b3d-4fa2-8c1e-6d5b02a10001` (the backend's main service) |
| Pairing / bonding | **Required.** Like the navigation characteristics, writes need an encrypted (paired) link. |
| MTU | Android: `requestMtu(517)` right after connecting (iOS negotiates automatically). |

Scan for the main service UUID, connect, then discover services. The wallpaper service sits on the same connection:

| | UUID | Properties |
|---|---|---|
| **Wallpaper service** | `7f510020-9b3d-4fa2-8c1e-6d5b02a10001` | |
| **Wallpaper characteristic** | `7f510006-9b3d-4fa2-8c1e-6d5b02a10001` | Write (with response), Notify |

## 2. Prepare the picture

1. Let the user pick a photo.
2. Centre-crop and resize it to **1024 × 600** (the car screen).
3. Encode as **JPEG**, quality about 80. It must be **400 KB or less**; lower the quality if it is bigger.
4. Name: what the user typed, or the photo name. Up to 40 characters; letters, digits, space, `-` and `_` are kept, other characters are removed.

## 3. Packets

Each write is one packet: a **12-byte header** followed by the payload. This is the same header the app already uses for navigation messages, with type **6**.

| Bytes | Field | Value |
|---|---|---|
| 0 | version | `1` |
| 1 | type | `6` (wallpaper) |
| 2–5 | id | uint32, little-endian. A new random number for each picture |
| 6–7 | index | uint16, little-endian. `0 … count-1` |
| 8–9 | count | uint16, little-endian. Total packets, including packet 0 |
| 10–11 | length | uint16, little-endian. Payload bytes in this packet |

- **Packet 0** payload: UTF-8 JSON, no spaces needed:
  `{"name":"Beach","size":54996,"crc32":2968857339}`
  - `size`: JPEG length in bytes.
  - `crc32`: standard CRC-32 of the JPEG bytes as an unsigned number (the same value as Python `zlib.crc32` or Java `java.util.zip.CRC32`).
- **Packets 1 … count-1**: the JPEG bytes, in order.
- Payload per packet = **MTU − 15** (MTU − 3 ATT bytes − 12 header bytes), at most 500. With MTU 185 that is 170; with MTU 517 it is 500.
- Use **Write With Response** for every packet, and send the next packet only after the previous write has completed.

### Example (54 996-byte JPEG, MTU 185 → 170-byte payloads, 325 packets)

```
packet 0:   01 06 07 00 00 00 00 00 45 01 30 00 | {"name":"Beach","size":54996,"crc32":2968857339}
packet 1:   01 06 07 00 00 00 01 00 45 01 aa 00 | first 170 JPEG bytes (starts FF D8 FF)
...
packet 324: 01 06 07 00 00 00 44 01 45 01 56 00 | last 86 JPEG bytes (ends FF D9)
```
(id = 7, count = 0x0145 = 325, length 0x30 = 48, 0xaa = 170, 0x56 = 86.)

## 4. What the car answers (Notify)

Subscribe to notifications on the wallpaper characteristic. The car sends small UTF-8 JSON messages:

| When | Message |
|---|---|
| After packet 0, then every 32 packets | `{"id":7,"state":"receiving","received":5270,"total":54996}` |
| Done | `{"id":7,"state":"saved","received":54996,"total":54996}` |
| Error | `{"id":7,"state":"failed","reason":"checksum"}` |

Reasons: `too_large` (over 400 KB), `checksum` (size or CRC does not match, so resend), `not_jpeg`, `bad_header`, `bad_packet`, `timeout` (no packet for 60 s), `storage_full` (30 pictures already; the user deletes some in Settings).

Show a progress bar from `received / total`. On `saved`, the picture appears in **Settings > Background** on the car, and the user taps it there to use it.

## 5. Rules

1. One picture at a time. Starting a new id cancels an unfinished one.
2. Writing the same packet twice is harmless. Packets can arrive in any order, but in-order sending is simplest.
3. If the link drops, start again with a new id.
4. Expect about 5–15 seconds for a 150 KB picture with MTU 517, and longer with MTU 185.

## 6. Snippets

**Android (Kotlin, API 33+):**
```kotlin
val svc  = gatt.getService(UUID.fromString("7f510020-9b3d-4fa2-8c1e-6d5b02a10001"))
val chr  = svc.getCharacteristic(UUID.fromString("7f510006-9b3d-4fa2-8c1e-6d5b02a10001"))
fun header(id: Int, index: Int, count: Int, len: Int): ByteArray =
    ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        .put(1).put(6).putInt(id).putShort(index.toShort()).putShort(count.toShort()).putShort(len.toShort()).array()
// for each packet: wait for onCharacteristicWrite before the next one
gatt.writeCharacteristic(chr, header(id, i, count, payload.size) + payload,
                         BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT)
```

**Flutter (flutter_blue_plus):**
```dart
final bd = ByteData(12)..setUint8(0, 1)..setUint8(1, 6)..setUint32(2, id, Endian.little)
  ..setUint16(6, i, Endian.little)..setUint16(8, count, Endian.little)..setUint16(10, payload.length, Endian.little);
await chr.write([...bd.buffer.asUint8List(), ...payload], withoutResponse: false);
```

## 7. Test without the car

`tools/send_wallpaper.py` in the cockpit zip builds exactly these packets and runs them through the same receiver code the car uses (`pi-wallpaper/wallpaper_protocol.py`). Compare the app's packets with `frame()` in that file.
