# ChargeFlow

A minimal Android root utility for controlling a kernel charging-suspend flag and monitoring battery telemetry. Includes a synchronized Android Quick Settings Tile.

## Features

- Root action through the device's installed `su` manager (Magisk, KernelSU, APatch or SuperSU-compatible).
- Bypass/charging-suspend control using the device node:
  `/sys/class/power_supply/battery/input_suspend`
- Reads the same kernel node from both the app and Quick Settings Tile, so the tile reflects the live kernel value rather than a stale UI preference.
- Battery status, `current_now`, `voltage_now`, capacity, temperature and health where the kernel exposes them.
- Lightweight native Android UI; no analytics, network permission or third-party runtime dependency.
- GitHub Actions builds a debug APK and publishes it as an artifact.

## Important kernel note

ChargeFlow writes only `0` or `1` to the explicit `battery/input_suspend` node. The meaning and power-routing behavior of this vendor kernel flag are kernel-specific. A value of `1` confirms that the flag is enabled; it does **not**, by itself, prove that the hardware is routing adapter power directly to the system rail. Verify behavior on the target device and monitor temperature/current. Do not use this app with an unverified node or a kernel that assigns different semantics to the flag.

The app intentionally does not search for or write to arbitrary sysfs nodes. If the exact node is absent or unreadable, the control is reported as unavailable.

## Requirements

- Android 8.0 (API 26) or later.
- Root manager that provides the `su -c` interface.
- Kernel exposing `/sys/class/power_supply/battery/input_suspend`.
- JDK 17 and Gradle 8.9 to build locally.

## Build

```bash
gradle --no-daemon assembleDebug
```

APK output:

```
app/build/outputs/apk/debug/app-debug.apk
```

A push to GitHub or a manual Actions run also builds the APK. Download it from the workflow run's **Artifacts** section.

## Quick Settings Tile

1. Install and open ChargeFlow.
2. Grant root when enabling/disabling the control for the first time.
3. Open Android Quick Settings and tap the edit/pencil button.
4. Find **ChargeFlow** and drag it into the active tiles.
5. The tile reads the same sysfs value as the app whenever Quick Settings is opened.

## Telemetry units

Linux power-supply sysfs commonly reports `current_now` in microamps (µA), `voltage_now` in microvolts (µV), and temperature in tenths of a degree Celsius. ChargeFlow displays current as mA and voltage as mV while retaining the kernel's raw current sign. Vendor drivers can differ; treat these as kernel telemetry, not a calibrated USB power meter.

## Safety behavior

- Only the exact allow-listed node above is written.
- The requested value is read back after each write.
- No command runs at boot and no persistent background service is installed.
- Unavailable or mismatched read-back values are shown as errors rather than reported as success.
- Root is requested only when the user explicitly operates the switch or tile.

## License

MIT. See [LICENSE](LICENSE).
