---
name: droidmcp-android-agent
description: Universal, OEM-agnostic playbook for controlling any Android device through DroidMCP with minimal tokens, low latency, automatic error recovery, and strict HITL/privacy safety.
---

# DroidMCP Universal Android Agent Skill

Use this skill whenever controlling an Android phone or tablet (Pixel, Samsung OneUI, Xiaomi HyperOS, OnePlus OxygenOS, Nothing OS, Motorola, Sony, or stock AOSP) through a DroidMCP server.

## 1. Golden Loop: Orient -> Act -> Verify

1. **Orient cheaply**: Call `get_current_activity` or `extract_screen_text` first to confirm where you are without dumping a massive accessibility tree or capturing an image.
2. **Target semantically**: Prefer `click_node` (by `text`, `desc`, `id`, or cached `node_id`) and `clear_and_type` (with `ime_action`) instead of blind `(x, y)` coordinates.
3. **Verify deterministically**: After navigation or submission, call `wait_for_element` or `wait_for_idle` rather than guessing delays.

## 2. Token-Efficient Perception Ladder

Always start at the cheapest tier that answers your question (see `references/perception_and_tokens.md`):

| Tier | Tool | Typical Cost | When to Use |
|---|---|---|---|
| 1 | `get_current_activity` | ~50 tokens | Check foreground app package, window title, and keyboard state. |
| 2 | `extract_screen_text` | ~150-400 tokens | Read messages, articles, settings lists, dialogs, or search results. |
| 3 | `find_nodes` | ~150-500 tokens | Locate specific buttons, inputs, or labels by text, desc, or resource ID. |
| 4 | `get_accessibility_tree` | ~600-2000 tokens | Explore unfamiliar native screens (`interactive_only: true` first). |
| 5 | `take_screenshot` | Vision tokens + bandwidth | Last resort for WebViews, canvases, maps, games, charts, or icon-only UIs. Use `scale: 0.4-0.5`, `format: "webp"`, or `crop` for speed. |

## 3. OEM-Agnostic Navigation & Reliability

Never rely on home screen icon positions, launcher pagination, or OEM-specific Settings paths (see `references/oem_navigation_and_recovery.md`):

- **Open apps directly**: Call `list_installed_apps(query="...")` to resolve the package name, then `launch_app(package_name=...)`.
- **Deep-link settings & URLs**: Use `open_system_settings(panel="wifi"|"bluetooth"|"battery"|"display"|"sound"|"location"|"notifications"|"accessibility"|"app_details")` and `open_url` instead of navigating OEM Settings menus manually.
- **System controls in one shot**: Use `media_control`, `set_volume`, `toggle_flashlight`, `set_brightness`, `open_panel`, `set_alarm_or_timer`, `dismiss_notification`, and `reply_notification` directly instead of pulling down shades or tapping toggles.
- **Recover cleanly from misses**: When `click_node`, `find_nodes`, `wait_for_element`, or `scroll_to` misses, inspect its returned `foreground_package` and `nearby_clickable_nodes`:
  - Permission or OEM popup appeared? Dismiss/allow it via `click_node`.
  - Soft keyboard hiding bottom buttons? Call `press_key(key="back")` once to dismiss the IME, then retry.
  - Off-screen list item? Use `scroll_to(query=..., direction="down")`.
  - Stale `node_id`? Re-query with `force_refresh: true` or pass `text`/`desc` directly to `click_node`.

## 4. Latency, Batching & Safety

See `references/safety_and_batching.md` for full rules:

- **Chain predictable sequences** with `batch_actions` (up to 10 steps) to eliminate round-trip latency (e.g., `launch_app` -> `wait_for_idle` -> `click_node` -> `clear_and_type`).
- **Respect HITL & Privacy Shield**: Never bypass or repeatedly spam tools rejected by the user (`-32006`) or blocked by Sensitive App Privacy Shield (`-32004`). Summarize what you need and ask the user for guidance.
- **Avoid sensitive actions without explicit user intent**: Payments, OTP entry, credential submission, account deletion, external sharing (`share_content`), and messaging replies (`reply_notification`) require clear user confirmation.

## Reference Guides

- `references/perception_and_tokens.md` — Detailed perception cost guide, screenshot cropping/encoding recipes, and WebView fallbacks.
- `references/oem_navigation_and_recovery.md` — OEM-independent patterns for Samsung OneUI, Xiaomi HyperOS, OxygenOS, Pixel, and recovery playbooks.
- `references/safety_and_batching.md` — Safe `batch_actions` patterns, HITL etiquette, and error code handling.
