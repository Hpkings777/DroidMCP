# DroidMCP — On-Device Android MCP Server & Automation Agent

DroidMCP turns an Android device into a secure, remotely reachable **Model Context Protocol (MCP)** server (`2025-03-26` Streamable HTTP + `2024-11-05` HTTP+SSE), backed by Accessibility Service perception/actions, a hardened zero-trust ACL/HITL engine, pluggable outbound tunnels, and a unified Liquid Glass Agent Pill overlay.

---

## Architecture Highlights

- **Embedded Ktor CIO MCP Server** (`/mcp`, `/sse`, `/messages`, `/health`)
  - Constant-time Bearer token authentication (AES-256-GCM encrypted at rest via Tink + Android Keystore).
  - DNS-rebinding `Origin` validation enforced before POST, DELETE, and SSE stream upgrades.
  - Spoof-proof per-peer sliding-window rate limiter (keys strictly on direct TCP peer address, ignoring client-supplied `X-Forwarded-For`; configurable in Settings: `60`, `120`, `300`, or `Unlimited`).
- **Pluggable Outbound Tunnel Providers (`TunnelProvider`)**
  - **SSH — `localhost.run` (Pure JVM, Zero Binary)**: Powered by maintained JSch (`com.github.mwiede:jsch`) opening a reverse tunnel (`nokey@localhost.run:22`). Requires no account, no signup, and no `.so` binary injection — works on every Android ABI and API 29+ W^X.
  - **SSH — `serveo.net` (Pure JVM, Zero Binary)**: Free, zero-binary SSH reverse-tunnel fallback.
  - **Ngrok v3 (Official Binary)**: Launches `applicationInfo.nativeLibraryDir/libngrok.so` (required on Android API 29+ due to W^X/SELinux `execute_no_trans` restrictions on writable app directories; official `ngrok-java` JNI returns `JNI_VERSION_1_8` which crashes ART). The authtoken is **never** passed on CLI `argv` — it is injected exclusively via the `NGROK_AUTHTOKEN` environment variable with `HOME` and `TMPDIR` sandboxed to `cacheDir` and log redaction enabled.
  - **Localhost Only**: Disables outbound tunneling for ADB port-forwarding (`adb forward tcp:8765 tcp:8765`) or local LAN-only usage.
  - All outbound providers share a supervisor loop with `2s → 60s` exponential backoff, parallel stdout draining, OkHttp health/latency probing, and automatic reconnect on network restoration.
- **Unified Liquid Glass Agent Pill (`AgentPill`)**
  - Single Compose source of truth rendered identically in both the system `WindowManager` overlay and the in-app fallback (strictly one pill on screen at any time).
  - States: **Idle** (minimal glass chip + tunnel offline micro-status), **Executing** (tool name, truncated args one-liner, rotating progress arc, isolated elapsed-time ticker after 1s), **Awaiting HITL** (human summary, Allow once / 5 min / Deny ≥48dp touch targets, isolated countdown ring, amber attention glow), and **Error**.
  - Respects Android `ANIMATOR_DURATION_SCALE == 0` reduced-motion settings, display cutout/status-bar top insets, and API 31+ `blurBehindRadius`.
- **Zero-Trust Access Control & Privacy Shield**
  - Three execution tiers: `OBSERVE_ONLY`, `GUARDED_CONTROL`, `FULL_AUTONOMOUS`.
  - Word-bounded (`\b...\b`) sensitive keyword detection prevents substring false positives (e.g., `spinning`, `wireless`, `prototype`).
  - Room-backed audit log with **JSON** and RFC-4180 **CSV** export (with spreadsheet formula neutralization) via `FileProvider` share sheet.

---

## MCP Tool Catalog (18 Tools)

| Tool | Category | Mutating | Privacy Shield | Description & Key Options |
| --- | --- | :---: | :---: | --- |
| `get_accessibility_tree` | PERCEPTION | No | Yes | Captures live UI hierarchy with deterministic `node_id`s (`interactive_only`, `max_depth`). |
| `find_nodes` | PERCEPTION | No | Yes | Searches active UI nodes by `query` and `match_by` (`any`, `text`, `id`, `desc`, `class`). |
| `wait_for_element` | PERCEPTION | No | Yes | Polls UI tree until `query` appears or `timeout_ms` elapses. |
| `wait_for_idle` | PERCEPTION | No | No | Waits until the accessibility tree stays unchanged for `stable_ms` (default `500`, max `3000`) within `timeout_ms`. |
| `take_screenshot` | PERCEPTION | No | Yes | Captures screen (`scale`, `quality`, `format`: `jpeg` \| `webp` \| lossless `png`, `redact_status_bar`: default `false` paints black bar over status bar). |
| `tap` | ACTION | Yes | No | Dispatches natural tap at `node_id` center or `(x, y)`. |
| `double_tap` | ACTION | Yes | No | Dispatches natural double-tap at `node_id` or `(x, y)`. |
| `long_press` | ACTION | Yes | No | Presses and holds target for `duration_ms`. |
| `swipe` | ACTION | Yes | No | Curved swipe by `direction` (`up`/`down`/`left`/`right`) or explicit coordinates. |
| `scroll_to` | ACTION | Yes | No | Deterministically swipes (`direction`: `down`/`up`, `max_attempts` up to `5`) until `query` node is visible in viewport. |
| `input_text` | ACTION | Yes | Yes | Enters text via `ACTION_SET_TEXT` with clipboard-paste fallback (`HITL` default on). |
| `press_key` | ACTION | Yes | No | Global navigation/system keys (`back`, `home`, `recents`, `notifications`, `quick_settings`, `power_dialog`, `lock_screen`, `enter`). |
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

1. Install the debug APK on an Android 11+ device, enable **Accessibility Service**, **Notification Access**, and **Overlay** permissions in the Survival tab.
2. In **Dashboard → Settings**, choose a tunnel provider (`SSH — localhost.run` requires zero setup, or `Ngrok` with your authtoken) and rate limit (`60 / 120 / 300 / Unlimited`).
3. Start the MCP host and verify remote reachability using the copied Bearer token:
   ```bash
   curl -sS -X POST "$PUBLIC_URL/mcp" \
     -H "Authorization: Bearer $MCP_TOKEN" \
     -H "Content-Type: application/json" \
     -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}'
   ```
4. Export audit logs from **Audit Inspector** using the **JSON** or **CSV** share buttons.
