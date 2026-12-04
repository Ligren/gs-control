# UGREEN PowerRoam Bluetooth protocol

Worked out from the vendor app (PowerRoam 1.1.13) and checked against a
GS1200. Offsets are into the payload. Multi-byte values are little-endian.

## Transport

- GATT service `0000ABF0-0000-1000-8000-00805F9B34FB`
- Write without response to `ABF1`; notifications on `ABF2` (enable via CCCD)
- Ask for MTU 500. No pairing or authentication.
- The station starts pushing its state as soon as notifications are on, in
  zero-padded notifications that can hold several frames or split one.

## Frame

```
5A A5 | addr (2) | cmd (1) | len (2, LE) | payload | CRC16 (low byte first)
```

- CRC is Modbus CRC16 (poly 0xA001, init 0xFFFF) over addr through payload.
- The phone sends with addr `A1 C0`; the station replies with `C0 A1`.

## Commands

| Cmd | Direction | Meaning |
|---|---|---|
| 01 | report | Fault bitfield. Code = byte index × 8 + bit + 1 (F45 = AC input overfrequency) |
| 03 | write | Self-check: payload `01` |
| 05 | request / report | Serial, ASCII. Two 15-character serials joined; characters 2-3 are the model (06, 12, 22) |
| 06 | request / report | Firmware versions, 6 bytes per module: BMU, BMS, inverter DC, inverter AC, ... Each version is bytes 2.1.0 of its group |
| 09 | report | u16 @19 minutes to full, u16 @21 minutes remaining, u8 @23 battery % |
| 0B | report | u16 @6 AC output watts |
| 0C | report | u16 watts: USB-C 2 @0, USB-C 1 @2, USB-A 2 @4, USB-A 1 @6, DC @8 |
| 0F | report | u16 @0 total input watts, u16 @2 total output watts |
| 10 | report / write | Screen brightness: 0 high, 1 standard, 2 low |
| 11 | report / write | Screen timeout: 0 10 s, 1 30 s, 2 1 min, 3 5 min, 4 30 min, 5 never |
| 12 | report / write | Work mode: 0 standard, 1 power-saving, 3 always-on |
| 13 | report / write | Flashlight: 0 off, 1 low, 2 high, 3 strobe, 4 SOS |
| 14 | report / write | DC charge current: 0 4 A, 1 6 A, 2 8 A |
| 15 | report / write | Low-battery alert: 0 5 %, 1 10 %, 2 20 % |
| 16 | report / write | Switches, see below |
| 17 | report / write | Timer: `ac dc lamp usb time cap`. Time in half-hours (01 02 04 08 0C 18); cap 32 / 1E / 14 / 0A = 50 / 30 / 20 / 10 %; all zero clears |
| 18 | report | GS2200: u16 watts USB-C 3 @18, USB-C 4 @20, RV @22 |
| 19 | report | Expansion battery: index @0, charge % @1 |
| 20-22 | | Wi-Fi provisioning (not implemented here) |
| F0-F4 | | Firmware update (not implemented here) |

## Switches (cmd 16)

The report is 12 bytes:

| Index | Meaning |
|---|---|
| 0 | Quiet mode |
| 1 | Low-battery warning active (read-only) |
| 2 | USB output |
| 3 | DC output |
| 4 | AC frequency: 0 = 50 Hz, 1 = 60 Hz |
| 5 | Warning sound (not exposed by the vendor app) |
| 6 | U-Turbo |
| 7 | AC output |
| 8 | Battery preservation |
| 9 | Child lock |
| 10 | Key beep, inverted: 0 = on |
| 11 | Standby |

To change one, send cmd 16 with 11 bytes: the last report with index 1
removed and the one value changed. The station answers with a fresh report.
Writing 1 to standby switches every output off; it is left with the buttons
on the station.
