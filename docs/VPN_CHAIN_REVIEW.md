# VPN 链路审查与优化路线

审查基线：Android `484e3e5`（feature/ip-lookup-cache，IP 优化已通过真机验收）；Go 子模块 `e7f72b986d688e5d2b4279857eaf6436afd0599c`。本文只记录静态审查结论和实施顺序，不修改运行逻辑，也不代表已经测得性能收益。

## 当前数据路径

- 单跳：Android VpnService TUN → mobile/tun2socks（gVisor）→ 本地 SOCKS5（127.0.0.1:1080）→ usque 虚拟 netstack → WARP MASQUE CONNECT-IP → 互联网。
- 双跳：上述路径经 WARP 连接远端 SOCKS5，再访问目标。双跳的 TCP 通过嵌套 CONNECT 实现，UDP 并非完整双跳 UDP。
- 首页实际启动的是 Tun2SocksVpnService。UsqueVpnService / StartVpn 的原生 TUN 路径存在，但没有被首页使用。

## 优先级及证据

| 优先级 | 问题 | 优化 |
| --- | --- | --- |
| P0 | [Android VPN service](../app/src/main/java/win/liuping/usque_android/service/Tun2SocksVpnService.kt#L33-L171)：重复 start 没有互斥；stop 提前发布 idle；启动/停止/系统 revoke 并发，controller 可能晚于 stop 创建；fd 在 establish 后 detach，SOCKS 启动失败或 StartFull 验证失败时没有可靠回收；finally 无条件覆盖 error。 | 建立单一 session 生命周期（STARTING/CONNECTED/RECONNECTING/STOPPING/ERROR/IDLE），资源归属及关闭幂等；native 启动可取消且与关闭同步；所有退出路径统一清理，保留错误。 |
| P0 | [Go controller](https://github.com/8DE4732A/usque/blob/e7f72b986d688e5d2b4279857eaf6436afd0599c/mobile/tunnel_controller.go#L74-L240)：StartSocks 在校验之后 resetCtx，早到的 Stop 可能取消旧 context；SOCKS 监听就绪只表示本地端口存在；statusConnected 在 MaintainTunnel 之前设置。[SOCKS server](https://github.com/8DE4732A/usque/blob/e7f72b986d688e5d2b4279857eaf6436afd0599c/internal/socks5.go#L84-L160) 的 Close 与监听创建也存在时序窗口。 | native controller 使用同一 session owner，显式 readiness 与错误事件；Stop 等待 SOCKS listener、TUN pump、活跃连接全部结束；真实 MASQUE HTTP 200 后再标记 connected，重连期间保留 TUN 并明确状态。 |
| P0 | [MASQUE supervisor](https://github.com/8DE4732A/usque/blob/e7f72b986d688e5d2b4279857eaf6436afd0599c/api/tunnel.go#L303-L405)：readMu 定义于每次重连内部，不能保护下一轮；shutdown grace 后可能遗留阻塞 TUN reader；errChan 等待不直接 select ctx.Done。 | 每个 TUN 生命周期仅有一个 reader，由可取消会话接收数据；断线时关闭旧 transport、取消并回收 pumps；覆盖无流量断线和快速停止。 |
| P1 | [TUN pump](https://github.com/8DE4732A/usque/blob/e7f72b986d688e5d2b4279857eaf6436afd0599c/mobile/tun2socks.go#L156-L209) 空闲出队轮询 time.Sleep(100µs)，理论每秒可有约 10,000 次检查（实际取决于调度）；每包采样日志及每 flow 日志增加开销。[channel endpoint](https://github.com/8DE4732A/usque/blob/e7f72b986d688e5d2b4279857eaf6436afd0599c/mobile/tun2socks.go#L552-L647) 有界队列满直接丢弃，并在 reader 可能尚未退出时 close inbound。 | 用 select/outbox 阻塞等待或 gVisor 原生 channel endpoint；取消时先关闭 fd/停止生产者再回收 endpoint；读写错误主动终止 session；降低正常转发日志，统计丢包和队列满次数。 |
| P1 | [UDP forwarding](https://github.com/8DE4732A/usque/blob/e7f72b986d688e5d2b4279857eaf6436afd0599c/mobile/tun2socks.go#L243-L437)：handleUDPRequest 只读一次、回一次；单跳每次建立 UDP ASSOCIATE；双跳 DNS 转 TCP，其他 UDP 原样塞进 TCP 连接，不能实现 UDP 语义。 | 单跳按 flow 保持 UDP association、支持双向多报文、空闲清理； DNS-over-TCP 可用于 DNS；双跳其他 UDP 在实现真实可达 relay/协议之前明确不支持，不能当 TCP 发给目标。避免虚假的 QUIC/游戏 UDP 支持。 |
| P1 | [NetworkMonitor](../app/src/main/java/win/liuping/usque_android/net/NetworkMonitor.kt) 没有接入当前 VPN service，且 NotifyNetworkChanged 实际取消 controller 外层 context；MASQUE 失败按固定 1 秒间隔重试。 | 监听底层 Wi-Fi/蜂窝网络变化（过滤自身 VPN 回调），可用网络变化时触发重新建 transport，而非停止整个 TUN；指数退避 + 抖动、网络断开时等待，成功后重置。HTTP/2 和 HTTP/3 仍保持现有用户明确配置。 |
| P2 | [VPN service DNS/MTU](../app/src/main/java/win/liuping/usque_android/service/Tun2SocksVpnService.kt#L59-L80)：Android DNS 硬编码，与 settings.dnsAddrs 可能不同；MTU/监听地址未预校验；SOCKS 未要求仅 loopback，配置为通配地址可能暴露无认证代理。 | 使用统一且校验过的 DNS IP、MTU、端口；VPN 内部代理默认/限制 loopback，若需要 LAN 独立 SOCKS 则显式设置及认证。递交配置前验证，避免在建立 TUN 后才失败。 |
| P2 | [Android native TUN path](../app/src/main/java/win/liuping/usque_android/service/UsqueVpnService.kt#L45-L93) 使用旧 route exclusion，且 StartVpn 没有 SocketProtector。 | 单跳可考虑 TUN 直接到 MASQUE，避免两套 netstack 与本地 SOCKS。必须先在 native StartVpn 增加 SocketProtector、完整 IPv4/IPv6 路由、正确 fd 生命周期及 DNS，禁止靠排除远端 IP 绕开保护。旧 splitRouteExcluding 对非零地址存在移位问题；不要直接启用旧实现。双跳保留 tun2socks。 |
| P2 | [Mobile DNS resolver](https://github.com/8DE4732A/usque/blob/e7f72b986d688e5d2b4279857eaf6436afd0599c/mobile/dns_init.go)：以 UDP socket 建立成功选 DNS 并不证明解析服务可用；并行竞速可能留下未消费连接，且硬编码 DNS 路径需要明确 VPN 内外。 | 根据真实 DNS 响应选服务器，取消/回收所有失败者；在 VPN 内确保不走不受控的直连 DNS。 |

## 推荐开发顺序

1. **稳定性与真实状态**：Android + Go 同时修生命周期、fd、listener、TUN reader、重连状态和失败信息。先不动传输协议或默认模式。
2. **功耗与 UDP 正确性**：去轮询、按 flow 复用 UDP association、限流/清理、减少日志；双跳仍明确能力边界。
3. **单跳性能快路径**：在上述修复后加入经过保护的 direct TUN 模式（初始可显式选择/测试），再根据单跳 A/B 结果决定默认策略。双跳保持现有链路，无需切换。
4. **可观测性**：显示建立连接耗时、实际 transport、重连次数/原因、收发字节、UDP associations、队列丢包；统计不记录目标地址或报文内容。

涉及 `third_party/usque` 的 Go 变更应在 8DE4732A/usque 的独立开发分支做测试，然后将 Android 当前开发分支的 submodule pin 指向对应提交。不改两个仓库的 main，不改签名，不提前发布。

## 验收矩阵

- 连续 connect/stop 50 次；启动时立刻 stop、系统 VPN revoke、快速连续按钮；端口占用、错误配置与 TLS/endpoint 故障。下一次连接不受旧会话影响，fd/goroutine 数不持续增长，状态不误报。
- Wi-Fi ↔ 蜂窝、飞行模式开关、断网恢复、屏幕关闭待机；检查重连延迟、耗电及流量是否误走非 VPN 网络；保留原有 IP 缓存真机行为。
- HTTP/2/3、IPv4/IPv6、单跳/双跳的 TCP 长连接；DNS UDP/TCP、多数据报 UDP、QUIC。双跳若不具备真实 UDP，明确提示能力限制。
- 对比 baseline 与候选版本：空闲 15 分钟 CPU/唤醒/电量、稳定连接与重连耗时，下载/上传吞吐、TCP 首包、DNS 延时、内存和 fd 数。相同手机、网络、endpoint 与协议，至少重复 3 次；没有实测之前不承诺收益数字。

现有 CI 验证 APK 与普通单元测试；核心已有 SOCKS5 UDP 服务测试，但 mobile/tun2socks 集成路径目前主要只有地址解析测试。需要新增 lifecycle、pump、reconnect、UDP flow 方面的 Go/JVM 测试及真机测试。
