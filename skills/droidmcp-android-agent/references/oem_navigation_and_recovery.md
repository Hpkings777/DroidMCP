# OEM-Agnostic Navigation & Failure Recovery

Android skins (Pixel, Samsung OneUI, Xiaomi HyperOS/MIUI, OnePlus OxygenOS, Nothing OS, Motorola) arrange launchers, Quick Settings tiles, and Settings submenus differently. Follow these universal rules so workflows never break across devices.

## Universal Navigation Shortcuts

| Goal | Do This (Universal) | Avoid This (Brittle) |
|---|---|---|
| Open an app | `list_installed_apps(query="...")` -> `launch_app(package_name=...)` | Swiping home pages or tapping icon coordinates |
| Open Wi-Fi / Bluetooth / Battery / Display / App Settings | `open_system_settings(panel=...)` | Scrolling through Settings looking for OEM labels |
| Open a web page or deep link | `open_url(url="https://...")` | Opening Chrome and typing into the address bar |
| Control media / volume / torch / brightness | `media_control`, `set_volume`, `toggle_flashlight`, `set_brightness` | Swiping down Quick Settings and hunting tiles |
| Set an alarm or timer | `set_alarm_or_timer` | Navigating OEM Clock apps |
| Handle notifications | `read_notifications` -> `reply_notification` / `dismiss_notification` | Pulling down the shade and swiping cards |
| Pull down notification / QS shade intentionally | `open_panel(panel="notifications"|"quick_settings")` | Edge-swiping from top pixels |

## Systematic Error Recovery

Every failed lookup (`click_node`, `find_nodes`, `wait_for_element`, `scroll_to`) returns `foreground_package` and `nearby_clickable_nodes`. Use them before taking a screenshot:

1. **Unexpected foreground package (`com.google.android.permissioncontroller`, `com.android.systemui`, OEM installer)**
   - A runtime permission dialog or system chooser intercepted the screen.
   - Check `nearby_clickable_nodes` for `"While using the app"`, `"Allow"`, `"OK"`, or `"Cancel"` and handle per user intent.

2. **Keyboard occluding lower buttons (`keyboard_visible: true`)**
   - After `clear_and_type`, prefer passing `ime_action: "search"|"send"|"enter"` to submit without needing the submit button.
   - If you must tap a button hidden behind the IME, call `press_key(key="back")` once to close the keyboard, then `click_node`.

3. **Non-clickable text label inside a clickable row**
   - `click_node` automatically walks up the accessibility tree to the nearest clickable ancestor. Prefer `click_node(text="...")` over raw `tap(node_id=...)` on leaf `TextView`s.

4. **Element below the fold**
   - Call `scroll_to(query="...", direction="down", max_attempts=5)`. If still missing at the bottom, reverse with `direction="up"`.

5. **WebView / custom canvas input rejected `ACTION_SET_TEXT`**
   - Both `input_text` and `clear_and_type` automatically fall back to clipboard paste (`ACTION_PASTE`). If a field still does not focus, tap its bounds first with `tap`, wait 150ms (`wait_for_idle`), and call `clear_and_type`.

6. **Screen asleep or dimmed**
   - Check `get_device_state` (`screen_interactive`, `device_locked`). Call `wake_screen` if the screen is off. If `device_locked: true`, ask the user to unlock—never guess PINs or passcodes.
