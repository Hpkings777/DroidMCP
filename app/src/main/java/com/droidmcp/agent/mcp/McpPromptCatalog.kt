package com.droidmcp.agent.mcp

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

data class McpPromptArgument(
    val name: String,
    val description: String,
    val required: Boolean = false
)

data class McpPromptSpec(
    val name: String,
    val title: String,
    val description: String,
    val arguments: List<McpPromptArgument> = emptyList(),
    val render: (Map<String, String>) -> String
)

data class McpResourceSpec(
    val uri: String,
    val name: String,
    val description: String,
    val mimeType: String = "text/markdown",
    val content: String
)

/**
 * Universal, phone-agnostic MCP server instructions, reusable prompt templates, and embedded
 * reference resources so any connected AI client (Claude, Cursor, OpenCode, Gemini CLI, etc.)
 * operates reliably across Pixel, Samsung OneUI, Xiaomi HyperOS, OxygenOS, Nothing OS, and AOSP.
 */
object McpPromptCatalog {

    const val SERVER_INSTRUCTIONS: String = """DroidMCP gives you fast, safe, OEM-agnostic control over this Android device. Follow these rules on every phone (Pixel, Samsung OneUI, Xiaomi HyperOS, OxygenOS, Nothing OS, AOSP):

1. TOKEN-EFFICIENT PERCEPTION LADDER (cheapest first):
   - Start with `get_current_activity` (~50 tokens) to check foreground app, title, and keyboard state.
   - Use `extract_screen_text` to read screen text cleanly instead of dumping full trees.
   - Use `find_nodes` or `click_node` (by text/desc/id) before calling `get_accessibility_tree`.
   - When using `get_accessibility_tree`, keep `interactive_only=true` unless static text is missing.
   - Reserve `take_screenshot` for WebViews, canvases, maps, charts, or icon-only UIs; use `scale=0.45`, `format="webp"`, or `crop` to cut latency.

2. OEM-AGNOSTIC NAVIGATION & ONE-SHOT CONTROLS:
   - Never hunt home screens or OEM Settings menus: use `list_installed_apps` + `launch_app`, `open_system_settings`, and `open_url`.
   - Use direct system tools (`media_control`, `set_volume`, `toggle_flashlight`, `set_brightness`, `open_panel`, `set_alarm_or_timer`, `dismiss_notification`, `reply_notification`) instead of dragging shades.
   - Prefer `click_node` (auto-walks to nearest clickable ancestor) and `clear_and_type` (atomic focus + clear + type + optional `ime_action`).
   - Use `wait_for_element`, `wait_for_idle`, and `scroll_to` instead of blind sleeps.

3. RECOVERY & SAFETY:
   - On any miss, inspect returned `foreground_package` and `nearby_clickable_nodes` to spot permission popups, keyboard occlusion (dismiss with `press_key(key="back")`), or off-screen items (`scroll_to`).
   - Chain predictable multi-step flows (up to 10 steps) with `batch_actions` to cut round-trip latency.
   - Strictly honor ACL (`-32003`), Privacy Shield (`-32004`), Observe-Only (`-32005`), and HITL denials (`-32006`) without retry loops. Confirm external side effects (messages, shares, payments, OTPs) with the user."""

    val prompts: List<McpPromptSpec> = listOf(
        McpPromptSpec(
            name = "android_agent_playbook",
            title = "Universal Android Agent Playbook",
            description = "Loads the complete OEM-agnostic DroidMCP perception, navigation, batching, and safety playbook into context.",
            render = {
                """Apply the DroidMCP Universal Android Agent Playbook for this session:

$SERVER_INSTRUCTIONS

Recommended execution loop:
1. Orient with `get_current_activity` or `extract_screen_text`.
2. Act with `click_node`, `clear_and_type`, system control tools, or `batch_actions`.
3. Verify with `wait_for_element` / `wait_for_idle` / `extract_screen_text`.
4. Read `droidmcp://skills/oem-recovery` if any UI step behaves unexpectedly."""
            }
        ),
        McpPromptSpec(
            name = "navigate_and_complete_task",
            title = "Navigate & Complete Android Task",
            description = "Structured OEM-agnostic plan for opening an app or screen and completing a user goal efficiently.",
            arguments = listOf(
                McpPromptArgument(
                    name = "goal",
                    description = "The concrete task to accomplish on the Android device.",
                    required = true
                ),
                McpPromptArgument(
                    name = "app_hint",
                    description = "Optional app name or package hint (e.g. 'Spotify', 'com.android.settings').",
                    required = false
                )
            ),
            render = { args ->
                val goal = args["goal"].orEmpty().ifBlank { "complete the requested phone action" }
                val appHint = args["app_hint"].orEmpty().trim()
                val appStep = if (appHint.isNotBlank()) {
                    "1. Resolve '$appHint' via `list_installed_apps(query=\"$appHint\")` if needed, then `launch_app` (or `open_system_settings` / `open_url` if it's a settings panel or URL)."
                } else {
                    "1. Check `get_current_activity` first; use `list_installed_apps` + `launch_app`, `open_system_settings`, or direct system tools (`media_control`, `set_volume`, `set_alarm_or_timer`, etc.) when applicable."
                }
                """Complete this Android task with minimal tokens and zero OEM assumptions:
Goal: $goal

Execution plan:
$appStep
2. Wait cleanly with `wait_for_idle` or `wait_for_element` (never blind sleeps).
3. Inspect with `extract_screen_text` or `find_nodes`; use `click_node` and `clear_and_type(ime_action=...)` for deterministic actions, batching predictable sequences via `batch_actions`.
4. Only call `take_screenshot` if the screen is a WebView, map, canvas, or unlabeled icon layout.
5. Before sending messages, sharing content, or confirming payments/deletions, verify intent with the user and respect HITL prompts."""
            }
        ),
        McpPromptSpec(
            name = "recover_from_ui_error",
            title = "Recover From Android UI Failure",
            description = "Diagnostic checklist to recover when an element isn't found, a tap had no effect, or an OEM dialog interrupted the flow.",
            arguments = listOf(
                McpPromptArgument(
                    name = "failed_tool",
                    description = "Tool name that failed or timed out (e.g. 'click_node', 'wait_for_element').",
                    required = true
                ),
                McpPromptArgument(
                    name = "target",
                    description = "Target text, node_id, or screen you expected.",
                    required = false
                )
            ),
            render = { args ->
                val failedTool = args["failed_tool"].orEmpty().ifBlank { "UI action" }
                val target = args["target"].orEmpty().ifBlank { "the expected UI element" }
                """Recover systematically from `$failedTool` failing on `$target`:
1. Call `get_current_activity` to check `foreground_package`, `window_title`, and `keyboard_visible`.
2. If `foreground_package` is a permission controller, launcher, or unexpected dialog, call `extract_screen_text` and handle the popup explicitly.
3. If `keyboard_visible` is true and your target sits in the lower half of the screen, dismiss the IME with `press_key(key="back")` and retry.
4. If the target is inside a scrollable container, call `scroll_to(query="$target", direction="down")` (or `"up"`).
5. If a `node_id` went stale, pass `text`/`desc`/`id` directly to `click_node` or call `find_nodes(force_refresh=true)`.
6. Only if the tree has no usable nodes (WebView/canvas/icons), take a scaled/cropped `take_screenshot`."""
            }
        ),
        McpPromptSpec(
            name = "triage_notifications",
            title = "Summarize & Triage Notifications",
            description = "Safely inspects active Android notifications, prioritizes urgent items, and asks before replying or dismissing.",
            arguments = listOf(
                McpPromptArgument(
                    name = "limit",
                    description = "Maximum notifications to inspect (default: 20).",
                    required = false
                )
            ),
            render = { args ->
                val limit = args["limit"]?.toIntOrNull()?.coerceIn(1, 100) ?: 20
                """Triage this phone's active notifications safely:
1. Call `read_notifications(limit=$limit)` once.
2. Group notifications into Urgent/Actionable (messages with `canReply=true`, calendar/alarms, delivery/OTP alerts) vs Low-Priority/Promotional.
3. Summarize concisely with sender, app, and key text—never echo raw OTP codes unless explicitly asked.
4. Propose concrete next actions (`reply_notification`, `dismiss_notification`, or `launch_app`) and wait for explicit user confirmation before replying or clearing notifications."""
            }
        )
    )

    val resources: List<McpResourceSpec> = listOf(
        McpResourceSpec(
            uri = "droidmcp://skills/android-agent",
            name = "DroidMCP Universal Android Agent Skill",
            description = "Token-efficient perception ladder, OEM-agnostic navigation, batching, and HITL safety rules.",
            content = """# DroidMCP Universal Android Agent Skill

$SERVER_INSTRUCTIONS

## Quick Tool Selector
- **Where am I?** -> `get_current_activity`
- **Read visible text** -> `extract_screen_text`
- **Tap a labeled control in 1 call** -> `click_node(text=...)`
- **Replace field text & submit** -> `clear_and_type(text=..., ime_action="search"|"send"|"enter")`
- **Find off-screen item** -> `scroll_to(query=..., direction="down")`
- **Chain 2-10 steps** -> `batch_actions`
- **Open any Android settings page** -> `open_system_settings(panel=...)`
- **Control hardware/media** -> `media_control`, `set_volume`, `toggle_flashlight`, `set_brightness`, `wake_screen`
- **Manage notifications** -> `read_notifications`, `reply_notification`, `dismiss_notification`
- **Create alarms/timers** -> `set_alarm_or_timer`
- **Feedback cues** -> `haptic_feedback`, `show_toast`"""
        ),
        McpResourceSpec(
            uri = "droidmcp://skills/oem-recovery",
            name = "OEM-Agnostic Recovery & Troubleshooting Guide",
            description = "Cross-OEM recovery tactics for Pixel, Samsung OneUI, Xiaomi HyperOS, OxygenOS, and Nothing OS.",
            content = """# OEM-Agnostic Recovery & Troubleshooting Guide

1. **Permission & OEM Popups**: Always inspect `foreground_package` and `nearby_clickable_nodes` returned on tool misses. Packages like `com.google.android.permissioncontroller`, `com.miui.securitycenter`, or `com.samsung.android.*` indicate an interstitial dialog.
2. **Keyboard Occlusion**: `get_current_activity` reports `keyboard_visible`. Use `clear_and_type(..., ime_action="search"|"send"|"enter")` to submit directly, or send `press_key(key="back")` once to hide the keyboard before tapping lower controls.
3. **Clickable Ancestor Mismatch**: Leaf `TextView` nodes often report `clickable=false`. Always prefer `click_node(text=...)` which walks up to the nearest clickable ancestor automatically.
4. **System Shortcuts Beat UI Drilling**: Use `open_system_settings`, `toggle_flashlight`, `set_volume`, `media_control`, `open_panel`, and `set_alarm_or_timer` instead of navigating vendor-customized Settings trees or Quick Settings tiles.
5. **Fast Screenshots When Needed**: For WebViews/maps/canvases, pass `scale=0.45`, `format="webp"`, and `crop={x,y,width,height}` when inspecting a specific area."""
        )
    )

    private val promptByName: Map<String, McpPromptSpec> = prompts.associateBy { it.name }
    private val resourceByUri: Map<String, McpResourceSpec> = resources.associateBy { it.uri }

    fun findPrompt(name: String): McpPromptSpec? = promptByName[name]

    fun findResource(uri: String): McpResourceSpec? = resourceByUri[uri]

    fun listPromptsJson(): JsonArray = buildJsonArray {
        prompts.forEach { prompt ->
            add(buildJsonObject {
                put("name", prompt.name)
                put("title", prompt.title)
                put("description", prompt.description)
                if (prompt.arguments.isNotEmpty()) {
                    put("arguments", buildJsonArray {
                        prompt.arguments.forEach { arg ->
                            add(buildJsonObject {
                                put("name", arg.name)
                                put("description", arg.description)
                                put("required", arg.required)
                            })
                        }
                    })
                }
            })
        }
    }

    fun getPromptJson(name: String, rawArguments: JsonObject?): JsonObject? {
        val spec = findPrompt(name) ?: return null
        val argMap = buildMap {
            rawArguments?.forEach { (k, v) ->
                runCatching { v.jsonPrimitive.content }.getOrNull()?.let { put(k, it) }
            }
        }
        val rendered = spec.render(argMap)
        return buildJsonObject {
            put("description", spec.description)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    putJsonObject("content") {
                        put("type", "text")
                        put("text", rendered)
                    }
                })
            })
        }
    }

    fun listResourcesJson(): JsonArray = buildJsonArray {
        resources.forEach { res ->
            add(buildJsonObject {
                put("uri", res.uri)
                put("name", res.name)
                put("description", res.description)
                put("mimeType", res.mimeType)
            })
        }
    }

    fun readResourceJson(uri: String): JsonObject? {
        val res = findResource(uri) ?: return null
        return buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("uri", res.uri)
                    put("mimeType", res.mimeType)
                    put("text", res.content)
                })
            })
        }
    }
}
