# Safety, HITL Boundaries & High-Speed Batching

## High-Speed `batch_actions` Recipes

`batch_actions` executes 1–10 sequential tool calls in a single MCP round-trip with unified HITL approval and live mid-batch Privacy Shield checks.

### Good Batch Candidates (Deterministic)
- **Launch & inspect**: `launch_app` -> `wait_for_idle(stable_ms=400)` -> `extract_screen_text`
- **Search flow**: `click_node(text="Search")` -> `clear_and_type(text="wireless headphones", ime_action="search")` -> `wait_for_idle(stable_ms=500)` -> `extract_screen_text`
- **Scroll & tap**: `scroll_to(query="Notifications")` -> `click_node(text="Notifications")` -> `wait_for_idle`
- **Quick device preset**: `set_volume(stream="media", level_percent=35)` -> `media_control(action="play")` -> `show_toast(message="Music started")`

### Avoid Batching When
- Branching depends on unknown screen content (e.g., conditional popups or dynamic search results).
- Combining speculative mutations with sensitive actions (`reply_notification`, `share_content`, `open_url`).

## Security, Privacy Shield & HITL Etiquette

DroidMCP enforces three device-side safety layers. Respect their JSON-RPC error codes:

- **`-32003` (`ACL_DISABLED`)**: The user explicitly disabled this tool. Do not retry it; explain the limitation or use an allowed alternative.
- **`-32004` (`PRIVACY_SHIELD`)**: The active foreground app is protected (e.g., banking, password manager, authenticator). Stop inspecting the screen immediately and notify the user.
- **`-32005` (`OBSERVE_ONLY`)**: Device is in read-only mode. Only perception/status tools are allowed; report findings without attempting mutations.
- **`-32006` (`HITL_DENIED` / `HITL_TIMEOUT`)**: The user denied or let an approval prompt expire on the Dynamic Island. Do not silently retry in a loop; ask the user how they wish to proceed.

## Sensitive Actions Checklist

Before invoking any action with external side effects—sending a message (`reply_notification`), sharing content (`share_content`), opening untrusted links (`open_url`), modifying system settings, or submitting forms/purchases—confirm the exact recipient, payload, and intent with the user.
