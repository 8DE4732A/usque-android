# VPN pipeline experiment

The tested IP lookup changes were merged separately. This experimental Android
branch pins the Go core's separate feature/vpn-pipeline-optimization branch
([core PR](https://github.com/8DE4732A/usque/pull/2)). Single-hop SOCKS and Direct TUN were accepted on a physical device after fixing UDP source binding.

## Changes

- One lifecycle owner and fenced UI updates; native controllers cannot start
  after stop; Android retains the TUN descriptor until native ownership transfer.
  Listener readiness and actual MASQUE handshake are separate; stopping and
  reconnecting are explicit, failures are retained.
- Physical network updates exclude VPN itself; reconnect retains the Android
  TUN, cancels the old connection, and uses bounded retries with jitter.
- A lifetime device reader and gVisor's event-driven channel replace overlapping
  read pumps and 100µs output polling. Idle flows are joined on shutdown.
- Single-hop UDP uses persistent SOCKS5 associations with declared client ports
  and verified relay replies; double-hop supports TCP and DNS over TCP, not
  arbitrary UDP. The upstream SOCKS hostname is sent inside the SOCKS request.
- DNS settings are validated and shared between Android and the native core.
  Bootstrap DNS races real responses, not just sockets. Internal SOCKS listener
  accepts loopback only; MTU range 1280–1500; default 1280.
- Optional Direct TUN in Settings: single-hop, protected native sockets, full
  IPv4/IPv6 routes. The initial experiment defaulted to SOCKS; after device acceptance Direct TUN defaults to enabled for single-hop. direct is unavailable
  with upstream SOCKS configured. Reconnect to apply. Direct bypasses local
  SOCKS (local 1080 proxy is not available in this mode).
- Homepage telemetry identifies mode, transport, MASQUE handshake time,
  transmitted/received tunnel bytes, reconnects, active UDP flows and bridge
  queue drops (where applicable). No target addresses or payloads in telemetry.

## Acceptance

Test development/debug builds separately; they do not share the official release signing key. First test the default SOCKS
path with and without an upstream proxy. Check rapid start/stop, airplane mode,
Wi-Fi/cellular switching, screen-off, IPv4/IPv6, HTTP/2 and HTTP/3, DNS, ordinary
TCP browsing and QUIC. Then enable the experimental Direct TUN mode and compare
on the same endpoint. Verify IP display and VPN route are correct and no traffic
escapes during reconnect. Direct mode and real-world performance cannot be
certified until tested on physical Android hardware.

Go tests cover cancellation, single reader, retry wake/cap, UDP association
reuse with loopback echo, DNS response race, closed fd on early failure, and
idle shutdown using a nonblocking Unix packet fd. JVM tests cover settings and
session fencing plus previous IP lookup regression tests.
