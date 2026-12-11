package com.droidmcp.agent.accessibility

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.serialization.Serializable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class NodeBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val centerX: Int = (left + right) / 2,
    val centerY: Int = (top + bottom) / 2
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)

    companion object {
        fun of(left: Int, top: Int, right: Int, bottom: Int): NodeBounds = NodeBounds(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            centerX = (left + right) / 2,
            centerY = (top + bottom) / 2
        )
    }
}

data class RawUiNode(
    val className: String = "",
    val text: String? = null,
    val contentDescription: String? = null,
    val viewIdResourceName: String? = null,
    val bounds: NodeBounds = NodeBounds.of(0, 0, 0, 0),
    val clickable: Boolean = false,
    val scrollable: Boolean = false,
    val editable: Boolean = false,
    val checked: Boolean = false,
    val focused: Boolean = false,
    val password: Boolean = false,
    val visibleToUser: Boolean = true,
    val children: List<RawUiNode> = emptyList()
)

@Serializable
data class SerializedUiNode(
    val node_id: String,
    val className: String,
    val text: String? = null,
    val contentDescription: String? = null,
    val viewIdResourceName: String? = null,
    val bounds: NodeBounds,
    val clickable: Boolean = false,
    val scrollable: Boolean = false,
    val editable: Boolean = false,
    val checked: Boolean = false,
    val focused: Boolean = false,
    val password: Boolean = false,
    val children: List<SerializedUiNode> = emptyList()
)

@Serializable
data class AccessibilityTreePayload(
    val foregroundPackage: String?,
    val totalNodes: Int,
    val interactiveOnly: Boolean,
    val roots: List<SerializedUiNode>
)

class AccessibilityTreeCache(
    private val ttlMs: Long = DEFAULT_TTL_MS
) {
    private data class Snapshot(
        val capturedAtMs: Long,
        val eventVersion: Long,
        val maxDepth: Int,
        val roots: List<RawUiNode>
    )

    @Volatile
    private var cached: Snapshot? = null

    fun getOrCapture(
        maxDepth: Int,
        eventVersion: Long,
        forceRefresh: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        capture: () -> List<RawUiNode>
    ): Pair<List<RawUiNode>, Boolean> {
        val current = cached
        if (!forceRefresh &&
            current != null &&
            current.eventVersion == eventVersion &&
            current.maxDepth >= maxDepth &&
            (nowMs - current.capturedAtMs) in 0L..ttlMs
        ) {
            return current.roots to true
        }
        val fresh = capture()
        cached = Snapshot(
            capturedAtMs = nowMs,
            eventVersion = eventVersion,
            maxDepth = maxDepth,
            roots = fresh
        )
        return fresh to false
    }

    fun invalidate() {
        cached = null
    }

    companion object {
        const val DEFAULT_TTL_MS = 250L
    }
}

@Singleton
class AccessibilityTreeSerializer @Inject constructor() {

    private val boundsCache = ConcurrentHashMap<String, NodeBounds>()
    private val nodeMetaCache = ConcurrentHashMap<String, SerializedUiNode>()
    private val rawTreeCache = AccessibilityTreeCache()

    fun resolveBounds(nodeId: String): NodeBounds? = boundsCache[nodeId]

    fun resolveNodeMeta(nodeId: String): SerializedUiNode? = nodeMetaCache[nodeId]

    fun invalidateTreeCache() {
        rawTreeCache.invalidate()
    }

    fun getOrCaptureRawRoots(
        maxDepth: Int,
        eventVersion: Long,
        forceRefresh: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        capture: () -> List<RawUiNode>
    ): Pair<List<RawUiNode>, Boolean> = rawTreeCache.getOrCapture(
        maxDepth = maxDepth,
        eventVersion = eventVersion,
        forceRefresh = forceRefresh,
        nowMs = nowMs,
        capture = capture
    )

    fun clearSessionCache() {
        boundsCache.clear()
        nodeMetaCache.clear()
        rawTreeCache.invalidate()
    }

    fun fromAccessibilityNodes(
        roots: List<AccessibilityNodeInfo>,
        maxDepth: Int = 20
    ): List<RawUiNode> {
        return roots.mapNotNull { root ->
            convertNode(root, depth = 0, maxDepth = maxDepth.coerceIn(1, 50))
        }
    }

    private fun convertNode(
        node: AccessibilityNodeInfo?,
        depth: Int,
        maxDepth: Int
    ): RawUiNode? {
        if (node == null || depth > maxDepth) return null
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val children = mutableListOf<RawUiNode>()
        if (depth < maxDepth) {
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                convertNode(child, depth + 1, maxDepth)?.let { children.add(it) }
            }
        }
        val isPassword = node.isPassword
        val rawText = node.text?.toString()?.takeIf { it.isNotBlank() }
        @Suppress("DEPRECATION")
        val isNodeChecked = node.isChecked
        return RawUiNode(
            className = node.className?.toString().orEmpty(),
            text = if (isPassword && rawText != null) "••••••••" else rawText,
            contentDescription = node.contentDescription?.toString()?.takeIf { it.isNotBlank() },
            viewIdResourceName = node.viewIdResourceName?.takeIf { it.isNotBlank() },
            bounds = NodeBounds.of(rect.left, rect.top, rect.right, rect.bottom),
            clickable = node.isClickable,
            scrollable = node.isScrollable,
            editable = node.isEditable,
            checked = isNodeChecked,
            focused = node.isFocused,
            password = isPassword,
            visibleToUser = node.isVisibleToUser,
            children = children
        )
    }

    fun serialize(
        rawRoots: List<RawUiNode>,
        foregroundPackage: String? = null,
        interactiveOnly: Boolean = true,
        maxDepth: Int = 20
    ): AccessibilityTreePayload {
        boundsCache.clear()
        nodeMetaCache.clear()
        val counter = AtomicInteger(0)
        val serializedRoots = rawRoots.flatMap { root ->
            serializeNode(
                node = root,
                depth = 0,
                maxDepth = maxDepth.coerceIn(1, 50),
                interactiveOnly = interactiveOnly,
                counter = counter
            )
        }
        return AccessibilityTreePayload(
            foregroundPackage = foregroundPackage,
            totalNodes = counter.get(),
            interactiveOnly = interactiveOnly,
            roots = serializedRoots
        )
    }

    private fun serializeNode(
        node: RawUiNode,
        depth: Int,
        maxDepth: Int,
        interactiveOnly: Boolean,
        counter: AtomicInteger
    ): List<SerializedUiNode> {
        if (!node.visibleToUser || depth > maxDepth) return emptyList()

        val hasAction = node.clickable || node.scrollable || node.editable || node.checked || node.focused
        val hasContent = !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank()
        val hasNonZeroBounds = node.bounds.width > 0 && node.bounds.height > 0

        if (interactiveOnly && !hasAction && !hasContent) {
            // Prune purely structural layout wrappers and promote meaningful descendants.
            return node.children.flatMap { child ->
                serializeNode(child, depth + 1, maxDepth, interactiveOnly, counter)
            }
        }

        if (interactiveOnly && !hasNonZeroBounds && node.children.isEmpty()) {
            return emptyList()
        }

        val assignedId = "n_${counter.getAndIncrement()}"
        val serializedChildren = if (depth < maxDepth) {
            node.children.flatMap { child ->
                serializeNode(child, depth + 1, maxDepth, interactiveOnly, counter)
            }
        } else {
            emptyList()
        }

        val serialized = SerializedUiNode(
            node_id = assignedId,
            className = shortenClassName(node.className),
            text = node.text,
            contentDescription = node.contentDescription,
            viewIdResourceName = node.viewIdResourceName,
            bounds = node.bounds,
            clickable = node.clickable,
            scrollable = node.scrollable,
            editable = node.editable,
            checked = node.checked,
            focused = node.focused,
            password = node.password,
            children = serializedChildren
        )
        boundsCache[assignedId] = node.bounds
        nodeMetaCache[assignedId] = serialized
        return listOf(serialized)
    }

    fun findMatchingNodes(
        payload: AccessibilityTreePayload,
        query: String,
        matchBy: String = "any"
    ): List<SerializedUiNode> {
        val needle = query.trim().lowercase()
        if (needle.isBlank()) return emptyList()
        val matches = mutableListOf<SerializedUiNode>()
        fun walk(node: SerializedUiNode) {
            if (matchesNode(node, needle, matchBy)) {
                matches.add(node.copy(children = emptyList()))
            }
            node.children.forEach { walk(it) }
        }
        payload.roots.forEach { walk(it) }
        return matches
    }

    /**
     * Resolves a semantic match (by text, desc, id, class, or any) and automatically walks up
     * to the nearest clickable ancestor with non-zero bounds so `click_node` succeeds even when
     * the label sits inside a clickable row/card container.
     *
     * Returns `(matchedNode, tapTargetNode)` where `tapTargetNode` is either the matched node
     * itself (if clickable or no clickable ancestor exists) or its nearest clickable ancestor.
     */
    fun findClickableTarget(
        payload: AccessibilityTreePayload,
        query: String,
        matchBy: String = "any",
        index: Int = 0
    ): Pair<SerializedUiNode, SerializedUiNode>? {
        val needle = query.trim().lowercase()
        if (needle.isBlank()) return null
        val candidates = mutableListOf<Pair<SerializedUiNode, SerializedUiNode>>()

        fun walk(node: SerializedUiNode, nearestClickableAncestor: SerializedUiNode?) {
            val hasValidBounds = node.bounds.width > 0 && node.bounds.height > 0
            val nextClickable = if (node.clickable && hasValidBounds) node else nearestClickableAncestor
            if (matchesNode(node, needle, matchBy)) {
                val target = when {
                    node.clickable && hasValidBounds -> node
                    nearestClickableAncestor != null -> nearestClickableAncestor
                    hasValidBounds -> node
                    else -> null
                }
                if (target != null) {
                    candidates.add(node.copy(children = emptyList()) to target.copy(children = emptyList()))
                }
            }
            node.children.forEach { walk(it, nextClickable) }
        }

        payload.roots.forEach { walk(it, null) }
        if (candidates.isEmpty()) return null
        val safeIdx = index.coerceIn(0, candidates.lastIndex)
        return candidates[safeIdx]
    }

    /**
     * Produces a clean, deduplicated, reading-order digest of visible screen text to keep
     * LLM perception prompts ultra-low-token.
     */
    fun extractScreenTextLines(
        payload: AccessibilityTreePayload,
        maxLines: Int = 120
    ): List<String> {
        val limit = maxLines.coerceIn(1, 300)
        val seen = LinkedHashSet<String>()
        fun walk(node: SerializedUiNode) {
            if (seen.size >= limit) return
            val label = node.text?.trim()?.takeIf { it.isNotBlank() }
                ?: node.contentDescription?.trim()?.takeIf { it.isNotBlank() }
            if (label != null) {
                val normalized = label.replace(Regex("\\s+"), " ").take(240)
                if (normalized.isNotBlank()) {
                    seen.add(normalized)
                }
            }
            for (child in node.children) {
                if (seen.size >= limit) break
                walk(child)
            }
        }
        payload.roots.forEach { walk(it) }
        return seen.toList()
    }

    /**
     * Collects up to [limit] visible labeled clickable nodes on the active screen for actionable
     * failure recovery payloads when a target lookup misses.
     */
    fun collectNearbyClickableNodes(
        payload: AccessibilityTreePayload,
        limit: Int = 8
    ): List<SerializedUiNode> {
        val cap = limit.coerceIn(1, 20)
        val result = mutableListOf<SerializedUiNode>()
        val seenLabels = HashSet<String>()

        fun firstDescendantLabel(node: SerializedUiNode): String? {
            node.text?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
            node.contentDescription?.trim()?.takeIf { it.isNotBlank() }?.let { return it }
            for (child in node.children) {
                firstDescendantLabel(child)?.let { return it }
            }
            return null
        }

        fun walk(node: SerializedUiNode) {
            if (result.size >= cap) return
            val hasBounds = node.bounds.width > 0 && node.bounds.height > 0
            if (node.clickable && hasBounds) {
                val label = firstDescendantLabel(node)
                if (!label.isNullOrBlank() && seenLabels.add(label.lowercase())) {
                    result.add(
                        node.copy(
                            text = node.text ?: label,
                            children = emptyList()
                        )
                    )
                }
            }
            for (child in node.children) {
                if (result.size >= cap) break
                walk(child)
            }
        }
        payload.roots.forEach { walk(it) }
        return result
    }

    private fun matchesNode(node: SerializedUiNode, needle: String, matchBy: String): Boolean {
        return when (matchBy.lowercase()) {
            "text" -> node.text?.lowercase()?.contains(needle) == true
            "id" -> node.viewIdResourceName?.lowercase()?.contains(needle) == true
            "desc", "description" -> node.contentDescription?.lowercase()?.contains(needle) == true
            "class" -> node.className.lowercase().contains(needle)
            else -> node.text?.lowercase()?.contains(needle) == true ||
                node.contentDescription?.lowercase()?.contains(needle) == true ||
                node.viewIdResourceName?.lowercase()?.contains(needle) == true ||
                node.className.lowercase().contains(needle)
        }
    }

    companion object {
        fun shortenClassName(fullName: String): String {
            if (fullName.isBlank()) return "View"
            val lastDot = fullName.lastIndexOf('.')
            return if (lastDot >= 0 && lastDot < fullName.length - 1) {
                fullName.substring(lastDot + 1)
            } else {
                fullName
            }
        }
    }
}
