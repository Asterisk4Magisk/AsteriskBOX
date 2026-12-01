English | [简体中文](README_zh_CN.md)

# AsteriskBOX

Android sing-box GUI client.

## Telegram Channel

[Asterisk4Magisk](https://t.me/Asterisk4Magisk)

## Run Modes

### VPN Service

- Works without root permission.
- Uses Android `VpnService`.

### TPROXY(ROOT)

- Runs the local sing-box executable directly with libsu.
- Uses iptables and policy routing for transparent proxy traffic.

### TUN(ROOT)

- Runs the local sing-box executable directly with libsu.
- Uses `auto_route` and `auto_redirect` in the sing-box TUN inbound to manage routing.

### eBPF(ROOT)

- Runs the local sing-box executable directly with libsu.
- Uses the sing-box eBPF inbound to capture traffic.
- Availability depends on eBPF support in the device kernel.

### TUN2SOCKS(ROOT)

- Runs the local sing-box executable directly with libsu.
- Uses `hev-socks5-tunnel` to create a TUN device and send traffic to the sing-box SOCKS5 inbound.

### BPF2SOCKS(ROOT)

- Runs the local sing-box executable directly with libsu.
- Uses `bpf2socks` to capture traffic and send it to the sing-box SOCKS5 inbound.
- Availability depends on eBPF support in the device kernel.

### asteriskd

- Watches local IPv4/IPv6 addresses and tethering interfaces, then refreshes the relevant iptables rules or BPF maps.
- Cleans up networking rules owned by the active ROOT mode when the service stops.

## Enhancement Module

[AsteriskEnhance](https://github.com/Asterisk4Magisk/AsteriskEnhance) is an optional module that routes system DNS according to the application list and isolates resolver caches. It requires ROOT and Zygisk Next and supports TPROXY, TUN2SOCKS, and BPF2SOCKS. Enable **Application list enhancement** in settings and follow the installation prompts; reboot after installation or updates.

## Resource Files

- Resource files are stored in the app-private `files/sing-box` directory.
- Custom resources can be added or replaced locally and updated from configured URLs.

## Broadcast Control

Enable **Broadcast Control** in settings, then send an explicit broadcast to the receiver below. Actions use the `org.asterisk.zcc.abox.action.` prefix.

| Operation | Action suffix |
| --- | --- |
| Start proxy | `PROXY_START` |
| Stop proxy | `PROXY_STOP` |
| Toggle proxy | `PROXY_TOGGLE` |
| Update all URL subscriptions | `SUBSCRIPTION_UPDATE` |
| Cancel broadcast subscription update | `SUBSCRIPTION_UPDATE_CANCEL` |
| Update all resources | `RESOURCE_UPDATE` |
| Cancel resource updates | `RESOURCE_UPDATE_CANCEL` |

```sh
adb shell am broadcast -n org.asterisk.zcc.abox/features.automation.BroadcastControlReceiver -a org.asterisk.zcc.abox.action.SUBSCRIPTION_UPDATE
```

Subscription updates skip local entries; cancellation preserves completed results and scheduled update settings. Resources use the current Resource Management configuration; resource cancellation also clears its shared queue. Repeated update commands of the same kind are merged while running.

Updates run in the background without starting the proxy. Broadcast delivery does not mean the update has finished; check the `BroadcastControl` app logs for results.

## Development

Initialize submodules before building:

```bash
git submodule update --init --recursive
```

Build with Android Studio or the Gradle wrapper:

```powershell
.\gradlew.bat assembleDebug
```

On macOS or Linux:

```bash
./gradlew assembleDebug
```

The build downloads the pinned AndroidLibBoxLite AAR, builds the native submodules, and produces ABI split APKs plus a universal APK.

Debug builds carry the application id `org.asterisk.zcc.abox.debug` and a DEV-badged launcher icon (`app/src/debug/res`), so a debug build installs alongside a release build.

The Android NDK version is pinned by `ProjectConfig.NDK_VERSION` in [`buildSrc/src/main/kotlin/BuildConfig.kt`](buildSrc/src/main/kotlin/BuildConfig.kt). Install that version through SDK Manager.

## License

[GPL-3.0](LICENSE)

## Credits

- [@SagerNet/sing-box](https://github.com/SagerNet/sing-box)
- [@reF1nd/sing-box-releases](https://github.com/reF1nd/sing-box-releases)
- [@Asterisk4Magisk/AndroidLibBoxLite](https://github.com/Asterisk4Magisk/AndroidLibBoxLite)
- [@heiher/hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel)
- [@topjohnwu/libsu](https://github.com/topjohnwu/libsu)
- [@android/material3](https://developer.android.com/develop/ui/compose/designsystems/material3)
- [@mayaxcn/china-ip-list](https://github.com/mayaxcn/china-ip-list)
- [@xchacha20-poly1305/husi](https://github.com/xchacha20-poly1305/husi)

## Full sing-box routing profiles

Enable **sing-box full routing configuration** in the outbound group editor, then update a subscription or import a local JSON file. The first enabled group with a stored profile supplies routing; disable it to return to managed routing. Native routing, DNS, rule sets and policy groups retain their tags. VPN/ROOT inbounds, services and experimental APIs remain app-owned. Invalid updates retain the previous profile. Use current-core syntax and remote or inline rule sets. External file references are not supported. Each profile is limited to 1 MiB. Alias filtering is not applied to full profiles.
