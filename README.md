# GS1200 control

A minimal Android app for a UGREEN PowerRoam GS1200 power station, written so
the station can sit between the wall and a home server without installing
UGREEN's own PowerRoam app (Google Play refuses it on Android 17 and Play
Protect blocks the sideloaded APK).

- Bluetooth LE only. The manifest asks for `BLUETOOTH_SCAN` (never for
  location) and `BLUETOOTH_CONNECT`. No internet, no account, no location.
- Plain Java, no dependencies, about 33 KB.
- Shows battery percent, input / output / AC watts, time to full and time
  remaining, fault codes.
- Sets the work mode (Standard / Power-Saving / Always-On), the AC frequency
  (50 / 60 Hz; it must match the wall supply or the station refuses mains with
  F45) and switches the
  AC, DC and USB outputs.

## Screen and help

Since 2.0 the screen is a dashboard drawn with plain views (`Ui.java`,
`GaugeView.java`): battery ring, power figures, output tiles, segmented
controls and setting rows. The "?" button opens `Help.java`: getting started,
everyday use, backup-power setup, troubleshooting, and what each reading and
control means.

## Models

Written for and tested on a GS1200 (PowerRoam 1200). The vendor app drives the
GS600 and GS2200 with the same Bluetooth protocol and tells the three apart by
characters 2-3 of the serial (06, 12, 22); this app does the same for the
title, the firmware module list and the GS2200's extra ports (USB-C 3 and 4,
RV socket) and expansion batteries. Neither of the other two has been tried
on real hardware.

## Protocol

Read from the JavaScript bundle inside PowerRoam 1.1.13; see `Protocol.java`.
GATT service `ABF0`, write to `ABF1`, notifications on `ABF2`. Frames are
`5A A5 | addr(2) | cmd | len(2 LE) | payload | Modbus CRC16 (low byte first)`.
The station pushes its state once notifications are enabled.

Also covered since 1.2: per-port watts, flashlight, standby, battery
preservation, quiet mode, U-Turbo, DC charge current, low-battery alert,
shut-off timer, screen brightness and timeout, key beep, warning sounds, child
lock, self-check, firmware versions, expansion-battery charge.

Left out on purpose: firmware update over Bluetooth, Wi-Fi provisioning and
cloud control, account features.

Tested on a real GS1200: reading everything above; writing work mode, AC
on/off, frequency, screen brightness, key beep, timer set and clear. Not yet
exercised on the device: standby, flashlight, child lock, battery
preservation, quiet mode, U-Turbo, warning sounds, DC charge current,
low-battery alert, screen timeout, self-check.

## Build and install

```
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

Signed with the machine's debug key (`~/.android/debug.keystore`); an update
signed with another key will not install over it.
