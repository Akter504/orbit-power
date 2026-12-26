# orbit-power

[Русский](README.md) · **English** · [Releases and APKs](https://github.com/Akter504/orbit-power/releases)

**Orbit 0.1.2** shows the charge level, input and output power, port activity and cell voltages of a UGREEN PB610 over Bluetooth Low Energy on Android 8+. The interface is in Russian. Choose **Посмотреть демо** to try it without a power bank.

> **Orbit works locally.** The APK has no `INTERNET` permission. There are no accounts, ads, analytics or cloud services. Charge and temperature readings describe the power bank. Orbit 0.1.2 does not monitor the phone battery.

Orbit is an independent project by [Akter504](https://github.com/Akter504). Only the PB610 is supported so far. [How AI contributed](AI_USAGE.en.md).

## Data and permissions

| Data | Retention on your phone |
| --- | --- |
| Model, Bluetooth address, last selection, device and port labels | App preferences until you forget that device. The auto-connect preference is separate. |
| Reception time, charge and input/output power | Local SQLite history, up to 1,440 samples per model profile and address. The oldest samples expire as new ones arrive. There is no calendar expiry. |
| Scan results, latest packet and connection log | In memory only. The log holds up to 30 events. These items are excluded from measurement history. |

Android 12+ requests Nearby devices access. Android 8–11 requires precise location permission for BLE discovery. Orbit does not request coordinates. During discovery it checks names of nearby and paired devices and lists matches for supported models.

The [manifest](app/src/main/AndroidManifest.xml) sets `allowBackup="false"`. Orbit adds no separate database encryption.

- **История → Очистить историю** clears measurements. New samples can appear while connected.
- **Устройства → Мои пауэрбанки → device → Забыть в Orbit** also removes the address and custom labels. Android pairing remains intact.
- **Копировать** and **Копировать HEX** copy data to the system clipboard on request. Start with the connection log when reporting problems. Hide addresses and personal labels in screenshots. Review raw data before sharing.

## Phone battery use

A manual high-intensity scan lasts up to 15 seconds. Orbit subscribes to notifications from one power bank without periodic polling. Frequent telemetry updates are grouped into roughly one overview refresh per second. During a session the app records at most one sample every five seconds.

When the window becomes invisible, `onStop()` stops scanning, cancels pending retries and closes the BLE connection. Queued database work may finish later. There is no background service or wake lock. Auto-connect to the last saved device is enabled by default. Change it under **Устройства → Автоподключение**.

**Battery drain on a physical phone has not been measured.** Any future phone battery monitoring should require explicit opt-in, explain each reading upfront and operate locally while the window is visible, without background polling or default storage.

## Getting started

1. Install a signed APK and enable Bluetooth. Disconnect the power bank in nRF Connect and close other apps using it.
2. Open the Bluetooth page on the PB610 and press its side button twice. When the icon flashes, tap **Найти устройство** and grant the requested permissions. Older Android devices may also require location services to be on.
3. Choose your PB610. Paired devices may appear even when offline. For a manual connection, open **Устройства → Подключить по адресу** and enter its current Bluetooth address.
4. **Подключён** means the notification subscription succeeded. Wait for measurements. If necessary, connect a phone to the power bank to trigger a change. Under **Диагностика связи**, compare the notification and decoded packet counts.

The demo replays a synthetic 50% idle sample with three free ports. It needs no Bluetooth permission and saves no history.

## Changes in 0.1.2

This build uses Android version code 5 so it can update earlier test builds even if their display version was higher.

Device lists, history and diagnostics show only the last four hexadecimal digits of the Bluetooth address. The full address remains local for connections and history. Manual entry is masked. Open **Показать HEX** to inspect a packet. Orbit flags clipboard copies as sensitive. Review custom labels and HEX data before sharing screenshots. The privacy changes were tested in simulation.

Orbit labels port 2 as the built-in cable. Tap a port outside demo mode to rename it or restore its default label. Labels are local to each device.

The battery section computes the absolute cell voltage difference in millivolts and the cell voltage sum in volts from one packet. The sum is distinct from a measured pack voltage. Neither calculation determines cell health.

## Connection errors

For error 19, the peripheral ended the session without a detailed reason. Orbit retries once without an explicit MTU request and briefly delays service discovery. If this fails, open **Журнал связи → Копировать**. The log includes timings, Android status codes, pairing state and notification counts. It omits addresses and packet contents and resets on the next connection attempt. Smaller MTUs may result in incomplete packets.

## Interpreting readings

Orbit subscribes to FFE1 on service FFE0 by writing the standard CCCD notification descriptor. It sends no device-specific commands to query settings, change wallpapers or update firmware.

- Firmware may send partial updates or stay silent. A dash means no reading was received. Each timestamp reflects that field's last update during the session.
- At 9 V and 2.5 A the port delivers roughly 22.5 W. Power reaching the phone battery may differ. Orbit does not identify negotiated USB PD/PPS profiles or control charging speed.
- History records incoming charge or power updates and carries forward other known values from the same session. Gaps are possible.
- Orbit does not authenticate hardware or assess battery safety.

## Build and test

Use Linux with JDK 17 or 21, zip, Android SDK Platform 35 and Build Tools 35.0.1. Set `ANDROID_HOME` and run from the project root.

```sh
sh tests/run.sh
bash build.sh
```

The standalone builder produces `out/Orbit.apk` and uses a local test key at `out/orbit-local.p12`. For your own releases set `ORBIT_KEYSTORE` and `ORBIT_KEYPASS` before building. Keep the key private. Updates need the same signing key. Uninstalling an earlier build to change signatures deletes local data.

The optional Android Studio setup uses Gradle 8.9 and Android Gradle Plugin 8.7.3 without a wrapper. With Gradle installed, use `gradle :app:assembleDebug` or `gradle :app:testDebugUnitTest`. This Gradle build path has not been verified independently. JUnit and Robolectric are test-only dependencies.

## Adding models and verifying changes

- Under `app/src/main/java/io/orbit/power/protocol`, implement a separate Profile and Decoder, register them in Profiles and add model-specific test captures. Use a stable ID and precise name matching. Ambiguous names do not select a model.
- BleClient manages one GATT session. Matching UUIDs alone do not prove compatibility. Multiple channels or authentication would require transport changes.
- MainActivity merges partial updates. History separates devices in SQLite. Art and Ui draw the interface locally.
- The Java suite runs 639 checks including split packets, consecutive frames, invalid lengths, CRC errors and three synthetic PB610 frames covering idle, output and charging. Eight Robolectric tests simulate BLE and storage on Android 15. Version 0.1.1 ran on an Android phone with a PB610. The new 0.1.2 features were checked in simulation.

## Contributors

- [Akter504](https://github.com/Akter504) — creator, developer and maintainer. Plans features, tests hardware and manages releases.
- **OpenAI Codex (ChatGPT)** — AI assistant for prototyping, BLE protocol analysis, tests, code review and documentation. See [AI usage](AI_USAGE.en.md).
