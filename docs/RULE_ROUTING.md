# Experimental Fake-IP rule routing

This feature is optional and disabled by default. The normal single-hop Direct
TUN fast path, single-hop SOCKS and two-hop SOCKS modes remain unchanged.

## Enable and configure

Settings → Rule routing → Enable Fake-IP rules. Direct TUN is disabled while
rule routing is enabled. Edit the rules, tap **Validate & save rules**, then
disconnect/reconnect. Leave the upstream SOCKS5 setting empty for WARP only;
if an upstream is set, WARP-selected TCP traffic and WARP DNS queries use the
existing two-hop chain. DIRECT traffic deliberately bypasses both proxies.

Rules are evaluated from top to bottom. The initial rule list is intentionally
all-WARP; the example rules are commented out so enabling the experiment does
not silently bypass WARP. For example:

```
DOMAIN,api.example.com,WARP
DOMAIN-SUFFIX,example.com,DIRECT
IP-CIDR,192.168.0.0/16,DIRECT,no-resolve
IP-CIDR6,fd00::/8,DIRECT,no-resolve
MATCH,WARP
```

Use actual domains and networks you intend to bypass. Targets are DIRECT and
WARP (PROXY is an alias for WARP). MATCH, if present, must be the final rule.
Unmatched traffic uses WARP. DNS names are ASCII/punycode, case insensitive;
DOMAIN-SUFFIX matches the domain itself or descendants at label boundaries.
IP rules evaluate literal IP addresses. For a known DNS name, CIDR and GEOIP rules with
`no-resolve` skip it. Other IP rules resolve the name using WARP first; if this required lookup fails, the flow fails closed instead of falling through to another rule.
Once an IP rule requires a real address, that exact address is retained for dialing even if a later rule selects the outbound. An early matching domain rule still resolves using the selected outbound.
This first version evaluates one preferred-family candidate rather than a
complete multi-address GeoIP policy.

## GeoSite and GeoIP databases

Under Settings → Rule routing → Geo databases, download/update `geosite.dat`
from [V2Fly domain-list-community](https://github.com/v2fly/domain-list-community)
and `geoip.dat` from [V2Fly GeoIP](https://github.com/v2fly/geoip).
They are downloaded on demand through normal Android networking over HTTPS,
checked against the publisher's SHA-256 checksum, validated, and stored in
app-private storage. No database is redistributed in the APK. If GitHub is
unreachable, download compatible V2Ray protobuf .dat files independently and
use **Import**. **Groups** lists the actual available category names.
Updates do not replace the active VPN rule set until reconnect.

Example (China/LAN direct, other traffic WARP; **CN preset** fills the editor without saving):

```
GEOIP,private,DIRECT,no-resolve
GEOSITE,google,WARP
GEOSITE,cn,DIRECT
GEOIP,CN,DIRECT
MATCH,WARP
```

Use `GEOSITE,geolocation-!cn,WARP` for non-China domain groups, or
`GEOIP,US,WARP` for US address ranges. The upstream domain database does
**not** contain a `us` group at the time of this test; an imported database
can supply it. The shorthand `geosite:cn,DIRECT` or `geoip:us,WARP` is also
accepted. GeoSite supports exact, root/suffix, substring and RE2 regex records,
and optional positive attributes, e.g. `GEOSITE,google@cn,DIRECT` when present.
Unknown groups, missing data, invalid entries and unsupported regexes fail
validation; there is no silent fallback to a different group. Only referenced
groups are compiled into immutable lookup indexes, with bounded file and index
sizes. GEOIP supports IPv4 and IPv6 prefixes, and `no-resolve`.

## Data path

```
Android TUN → tun2socks → local SOCKS5 → ordered rule engine
                         DNS ↗             ├─ protected DIRECT socket
                        Fake-IP table      └─ WARP netstack / MASQUE
```

Plain UDP and TCP port 53 are intercepted by the TUN bridge. A/AAAA responses
allocate stable per-process addresses from 198.18.0.0/15 and
fd66:7573:7175:6500::/96, TTL 30 seconds, up to 65,536 names. The SOCKS server
recovers the domain from the virtual address before evaluating the rules.
HTTPS/SVCB and ANY queries return no address hints to encourage standard A/AAAA lookup.
Other DNS queries follow domain rules, conservatively using WARP if an earlier resolving WARP IP rule could apply. Real A/AAAA and SVCB/HTTPS address hints in forwarded replies are stripped. Real address candidates must be the requested type and belong to the queried name or its CNAME chain.
Fake addresses are never sent out as real destination addresses; unknown
virtual addresses fail closed. The pool is not reused while the process lives. If it is exhausted, new names return SERVFAIL and the home screen reports pool exhaustion; restart the app to clear it.
After a process restart an app's old cached synthetic addresses may fail until
it resolves again.

DIRECT TCP/UDP and DIRECT DNS sockets are explicitly protected before connect;
if protection fails, the flow fails rather than retrying outside the chosen
policy. Direct DNS is configurable separately and otherwise inherits the
numeric DNS settings. DIRECT uses protected UDP DNS with TCP fallback; WARP
uses TCP DNS through its existing netstack (and upstream SOCKS if configured).
Real DNS addresses are cached briefly and separately per route. Local SOCKS
clients that submit a hostname also use the rule engine.

General WARP UDP works in single-hop mode. General WARP UDP is intentionally
unsupported in two-hop mode; DNS uses TCP. DIRECT UDP is available in either
rule configuration. Connection counts on the home screen are per successful selected egress.
Failed flows count unsuccessful setup attempts, not dropped packets or
unique websites. The three disjoint categories are unsupported general
two-hop WARP UDP, DNS resolution/fake-address lookup failure, and
connection/target failure (including upstream SOCKS rejection, timeout
or socket protection failure). App retries can generate multiple failed flows.
DNS-query pool exhaustion is reported separately. Successful UDP association
creation does not guarantee that every subsequent packet is delivered.
Traffic totals measure WARP transport bytes, and IP probes follow rules.

## Limitations and acceptance

Android Private DNS (DoT), browser Secure DNS (DoH), and hardcoded IPs can bypass
plain DNS interception. For initial domain-rule testing, turn off strict Private
DNS and browser Secure DNS where appropriate. Unknown domains/IPs follow the
configured IP rules or MATCH; by default they go WARP. TLS/QUIC sniffing and rule-provider subscriptions are intentionally out of scope.
This is not a complete Clash configuration parser.

Test the default non-rule path first. In rule mode, use one domain set to
DIRECT and another left WARP, compare their observed egress, and check the
homepage flow counters. Exercise A and AAAA, numeric CIDR matches, repeated
DNS responses, network switching, screen-off and double-hop behavior. Do not
assume a public IP probe necessarily follows the WARP route.

The Go tests exercise real gVisor TUN packet injection, Fake-IP DNS recovery,
SOCKS5 UDP relay and both direct and simulated-WARP egress for IPv4/IPv6;
physical Android acceptance and throughput/energy measurements remain needed.
