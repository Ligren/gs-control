# GS Control

An unofficial, Bluetooth-only Android app for UGREEN PowerRoam portable power
stations.

| | |
|---|---|
| Manufacturer | UGREEN |
| Models | PowerRoam GS1200 (tested), GS600 and GS2200 (untested) |
| Android | 13 or newer |
| Connection | Bluetooth LE, within a few metres |
| Permissions | Nearby devices (Bluetooth). No internet, no location, no account |
| Size | about 70 KB |
| License | MIT |

**Download:** [latest release](https://github.com/Ligren/gs-control/releases/latest)
· **Write-up:** [vlad-kost.com/blog/ugreen-powerroam-gs1200-android-app](https://vlad-kost.com/blog/ugreen-powerroam-gs1200-android-app)

<p>
  <img src="docs/screenshots/dashboard.png" width="260" alt="Dashboard: battery ring, power figures, output tiles">
  <img src="docs/screenshots/settings.png" width="260" alt="Work mode, AC frequency, battery settings">
  <img src="docs/screenshots/help.png" width="260" alt="Built-in guide">
</p>

Not affiliated with or endorsed by UGREEN. "UGREEN" and "PowerRoam" are
trademarks of their owner and are used here only to say which hardware the
app talks to.

## Why

On a Pixel running Android 17, Google Play refuses UGREEN's own PowerRoam app
("made for an older version of Android"), and the APK from UGREEN's download
page was blocked by Play Protect when sideloaded. That app also wants an
account, location, camera and phone-state access for what is, at the
Bluetooth level, a small local protocol. This app speaks that protocol
directly and nothing else.

## What it does

- Battery percent, input / output / AC watts, watts per port, time to full,
  time remaining, faults by name.
- AC, DC and USB outputs on and off; flashlight; standby.
- Work mode: Standard, Power-Saving, Always-On.
- AC frequency: 50 or 60 Hz (only while AC is off, as the station requires).
- Battery preservation, quiet mode, U-Turbo, DC charge current, low-battery
  alert, shut-off timer.
- Screen brightness and timeout, key beep, child lock.
- Self-check, firmware versions, serial, a raw byte log.
- A built-in guide ("?") covering setup, everyday use, backup-power setup and
  troubleshooting.

Left out on purpose: firmware update over Bluetooth (a failed flash can brick
the station), Wi-Fi provisioning and cloud control, anything needing an
account.

## Install

1. Download `gs-control-<version>.apk` from the
   [latest release](https://github.com/Ligren/gs-control/releases/latest) on
   the phone.
2. Open it. Android asks to allow installs from the browser or file manager
   you used; allow it, then tap Install. Play Protect may offer to scan an app
   it has not seen before.
3. Open GS Control, allow "Nearby devices", switch the station on and tap
   **Find station**. It appears as "ugreen gs...".

Or with a computer: `adb install gs-control-<version>.apk`.

Only one Bluetooth connection to the station is expected to work at a time,
so close UGREEN's app first if it is connected.

## Using it as a UPS

1. With AC off, set the frequency to match the wall supply (60 Hz in the US,
   50 Hz in Europe). If it does not match, the station charges normally but
   raises fault **F45 "AC Input Overfrequency"** as soon as AC is on while
   plugged in.
2. Set the work mode to **Always-On** so the sockets do not switch off under a
   small idle load.
3. Turn AC on, plug the station into the wall and the device into the
   station.
4. Optionally turn on battery preservation (stops charging at 90 %).

## Status

Tested on one GS1200: every reading, and writing work mode, AC on/off, AC
frequency, battery preservation, screen brightness, key beep, and setting and
clearing the timer. The remaining controls use the same two command shapes
but have not each been pressed on real hardware. GS600 and GS2200 support
follows the vendor app's code and has not been tried on those models.

Use it at your own risk; see the license.

## Protocol

See [docs/PROTOCOL.md](docs/PROTOCOL.md). In short: GATT service `ABF0`, write
to `ABF1`, notifications on `ABF2`, frames of
`5A A5 | addr(2) | cmd | len(2 LE) | payload | Modbus CRC16`. No pairing.
Worked out from the JavaScript bundle inside the vendor's app (1.1.13), for
interoperability with hardware I own.

## Build

Needs JDK 17 and the Android SDK (platform 36). Plain Java, no dependencies.

```
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

The release build is signed with the building machine's debug key
(`~/.android/debug.keystore`), so a build from another machine will not
install over a downloaded one without uninstalling first.
