# DroidMCP — On-Device Android MCP Server & Automation Agent

DroidMCP turns an Android device into a fast, secure, remotely reachable **Model Context Protocol (MCP)** server (`2025-03-26` Streamable HTTP + `2024-11-05` HTTP+SSE), backed by Accessibility Service perception/actions, a hardened zero-trust ACL/HITL engine, pluggable outbound tunnels, and a Tactile Minimal 120fps interface.

---

## Architecture Highlights

- **Tactile Minimal 120fps UI (Nothing OS Monochrome + Signal Red)**
  - Pure OLED black (`#000000`) / matte obsidian (`#111114`) Dark theme and warm hardware chalk (`#F3F3F0`) Light theme with 1dp hairline borders, `Space Grotesk` headings, `Doto` dot-matrix telemetry, and `JetBrains Mono` code/labels.
  - Zero-allocation `drawWithCache` micro dot-grid canvas, scoped per-route `StateFlow` collection, and isolated 1-second `UptimeMetricCell` leaf recomposition.
- **Fast Perception & Execution Pipeline**
  - Event-invalidated **250ms TTL raw accessibility tree cache** (`AccessibilityTreeCache`), invalidated immediately on `McpAccessibilityService` UI change events and on every mutating tool call (with optional `force_refresh: true`).
  - Region-cropped screenshots (`crop: {x, y, width, height}` and `max_dimension`) with automatic status-bar redaction offset adjustment and JPEG / WebP / lossless PNG encoding.
  - Composite **`batch_actions`** tool (1–10 ordered steps in a single HTTP round trip) with full ACL/Tier pre-validation, a single consolidated HITL prompt, and mid-batch Privacy Shield re-checks before every privacy-sensitive step.
- **Power-User Workflows**
  - **Quick Settings Tile (`DroidMcpTileService`)**: One-tap server start/stop from the Android shade with live status subtitle (`Live :8765`, `Tunnel Live`, `Standby`) and Android 13+ one-tap pinning from Survival.
  - **Multi-Client Presets & Quick-Connect QR**: Ready-to-copy configs for **OpenCode** (`opencode.json`), **Claude Desktop** (`claude_desktop_config.json`), and **Cursor** (`.cursor/mcp.json`), plus a crisp ZXing Canvas QR code that defaults safely to **URL-only** with an explicit opt-in Bearer token toggle.
  - **Live MCP Traffic Stream & Interactive Tool Playground**: Dual-mode Audit tab with real-time in-flight traffic streaming (`McpTrafficBus`) + persistent Room history (JSON & RFC-4180 CSV export), plus quick presets, live JSON validation, and inline screenshot previews in the Tools Playground.
- **Embedded Ktor CIO MCP Server** (`/mcp`, `/sse`, `/messages`, `/health`)
  - Constant-time Bearer token auth (Tink AES-256-GCM + Android Keystore), public-tunnel Bearer auth guardrails, failed-auth brute-force rate limiting (`429`), DNS-rebinding `Origin` validation (`*.pinggy.link`, `*.a.pinggy.io`, `*.trycloudflare.com`, `*.ts.net`, `*.ngrok*`, `*.lhr.life`, `*.serveo*`), and reverse-tunnel-aware loopback session-isolated sliding-window rate limiting (`60`, `120`, `300`, or `Unlimited` req/min).
- **Hardened Pluggable Outbound Tunnel Providers (`TunnelProvider`)**
  - **SSH — Pinggy (`a.pinggy.io:443`) / `serveo.net:443` (port 22 fallback) / `localhost.run` (Pure JVM, Zero Binary)** via maintained JSch with channel-before-forward sequencing, concurrent `stderr` (`extInputStream`) parsing & error surfacing, non-closing keep-alive `ChannelShell` stdin + PTY/shell fallbacks, and an app-scoped persistent Ed25519 SSH keypair.
  - **Cloudflare Tunnel (`libcloudflared.so`)** via `scripts/fetch_cloudflared_arm64.sh` (`jniLibs/arm64-v8a/`), supporting zero-account Quick Tunnels (`*.trycloudflare.com`) and optional Named Tunnels with `TUNNEL_TOKEN` passed strictly via environment variables.
  - **Ngrok v3 (Official Binary)** via `nativeLibraryDir/libngrok.so` with `NGROK_AUTHTOKEN` passed exclusively through environment variables.
  - **Local / Tailscale Private Mesh** with automatic `100.64.0.0/10` Tailscale IPv4 detection and `*.ts.net` Funnel support for zero-public-exposure remote access.
- **Unified Zero-Jank Agent Pill (`AgentPill`)**
  - Single Compose source of truth inside a fixed-width `WindowManager` overlay surface (eliminating per-frame surface resizes), draw-phase-only `drawBehind` border/accent rendering, unified `SizeTransform(clip = false)`, and tabular-numeral (`tnum`) fixed-width tickers.

---

## MCP Tool Catalog (19 Tools)

| Tool | Category | Mutating | Privacy Shield | Description & Key Options |
| --- | --- | :---: | :---: | --- |
| `get_accessibility_tree` | PERCEPTION | No | Yes | Captures UI hierarchy with deterministic `node_id`s (`interactive_only`, `max_depth`, `force_refresh` to bypass 250ms event-invalidated cache). |
| `find_nodes` | PERCEPTION | No | Yes | Searches active UI nodes by `query`, `match_by` (`any`, `text`, `id`, `desc`, `class`), and optional `force_refresh`. |
| `wait_for_element` | PERCEPTION | No | Yes | Polls UI tree until `query` appears or `timeout_ms` elapses. |
| `wait_for_idle` | PERCEPTION | No | No | Waits until the accessibility tree stays unchanged for `stable_ms` (default `500`, max `3000`) within `timeout_ms`. |
| `take_screenshot` | PERCEPTION | No | Yes | Captures screen (`scale`, `quality`, `format`: `jpeg` \| `webp` \| lossless `png`, `redact_status_bar`, `crop: {x,y,width,height}`, `max_dimension`). |
| `tap` | ACTION | Yes | No | Dispatches natural tap at `node_id` center or `(x, y)`. |
| `double_tap` | ACTION | Yes | No | Dispatches natural double-tap at `node_id` or `(x, y)`. |
| `long_press` | ACTION | Yes | No | Presses and holds target for `duration_ms`. |
| `swipe` | ACTION | Yes | No | Curved swipe by `direction` (`up`/`down`/`left`/`right`) or explicit coordinates. |
| `scroll_to` | ACTION | Yes | No | Deterministically swipes (`direction`: `down`/`up`, `max_attempts` up to `5`) until `query` node is visible in viewport. |
| `input_text` | ACTION | Yes | Yes | Enters text via `ACTION_SET_TEXT` with clipboard-paste fallback (`HITL` default on). |
| `press_key` | ACTION | Yes | No | Global navigation/system keys (`back`, `home`, `recents`, `notifications`, `quick_settings`, `power_dialog`, `lock_screen`, `enter`). |
| `batch_actions` | ACTION | Yes | Yes | Executes 1–10 ordered MCP steps in one round trip (`steps`, `stop_on_error` default `true`) with consolidated HITL approval and mid-batch Privacy Shield checks. |
| `launch_app` | SYSTEM | Yes | No | Launches installed app by `package_name`. |
| `open_url` | SYSTEM | Yes | No | Opens `http://` or `https://` URL (`HITL` default on). |
| `get_device_state` | SYSTEM | No | No | Battery, network, screen/lock state, foreground package, display metrics, and OS version. |
| `read_notifications` | SYSTEM | No | No | Snapshots active notifications via `McpNotificationListenerService`. |
| `clipboard_io` | SYSTEM | Write only | No | Reads or writes plain text on the Android clipboard. |
| `list_installed_apps` | SYSTEM | No | No | Lists launchable installed apps (`include_system`, `query`). |

---

## Building & Testing

```bash
# Run all JVM unit, Robolectric, Ktor protocol, and Compose UI tests
./gradlew :app:testDebugUnitTest

# Build debug APK
./gradlew :app:assembleDebug

# Run Android Lint
./gradlew :app:lintDebug
```

### Manual Device Smoke Check

1. Install the debug APK on an Android 11+ device, enable **Accessibility Service**, **Notification Access**, and **Overlay** permissions in the Survival tab, and tap **Add DroidMCP Tile to Quick Settings**.
2. In **Dashboard → Settings**, choose a tunnel provider (`SSH — localhost.run` requires zero setup, or `Ngrok` with your authtoken) and rate limit (`60 / 120 / 300 / ∞`).
3. Start the MCP host (from Dashboard or the Quick Settings tile), open **Connect Client / QR** to copy configs for OpenCode, Claude, or Cursor (or scan the URL-only QR code), and watch incoming calls stream live in **Audit & Traffic**.
4. Verify remote reachability using the Bearer token:
   ```bash
   curl -sS -X POST "$PUBLIC_URL/mcp" \
     -H "Authorization: Bearer $MCP_TOKEN" \
     -H "Content-Type: application/json" \
     -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
   ```
