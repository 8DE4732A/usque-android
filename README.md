# Usque Android

An Android VPN client for Cloudflare WARP's MASQUE protocol, powered by [usque](https://github.com/Diniboy1123/usque) and the [Android-compatible Go fork](https://github.com/8DE4732A/usque).

Supports personal WARP accounts and Cloudflare Zero Trust enrollment, with direct IP forwarding, a SOCKS5 compatibility path, and optional two-hop proxy routing.

## Download

Get the latest signed Android APK from [GitHub Releases](https://github.com/8DE4732A/usque-android/releases). Android 7.0 (API 24) or newer is required. Official releases use a consistent signing certificate, so supported upgrades can be installed over previous official releases without deleting account settings.

Development/debug APKs use a different signing certificate and are not in-place upgrades for official builds.

## Features

- System-wide VPN through Android `VpnService`, with IPv4 and IPv6 routing.
- **Direct TUN enabled by default** for single-hop WARP: forwards IP packets directly over MASQUE with no local SOCKS5 or duplicate user-space network stack.
- Optional single-hop SOCKS5 compatibility mode (local loopback listener, default `127.0.0.1:1080`).
- Optional two-hop routing through an upstream SOCKS5 server reachable over WARP.
- HTTP/3 (QUIC) and HTTP/2 (TCP) transports; configurable endpoint, SNI, DNS servers, and MTU.
- Automatic reconnects on network changes, bounded retry backoff, explicit connection states, and session cleanup.
- Public IP and region lookup with multiple HTTPS providers, route-aware caching, and manual refresh.
- Session telemetry: traffic totals, handshake time, reconnect count, and SOCKS UDP flow/queue metrics.
- Personal WARP registration and Zero Trust team enrollment.

## Connection modes

| Mode | How to select | Data path |
| --- | --- | --- |
| Direct TUN (default) | Leave upstream SOCKS5 empty and Direct TUN enabled | Android TUN → MASQUE → Internet |
| Single-hop SOCKS5 | Leave upstream SOCKS5 empty and turn off Direct TUN | Android TUN → tun2socks → local SOCKS5 → WARP netstack → MASQUE → Internet |
| Two-hop SOCKS5 | Enter an upstream SOCKS5 host and port | Android TUN → tun2socks → local SOCKS5 → WARP/MASQUE → upstream SOCKS5 → Internet |

The Direct TUN switch is disabled while an upstream SOCKS5 address is configured. Changes apply on reconnect. Direct TUN does not expose a local SOCKS5 listener. The SOCKS5 listener is restricted to loopback in VPN mode.

Single-hop SOCKS5 supports TCP and UDP forwarding. Two-hop SOCKS5 supports TCP and DNS-over-TCP; general two-hop UDP forwarding is not currently supported. Direct TUN passes IP packets to the WARP tunnel, subject to upstream service and network capabilities. Performance and supported traffic can vary by network, transport, and device.

## Experimental rule routing

The separate `feature/fake-ip-rule-routing` development branch adds optional
rule-based routing. It is **disabled by default**; ordinary Direct TUN and
SOCKS paths are unchanged. GeoSite / GeoIP .dat downloads and imports are available in the experimental Settings. See [the experimental rule routing guide](docs/RULE_ROUTING.md).

## Getting started

1. Install the signed APK and open Usque.
2. Register a personal WARP account or complete Zero Trust enrollment.
3. Leave the default settings unchanged for direct single-hop WARP, or choose a SOCKS mode in Settings.
4. Tap **Connect** and grant Android VPN permission.
5. Check the connection status and public IP on the home screen. Disconnect and reconnect after changing tunnel settings.

## Building from source

### Prerequisites

- Android SDK platform 36, build tools 36.0.0, and Android NDK 27.2.12479018
- JDK 17 and Go (use the version specified by `third_party/usque/go.mod`; currently 1.27.5)
- Git and `gomobile`

```bash
git clone --recurse-submodules https://github.com/8DE4732A/usque-android.git
cd usque-android

cd third_party/usque
MOBILE_VERSION="$(go list -m -f '{{.Version}}' golang.org/x/mobile)"
go install "golang.org/x/mobile/cmd/gomobile@$MOBILE_VERSION"
go install "golang.org/x/mobile/cmd/gobind@$MOBILE_VERSION"
cd ../..
gomobile init

export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.2.12479018"
bash scripts/build-aar.sh
./gradlew testDebugUnitTest assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The AAR contains the Go core for Android through gomobile. 

### Publishing a signed release

GitHub Actions automatically builds and publishes version tags on the main branch, for example:

```bash
git tag v0.1.0-beta.9
git push origin v0.1.0-beta.9
```

Choose a new, increasing version when releasing; never reuse an existing tag. The workflow validates the version, package ID, supported ABIs, signing certificate against the previous official APK, and upgrade version code. It publishes the APK and SHA-256 checksums.

Configure the following GitHub Actions repository secrets using an existing release keystore:

| Secret | Description |
| --- | --- |
| `KEYSTORE_BASE64` | Base64-encoded release keystore |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Signing key alias |
| `KEY_PASSWORD` | Signing key password |

Keep the signing key and its passwords private and stable across releases.

## Project structure

```text
usque-android/
├── app/                          Android app (Kotlin / Jetpack Compose)
│   └── src/main/java/.../
│       ├── data/                 Encrypted configuration and IP lookup
│       ├── nativebridge/         Go / JNI bridge
│       ├── net/                  Underlying network monitoring
│       ├── service/              VPN lifecycle and mode selection
│       └── ui/                   Screens and ViewModels
├── third_party/usque/            Go core submodule
│   └── mobile/                   gomobile bindings and TUN/SOCKS forwarding
└── scripts/build-aar.sh          Native library build
```

See [the VPN pipeline notes](docs/VPN_PIPELINE_EXPERIMENT.md) for implementation and acceptance testing details.

## Disclaimer

This is an independent project intended for educational and research purposes. It is not an official Cloudflare application. Use it in accordance with applicable laws and Cloudflare's terms of service.
