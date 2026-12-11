# Perception & Token Efficiency Guide

## Choosing the Cheapest Perception Tool

1. **Confirming location (`get_current_activity`)**
   - Returns `foreground_package`, `window_title`, `keyboard_visible`, and `screen_interactive` in <20ms.
   - Use before acting to detect unexpected popups, lock screens, or app switches.

2. **Reading visible content (`extract_screen_text`)**
   - Returns deduplicated, reading-order text lines across active windows with zero structural JSON bloat.
   - Ideal for reading chats, emails, feed items, confirmation banners, error messages, and settings values.

3. **Targeting controls (`find_nodes` / `click_node`)**
   - If you already know the label, icon description, or resource ID (e.g. `"Send"`, `"Search"`, `"submit_button"`), call `click_node` directly—it searches the tree, walks up to the nearest clickable ancestor, and taps in **one round-trip**.
   - Use `find_nodes` when multiple matches may exist and you need to disambiguate by bounds or class name.

4. **Exploring unknown screens (`get_accessibility_tree`)**
   - Always keep `interactive_only: true` on your first pass.
   - Only set `interactive_only: false` when static non-clickable text is missing from the pruned tree.
   - Reuse the 250ms cache for rapid follow-ups; pass `force_refresh: true` only after animations or external state changes.

5. **Visual perception (`take_screenshot`)**
   - Reserve for WebViews, Canvas/Flutter/Unity apps, maps, charts, camera previews, or unlabeled icon grids.
   - **Fast defaults**: `scale: 0.45`, `quality: 70`, `format: "webp"` (or `"jpeg"`).
   - **Region inspection**: Pass `crop: {"x": ..., "y": ..., "width": ..., "height": ...}` to inspect a specific dialog, captcha-free chart, or button row at high clarity with 5x smaller payloads.
   - **OCR / crisp text**: Use `format: "png"` combined with `crop` on the region of interest.
   - **Privacy**: Pass `redact_status_bar: true` when sharing screenshots that should not reveal notification previews.
