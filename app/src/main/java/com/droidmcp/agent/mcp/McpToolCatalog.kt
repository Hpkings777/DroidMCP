package com.droidmcp.agent.mcp

import com.droidmcp.agent.domain.McpToolSpec
import com.droidmcp.agent.domain.ToolCategory
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

object McpToolCatalog {

    val allTools: List<McpToolSpec> = listOf(
        // ==================== PERCEPTION ====================
        McpToolSpec(
            name = "get_current_activity",
            category = ToolCategory.PERCEPTION,
            description = "Cheapest orientation call (~50 tokens): returns foreground package, active window title, keyboard visibility, and awake state without dumping the UI tree. Use first before heavier inspection.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = "{}",
            inputSchema = schema(properties = buildJsonObject {})
        ),
        McpToolSpec(
            name = "extract_screen_text",
            category = ToolCategory.PERCEPTION,
            description = "Returns a clean, deduplicated reading-order text digest of the active screen. Prefer over get_accessibility_tree or take_screenshot when reading chats, lists, banners, or settings.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = true,
            sampleArgsJson = """{"max_lines": 80, "force_refresh": false}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("max_lines") {
                        put("type", "integer")
                        put("description", "Maximum deduplicated text lines to return (1-300, default: 120).")
                    }
                    putJsonObject("force_refresh") {
                        put("type", "boolean")
                        put("description", "Bypass the 250ms event-invalidated tree cache (default: false).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "get_accessibility_tree",
            category = ToolCategory.PERCEPTION,
            description = "Captures the live Android UI accessibility hierarchy with deterministic node_ids (n_0, n_1, ...) and bounds. Keep interactive_only=true first; prefer extract_screen_text or find_nodes when you already know what you want.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = true,
            sampleArgsJson = """{"interactive_only": true, "max_depth": 18}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("interactive_only") {
                        put("type", "boolean")
                        put("description", "Prune non-interactive layout containers to minimize LLM tokens (default: true).")
                    }
                    putJsonObject("max_depth") {
                        put("type", "integer")
                        put("description", "Maximum tree traversal depth (1-50, default: 20).")
                    }
                    putJsonObject("force_refresh") {
                        put("type", "boolean")
                        put("description", "Bypass the 250ms event-invalidated tree cache and force a fresh window walk (default: false).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "find_nodes",
            category = ToolCategory.PERCEPTION,
            description = "Searches the active UI tree for nodes matching text, contentDescription, resource ID, or class name. Returns recovery metadata (foreground_package, nearby_clickable_nodes) on miss. Prefer click_node to find and tap in one call.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = true,
            sampleArgsJson = """{"query": "Search", "match_by": "any"}""",
            inputSchema = schema(
                required = listOf("query"),
                properties = buildJsonObject {
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "Case-insensitive substring to search for.")
                    }
                    putJsonObject("match_by") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("any"))
                            add(JsonPrimitive("text"))
                            add(JsonPrimitive("id"))
                            add(JsonPrimitive("desc"))
                            add(JsonPrimitive("class"))
                        })
                        put("description", "Field to match against (default: any).")
                    }
                    putJsonObject("force_refresh") {
                        put("type", "boolean")
                        put("description", "Bypass the 250ms event-invalidated tree cache (default: false).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "wait_for_element",
            category = ToolCategory.PERCEPTION,
            description = "Polls the UI tree until a node matching query appears or timeout_ms elapses. Prefer over blind sleeps after navigation; returns recovery metadata on timeout.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = true,
            sampleArgsJson = """{"query": "Continue", "timeout_ms": 4000, "poll_interval_ms": 250}""",
            inputSchema = schema(
                required = listOf("query"),
                properties = buildJsonObject {
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "Text, contentDescription, or resource ID substring to await.")
                    }
                    putJsonObject("match_by") {
                        put("type", "string")
                        put("description", "any | text | id | desc | class (default: any).")
                    }
                    putJsonObject("timeout_ms") {
                        put("type", "integer")
                        put("description", "Timeout in milliseconds (default: 5000, max: 30000).")
                    }
                    putJsonObject("poll_interval_ms") {
                        put("type", "integer")
                        put("description", "Polling interval in milliseconds (default: 250).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "wait_for_idle",
            category = ToolCategory.PERCEPTION,
            description = "Waits until the active accessibility tree remains unchanged for stable_ms (default: 500ms). Use after launch_app, taps, or submissions instead of fixed sleeps.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = """{"stable_ms": 500, "timeout_ms": 5000}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("stable_ms") {
                        put("type", "integer")
                        put("description", "Required quiet duration in milliseconds with no UI changes (100-3000, default: 500).")
                    }
                    putJsonObject("timeout_ms") {
                        put("type", "integer")
                        put("description", "Maximum wait timeout in milliseconds (500-15000, default: 5000).")
                    }
                    putJsonObject("poll_interval_ms") {
                        put("type", "integer")
                        put("description", "Polling interval in milliseconds (50-500, default: 150).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "wait_for_ui",
            category = ToolCategory.PERCEPTION,
            description = "Unified smart UI wait: awaits specific text/query, a foreground package_name, and/or UI idle stability in one call instead of polling loops.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = true,
            sampleArgsJson = """{"wait_for_text": "Continue", "timeout_ms": 5000}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("wait_for_text") {
                        put("type", "string")
                        put("description", "Optional visible text, desc, or id substring to wait for.")
                    }
                    putJsonObject("wait_for_package") {
                        put("type", "string")
                        put("description", "Optional foreground Android package name to wait for.")
                    }
                    putJsonObject("wait_until_idle") {
                        put("type", "boolean")
                        put("description", "Wait until UI events settle for stable_ms (default: false unless no text/package given).")
                    }
                    putJsonObject("stable_ms") {
                        put("type", "integer")
                        put("description", "Quiet window in ms for idle detection (100-3000, default: 450).")
                    }
                    putJsonObject("timeout_ms") {
                        put("type", "integer")
                        put("description", "Maximum wait time in ms (500-15000, default: 5000).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "take_screenshot",
            category = ToolCategory.PERCEPTION,
            description = "Captures a zero-prompt screenshot (Android 11+). Reserve for WebViews, canvases, maps, charts, or icon-only UIs; avoid for standard native text screens. Use scale=0.45, format='webp', or crop for speed.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = true,
            sampleArgsJson = """{"scale": 0.5, "quality": 75, "format": "webp", "redact_status_bar": false}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("scale") {
                        put("type", "number")
                        put("description", "Proportional downscale factor between 0.2 and 1.0 (default: 0.5).")
                    }
                    putJsonObject("quality") {
                        put("type", "integer")
                        put("description", "Compression quality 30-100 for jpeg/webp (ignored for lossless png, default: 75).")
                    }
                    putJsonObject("format") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("jpeg"))
                            add(JsonPrimitive("webp"))
                            add(JsonPrimitive("png"))
                        })
                        put("description", "Image output format: jpeg, webp, or lossless png (default: jpeg).")
                    }
                    putJsonObject("redact_status_bar") {
                        put("type", "boolean")
                        put("description", "When true, paints a solid black bar over the Android status bar before encoding so notification previews do not leak (default: false).")
                    }
                    putJsonObject("crop") {
                        put("type", "object")
                        put("description", "Optional region crop in original screen pixels applied before scaling/compression to cut latency and payload size.")
                        putJsonObject("properties") {
                            putJsonObject("x") { put("type", "integer") }
                            putJsonObject("y") { put("type", "integer") }
                            putJsonObject("width") { put("type", "integer") }
                            putJsonObject("height") { put("type", "integer") }
                        }
                    }
                    putJsonObject("max_dimension") {
                        put("type", "integer")
                        put("description", "Optional maximum width/height cap in pixels (128-4096) applied after cropping.")
                    }
                }
            )
        ),

        // ==================== ACTION ====================
        McpToolSpec(
            name = "click_node",
            category = ToolCategory.ACTION,
            description = "Preferred one-shot UI click: resolves a node by node_id, text, desc, or id, automatically walks up to the nearest clickable ancestor, and taps it. Returns foreground_package and nearby_clickable_nodes on miss.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"text": "Search"}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("node_id") {
                        put("type", "string")
                        put("description", "Cached node_id from get_accessibility_tree / find_nodes.")
                    }
                    putJsonObject("text") {
                        put("type", "string")
                        put("description", "Case-insensitive visible text substring to match and click.")
                    }
                    putJsonObject("desc") {
                        put("type", "string")
                        put("description", "Case-insensitive contentDescription substring to match and click.")
                    }
                    putJsonObject("id") {
                        put("type", "string")
                        put("description", "Case-insensitive viewIdResourceName substring to match and click.")
                    }
                    putJsonObject("index") {
                        put("type", "integer")
                        put("description", "0-based match index when multiple nodes match (default: 0).")
                    }
                    putJsonObject("force_refresh") {
                        put("type", "boolean")
                        put("description", "Force fresh accessibility window capture before matching (default: false).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "clear_and_type",
            category = ToolCategory.ACTION,
            description = "Atomic focus + clear + text entry + optional IME submit action (enter/search/send). Prefer over separate tap + input_text + press_key calls for search bars and forms.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = true,
            isMutating = true,
            isPrivacySensitive = true,
            sampleArgsJson = """{"text": "DroidMCP", "ime_action": "search"}""",
            inputSchema = schema(
                required = listOf("text"),
                properties = buildJsonObject {
                    putJsonObject("text") {
                        put("type", "string")
                        put("description", "Replacement text to enter into the target input field.")
                    }
                    putJsonObject("node_id") {
                        put("type", "string")
                        put("description", "Optional cached node_id of the input field.")
                    }
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "Optional hint/label/id substring to locate the input field if node_id is omitted.")
                    }
                    putJsonObject("ime_action") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("none"))
                            add(JsonPrimitive("enter"))
                            add(JsonPrimitive("search"))
                            add(JsonPrimitive("send"))
                        })
                        put("description", "Optional IME submit action after typing (default: none).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "tap",
            category = ToolCategory.ACTION,
            description = "Dispatches a natural human-timed tap gesture at a cached node_id center or explicit (x, y) coordinates. Prefer click_node for labeled native UI; use tap for canvases, maps, or WebViews.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"x": 540, "y": 1100}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("node_id") {
                        put("type", "string")
                        put("description", "Deterministic node_id from get_accessibility_tree / find_nodes.")
                    }
                    putJsonObject("x") {
                        put("type", "integer")
                        put("description", "Explicit screen X coordinate in pixels.")
                    }
                    putJsonObject("y") {
                        put("type", "integer")
                        put("description", "Explicit screen Y coordinate in pixels.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "double_tap",
            category = ToolCategory.ACTION,
            description = "Performs a natural double-tap gesture on a target node_id or screen coordinate (e.g. map zoom, video seek, like).",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"x": 540, "y": 1100, "interval_ms": 110}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("node_id") {
                        put("type", "string")
                        put("description", "Target node_id from latest accessibility tree.")
                    }
                    putJsonObject("x") {
                        put("type", "integer")
                        put("description", "Screen X coordinate.")
                    }
                    putJsonObject("y") {
                        put("type", "integer")
                        put("description", "Screen Y coordinate.")
                    }
                    putJsonObject("interval_ms") {
                        put("type", "integer")
                        put("description", "Delay between taps in ms (default: 110).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "long_press",
            category = ToolCategory.ACTION,
            description = "Presses and holds a target node_id or screen coordinate to trigger context menus, multi-select, or drag handles.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"x": 540, "y": 1100, "duration_ms": 650}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("node_id") {
                        put("type", "string")
                        put("description", "Target node_id.")
                    }
                    putJsonObject("x") {
                        put("type", "integer")
                        put("description", "Screen X coordinate.")
                    }
                    putJsonObject("y") {
                        put("type", "integer")
                        put("description", "Screen Y coordinate.")
                    }
                    putJsonObject("duration_ms") {
                        put("type", "integer")
                        put("description", "Hold duration in ms (300-3000, default: 650).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "swipe",
            category = ToolCategory.ACTION,
            description = "Performs a smooth curved swipe gesture by direction (up, down, left, right) or explicit start/end coordinates. Prefer scroll_to when searching a list for a specific label.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"direction": "up", "duration_ms": 320}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("direction") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("up"))
                            add(JsonPrimitive("down"))
                            add(JsonPrimitive("left"))
                            add(JsonPrimitive("right"))
                        })
                        put("description", "Directional swipe computed dynamically from display dimensions.")
                    }
                    putJsonObject("start_x") { put("type", "integer") }
                    putJsonObject("start_y") { put("type", "integer") }
                    putJsonObject("end_x") { put("type", "integer") }
                    putJsonObject("end_y") { put("type", "integer") }
                    putJsonObject("duration_ms") {
                        put("type", "integer")
                        put("description", "Swipe duration in milliseconds (120-2000, default: 320).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "scroll_to",
            category = ToolCategory.ACTION,
            description = "Scrolls deterministically (up to 5 swipes) until a UI node matching query enters the visible viewport. Prefer over manual swipe loops; returns recovery metadata on miss.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"query": "About phone", "direction": "down", "max_attempts": 5}""",
            inputSchema = schema(
                required = listOf("query"),
                properties = buildJsonObject {
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "Case-insensitive substring matching text, contentDescription, resource ID, or class name.")
                    }
                    putJsonObject("match_by") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("any"))
                            add(JsonPrimitive("text"))
                            add(JsonPrimitive("id"))
                            add(JsonPrimitive("desc"))
                            add(JsonPrimitive("class"))
                        })
                        put("description", "Field to match against (default: any).")
                    }
                    putJsonObject("direction") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("down"))
                            add(JsonPrimitive("up"))
                        })
                        put("description", "Scroll direction through content: 'down' (swipes finger up) or 'up' (swipes finger down). Default: down.")
                    }
                    putJsonObject("max_attempts") {
                        put("type", "integer")
                        put("description", "Maximum scroll swipes to perform before giving up (1-5, default: 5).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "input_text",
            category = ToolCategory.ACTION,
            description = "Enters text into a focused or target node_id via ACTION_SET_TEXT with automatic clipboard paste fallback for WebViews. Prefer clear_and_type when replacing text and submitting.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = true,
            isMutating = true,
            isPrivacySensitive = true,
            sampleArgsJson = """{"text": "Hello from DroidMCP", "clear_existing": false}""",
            inputSchema = schema(
                required = listOf("text"),
                properties = buildJsonObject {
                    putJsonObject("text") {
                        put("type", "string")
                        put("description", "Text string to type into the target field.")
                    }
                    putJsonObject("node_id") {
                        put("type", "string")
                        put("description", "Optional node_id to focus before entering text.")
                    }
                    putJsonObject("clear_existing") {
                        put("type", "boolean")
                        put("description", "Whether to clear existing text first (default: false).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "press_key",
            category = ToolCategory.ACTION,
            description = "Triggers global Android navigation/system actions (back, home, recents, notifications, quick_settings, power_dialog, lock_screen, enter). Use 'back' once to dismiss an occluding soft keyboard.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"key": "home"}""",
            inputSchema = schema(
                required = listOf("key"),
                properties = buildJsonObject {
                    putJsonObject("key") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("back"))
                            add(JsonPrimitive("home"))
                            add(JsonPrimitive("recents"))
                            add(JsonPrimitive("notifications"))
                            add(JsonPrimitive("quick_settings"))
                            add(JsonPrimitive("power_dialog"))
                            add(JsonPrimitive("lock_screen"))
                            add(JsonPrimitive("enter"))
                        })
                        put("description", "Global Android key or action to invoke.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "batch_actions",
            category = ToolCategory.ACTION,
            description = "Executes 1-10 ordered MCP tool calls in one round-trip with unified HITL approval and live mid-batch Privacy Shield checks. Use for predictable chains like launch -> wait_for_idle -> click_node -> clear_and_type.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"stop_on_error": true, "steps": [{"tool": "get_current_activity", "arguments": {}}, {"tool": "wait_for_idle", "arguments": {"stable_ms": 300}}]}""",
            inputSchema = schema(
                required = listOf("steps"),
                properties = buildJsonObject {
                    putJsonObject("steps") {
                        put("type", "array")
                        put("description", "Ordered list of 1-10 tool invocations: [{\"tool\": \"click_node\", \"arguments\": {\"text\": \"Search\"}}]. Nested batch_actions is disallowed.")
                        putJsonObject("items") {
                            put("type", "object")
                            put("required", buildJsonArray { add(JsonPrimitive("tool")) })
                            putJsonObject("properties") {
                                putJsonObject("tool") {
                                    put("type", "string")
                                    put("description", "Name of the MCP tool to invoke (nested batch_actions is disallowed).")
                                }
                                putJsonObject("arguments") {
                                    put("type", "object")
                                    put("description", "JSON arguments object matching the target tool's parameters.")
                                }
                            }
                        }
                    }
                    putJsonObject("stop_on_error") {
                        put("type", "boolean")
                        put("description", "Halt remaining steps if a step returns an error (default: true).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "run_steps",
            category = ToolCategory.ACTION,
            description = "Executes 1-12 sequential UI/system steps in a single round-trip with structured per-step status, latency, unified HITL, and mid-batch Privacy Shield checks.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"stop_on_error": true, "steps": [{"tool": "get_current_activity", "arguments": {}}, {"tool": "wait_for_ui", "arguments": {"wait_until_idle": true}}]}""",
            inputSchema = schema(
                required = listOf("steps"),
                properties = buildJsonObject {
                    putJsonObject("steps") {
                        put("type", "array")
                        put("description", "Ordered list of 1-12 tool invocations.")
                        putJsonObject("items") {
                            put("type", "object")
                            put("required", buildJsonArray { add(JsonPrimitive("tool")) })
                            putJsonObject("properties") {
                                putJsonObject("tool") {
                                    put("type", "string")
                                    put("description", "MCP tool name to execute.")
                                }
                                putJsonObject("arguments") {
                                    put("type", "object")
                                    put("description", "JSON arguments object for the step.")
                                }
                            }
                        }
                    }
                    putJsonObject("stop_on_error") {
                        put("type", "boolean")
                        put("description", "Stop immediately if any step fails (default: true).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "run_macro",
            category = ToolCategory.ACTION,
            description = "Replays a saved user-recorded UI macro by name (call list_macros first to discover available macros).",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"name": "Morning Check"}""",
            inputSchema = schema(
                required = listOf("name"),
                properties = buildJsonObject {
                    putJsonObject("name") {
                        put("type", "string")
                        put("description", "Exact name of the saved macro to replay.")
                    }
                    putJsonObject("stop_on_error") {
                        put("type", "boolean")
                        put("description", "Stop macro playback if a step fails (default: true).")
                    }
                }
            )
        ),

        // ==================== SYSTEM ====================
        McpToolSpec(
            name = "launch_app",
            category = ToolCategory.SYSTEM,
            description = "Launches an installed Android app directly by package name. Always prefer over hunting home screens; call list_installed_apps first if unsure of the package name.",
            requiredPermission = "Query Packages",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"package_name": "com.android.settings"}""",
            inputSchema = schema(
                required = listOf("package_name"),
                properties = buildJsonObject {
                    putJsonObject("package_name") {
                        put("type", "string")
                        put("description", "Exact Android package name (e.g. com.android.settings).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "open_url",
            category = ToolCategory.SYSTEM,
            description = "Opens an http:// or https:// URL in the default browser or matching app deep-link handler. Prefer over manually typing URLs into a browser.",
            requiredPermission = "Standard Intent",
            defaultEnabled = true,
            defaultRequiresHitl = true,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"url": "https://modelcontextprotocol.io"}""",
            inputSchema = schema(
                required = listOf("url"),
                properties = buildJsonObject {
                    putJsonObject("url") {
                        put("type", "string")
                        put("description", "Valid http:// or https:// URL to open.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "open_system_settings",
            category = ToolCategory.SYSTEM,
            description = "Deep-links directly to an Android Settings panel (wifi, bluetooth, battery, accessibility, display, sound, location, notifications, app_details, main) across all OEMs without scrolling Settings menus.",
            requiredPermission = "Standard Intent",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"panel": "wifi"}""",
            inputSchema = schema(
                required = listOf("panel"),
                properties = buildJsonObject {
                    putJsonObject("panel") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("main"))
                            add(JsonPrimitive("wifi"))
                            add(JsonPrimitive("bluetooth"))
                            add(JsonPrimitive("battery"))
                            add(JsonPrimitive("accessibility"))
                            add(JsonPrimitive("display"))
                            add(JsonPrimitive("sound"))
                            add(JsonPrimitive("location"))
                            add(JsonPrimitive("notifications"))
                            add(JsonPrimitive("app_details"))
                        })
                        put("description", "System settings panel to open.")
                    }
                    putJsonObject("package_name") {
                        put("type", "string")
                        put("description", "Optional target app package for 'app_details' or 'notifications' panels.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "open_panel",
            category = ToolCategory.SYSTEM,
            description = "Expands the Android Notifications shade or Quick Settings panel reliably without fragile top-edge swipes.",
            requiredPermission = "Accessibility",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"panel": "quick_settings"}""",
            inputSchema = schema(
                required = listOf("panel"),
                properties = buildJsonObject {
                    putJsonObject("panel") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("notifications"))
                            add(JsonPrimitive("quick_settings"))
                        })
                        put("description", "System shade to expand: 'notifications' or 'quick_settings'.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "media_control",
            category = ToolCategory.SYSTEM,
            description = "Controls active media playback globally (play_pause, play, pause, next, previous, stop) without opening the music/video app.",
            requiredPermission = "None",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"action": "play_pause"}""",
            inputSchema = schema(
                required = listOf("action"),
                properties = buildJsonObject {
                    putJsonObject("action") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("play_pause"))
                            add(JsonPrimitive("play"))
                            add(JsonPrimitive("pause"))
                            add(JsonPrimitive("next"))
                            add(JsonPrimitive("previous"))
                            add(JsonPrimitive("stop"))
                        })
                        put("description", "Global media transport command.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "set_volume",
            category = ToolCategory.SYSTEM,
            description = "Sets volume percentage (0-100) or mute state for media, ring, alarm, notification, or voice audio streams in one call.",
            requiredPermission = "None",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"stream": "media", "level_percent": 50}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("stream") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("media"))
                            add(JsonPrimitive("ring"))
                            add(JsonPrimitive("alarm"))
                            add(JsonPrimitive("notification"))
                            add(JsonPrimitive("voice"))
                        })
                        put("description", "Audio stream to adjust (default: media).")
                    }
                    putJsonObject("level_percent") {
                        put("type", "integer")
                        put("description", "Target volume level from 0 to 100.")
                    }
                    putJsonObject("direction") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("up"))
                            add(JsonPrimitive("down"))
                        })
                        put("description", "Optional relative volume step ('up' or 'down').")
                    }
                    putJsonObject("mute") {
                        put("type", "boolean")
                        put("description", "Optional mute (true) or unmute (false) flag.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "toggle_flashlight",
            category = ToolCategory.SYSTEM,
            description = "Turns the rear camera LED torch on or off directly without opening Quick Settings or requesting camera capture.",
            requiredPermission = "None",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"enabled": true}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("enabled") {
                        put("type", "boolean")
                        put("description", "Set true to turn torch on, false to turn off; omit to toggle.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "set_brightness",
            category = ToolCategory.SYSTEM,
            description = "Adjusts display brightness (0-100%) or adaptive auto-brightness when Modify System Settings is granted; returns a clear settings hint if not yet granted.",
            requiredPermission = "Modify Settings",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"level_percent": 65}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("level_percent") {
                        put("type", "integer")
                        put("description", "Manual display brightness percentage (0-100).")
                    }
                    putJsonObject("auto") {
                        put("type", "boolean")
                        put("description", "Enable (true) or disable (false) adaptive brightness.")
                    }
                    putJsonObject("open_settings_if_denied") {
                        put("type", "boolean")
                        put("description", "Open Android Modify System Settings page if permission is missing (default: false).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "wake_screen",
            category = ToolCategory.SYSTEM,
            description = "Briefly wakes the device display and keeps it awake for keep_awake_sec (1-60s). Note: does not bypass PIN/biometric lock screens.",
            requiredPermission = "Wake Lock",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"keep_awake_sec": 8}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("keep_awake_sec") {
                        put("type", "integer")
                        put("description", "Duration in seconds to keep the display awake (1-60, default: 5).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "get_device_state",
            category = ToolCategory.SYSTEM,
            description = "Returns battery percentage, charging state, Wi-Fi/cellular status, screen awake/locked state, foreground app package, display metrics, and OS info.",
            requiredPermission = "None",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = "{}",
            inputSchema = schema(properties = buildJsonObject {})
        ),
        McpToolSpec(
            name = "read_notifications",
            category = ToolCategory.SYSTEM,
            description = "Reads active status-bar notifications (including key, package, title, text, isClearable, and canReply) without pulling down the shade.",
            requiredPermission = "Notification Access",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = """{"limit": 15}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("limit") {
                        put("type", "integer")
                        put("description", "Max notifications to return (1-100, default: 25).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "dismiss_notification",
            category = ToolCategory.SYSTEM,
            description = "Dismisses a clearable notification by key, all clearable notifications for a package_name, or all_clearable notifications.",
            requiredPermission = "Notification Access",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"package_name": "com.example.app"}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("key") {
                        put("type", "string")
                        put("description", "Exact notification key returned by read_notifications.")
                    }
                    putJsonObject("package_name") {
                        put("type", "string")
                        put("description", "Clear all clearable notifications posted by this package.")
                    }
                    putJsonObject("all_clearable") {
                        put("type", "boolean")
                        put("description", "Set true to clear all clearable notifications.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "reply_notification",
            category = ToolCategory.SYSTEM,
            description = "Sends an inline reply directly to a messaging notification (where canReply=true from read_notifications) using Android RemoteInput. Always confirm message content with the user.",
            requiredPermission = "Notification Access",
            defaultEnabled = true,
            defaultRequiresHitl = true,
            isMutating = true,
            isPrivacySensitive = true,
            sampleArgsJson = """{"key": "0|com.example|1|null|1000", "text": "On my way!"}""",
            inputSchema = schema(
                required = listOf("key", "text"),
                properties = buildJsonObject {
                    putJsonObject("key") {
                        put("type", "string")
                        put("description", "Exact notification key from read_notifications where canReply=true.")
                    }
                    putJsonObject("text") {
                        put("type", "string")
                        put("description", "Reply message text to send.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "set_alarm_or_timer",
            category = ToolCategory.SYSTEM,
            description = "Creates an Android alarm (hour + minute) or countdown timer (duration_sec) via standard AlarmClock intents across any OEM clock app.",
            requiredPermission = "Set Alarm",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"type": "timer", "duration_sec": 300, "label": "Tea"}""",
            inputSchema = schema(
                required = listOf("type"),
                properties = buildJsonObject {
                    putJsonObject("type") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("alarm"))
                            add(JsonPrimitive("timer"))
                        })
                        put("description", "Either 'alarm' or 'timer'.")
                    }
                    putJsonObject("hour") {
                        put("type", "integer")
                        put("description", "24-hour alarm hour (0-23, required for type='alarm').")
                    }
                    putJsonObject("minute") {
                        put("type", "integer")
                        put("description", "Alarm minute (0-59, required for type='alarm').")
                    }
                    putJsonObject("duration_sec") {
                        put("type", "integer")
                        put("description", "Countdown length in seconds (1-86400, required for type='timer').")
                    }
                    putJsonObject("label") {
                        put("type", "string")
                        put("description", "Optional alarm or timer label.")
                    }
                    putJsonObject("skip_ui") {
                        put("type", "boolean")
                        put("description", "Ask Clock app to schedule silently without opening UI when supported (default: true).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "share_content",
            category = ToolCategory.SYSTEM,
            description = "Opens the Android share sheet (or targets a specific package) with plain text and optional subject. HITL-gated by default because it shares data with external apps.",
            requiredPermission = "Standard Intent",
            defaultEnabled = true,
            defaultRequiresHitl = true,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"text": "Shared via DroidMCP", "subject": "Quick note"}""",
            inputSchema = schema(
                required = listOf("text"),
                properties = buildJsonObject {
                    putJsonObject("text") {
                        put("type", "string")
                        put("description", "Plain text body to share.")
                    }
                    putJsonObject("subject") {
                        put("type", "string")
                        put("description", "Optional share subject line.")
                    }
                    putJsonObject("target_package") {
                        put("type", "string")
                        put("description", "Optional target app package name to bypass the chooser.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "haptic_feedback",
            category = ToolCategory.SYSTEM,
            description = "Triggers a crisp subtle device vibration cue (tick, confirm, double, heavy) to signal task completion or attention.",
            requiredPermission = "Vibrate",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = """{"pattern": "confirm"}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("pattern") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("tick"))
                            add(JsonPrimitive("confirm"))
                            add(JsonPrimitive("double"))
                            add(JsonPrimitive("heavy"))
                        })
                        put("description", "Predefined haptic tactile pattern (default: tick).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "show_toast",
            category = ToolCategory.SYSTEM,
            description = "Displays a brief non-blocking Android toast notification on screen (useful for notifying the user of progress or completion).",
            requiredPermission = "None",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = """{"message": "Task complete", "long_duration": false}""",
            inputSchema = schema(
                required = listOf("message"),
                properties = buildJsonObject {
                    putJsonObject("message") {
                        put("type", "string")
                        put("description", "Short status message (max 200 chars).")
                    }
                    putJsonObject("long_duration") {
                        put("type", "boolean")
                        put("description", "Use Toast.LENGTH_LONG instead of LENGTH_SHORT (default: false).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "clipboard_io",
            category = ToolCategory.SYSTEM,
            description = "Reads or writes plain text on the Android system clipboard.",
            requiredPermission = "Clipboard",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = """{"action": "read"}""",
            inputSchema = schema(
                required = listOf("action"),
                properties = buildJsonObject {
                    putJsonObject("action") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("read"))
                            add(JsonPrimitive("write"))
                        })
                        put("description", "Either 'read' or 'write'.")
                    }
                    putJsonObject("text") {
                        put("type", "string")
                        put("description", "Text to copy to clipboard when action is 'write'.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "list_installed_apps",
            category = ToolCategory.SYSTEM,
            description = "Lists launchable installed applications with exact package names and labels. Use with a query filter before calling launch_app.",
            requiredPermission = "Query Packages",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = """{"include_system": false, "query": ""}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("include_system") {
                        put("type", "boolean")
                        put("description", "Include pre-installed system apps (default: false).")
                    }
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "Optional filter substring matching app label or package name.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "open_uri",
            category = ToolCategory.SYSTEM,
            description = "Safely opens an allowlisted URI/deep-link (https, http, mailto, tel, geo, sms, market, android-app) or safe system intent action without manually tapping through UIs.",
            requiredPermission = "Standard Intent",
            defaultEnabled = true,
            defaultRequiresHitl = true,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"uri": "geo:0,0?q=coffee+near+me"}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("uri") {
                        put("type", "string")
                        put("description", "URI with an allowlisted scheme (https, http, mailto, tel, geo, sms, smsto, market, android-app).")
                    }
                    putJsonObject("action") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("ACTION_VIEW"))
                            add(JsonPrimitive("ACTION_DIAL"))
                            add(JsonPrimitive("ACTION_SENDTO"))
                            add(JsonPrimitive("ACTION_SETTINGS"))
                            add(JsonPrimitive("ACTION_WIFI_SETTINGS"))
                            add(JsonPrimitive("ACTION_BLUETOOTH_SETTINGS"))
                        })
                        put("description", "Optional allowlisted Android intent action (default: ACTION_VIEW).")
                    }
                    putJsonObject("package_name") {
                        put("type", "string")
                        put("description", "Optional target app package to handle the URI.")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "list_macros",
            category = ToolCategory.SYSTEM,
            description = "Lists all saved Teach-by-Example recorded macros with their names, descriptions, and step counts.",
            requiredPermission = "None",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = "{}",
            inputSchema = schema(properties = buildJsonObject {})
        ),
        McpToolSpec(
            name = "get_latest_media_info",
            category = ToolCategory.SYSTEM,
            description = "Reads recent file/media metadata (name, MIME type, size, modified time) from Android Scoped Storage (Downloads/Images) without requesting broad storage permissions.",
            requiredPermission = "None",
            defaultEnabled = true,
            defaultRequiresHitl = false,
            isMutating = false,
            isPrivacySensitive = false,
            sampleArgsJson = """{"collection": "downloads", "limit": 10}""",
            inputSchema = schema(
                properties = buildJsonObject {
                    putJsonObject("collection") {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("downloads"))
                            add(JsonPrimitive("images"))
                            add(JsonPrimitive("all"))
                        })
                        put("description", "Scoped Storage collection to inspect (default: downloads).")
                    }
                    putJsonObject("limit") {
                        put("type", "integer")
                        put("description", "Maximum number of recent items to return (1-30, default: 10).")
                    }
                }
            )
        ),
        McpToolSpec(
            name = "save_file_to_downloads",
            category = ToolCategory.SYSTEM,
            description = "Saves a UTF-8 text or base64-encoded file (up to 5 MB) into Downloads/DroidMCP via Android Scoped Storage MediaStore with zero storage permissions.",
            requiredPermission = "None",
            defaultEnabled = true,
            defaultRequiresHitl = true,
            isMutating = true,
            isPrivacySensitive = false,
            sampleArgsJson = """{"filename": "summary.txt", "content": "Meeting notes..."}""",
            inputSchema = schema(
                required = listOf("filename", "content"),
                properties = buildJsonObject {
                    putJsonObject("filename") {
                        put("type", "string")
                        put("description", "Safe filename without path separators (e.g. report.md, data.json).")
                    }
                    putJsonObject("content") {
                        put("type", "string")
                        put("description", "UTF-8 text content or Base64 string when is_base64=true.")
                    }
                    putJsonObject("mime_type") {
                        put("type", "string")
                        put("description", "Optional MIME type (auto-detected from extension if omitted).")
                    }
                    putJsonObject("is_base64") {
                        put("type", "boolean")
                        put("description", "Set true if content is Base64-encoded binary data (default: false).")
                    }
                }
            )
        )
    )

    private val byName: Map<String, McpToolSpec> = allTools.associateBy { it.name }

    fun find(name: String): McpToolSpec? = byName[name]

    private fun schema(
        properties: JsonObject,
        required: List<String> = emptyList()
    ): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", properties)
        if (required.isNotEmpty()) {
            put("required", buildJsonArray {
                required.forEach { add(JsonPrimitive(it)) }
            })
        }
    }
}
