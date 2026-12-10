package com.droidmcp.agent

import com.droidmcp.agent.accessibility.AccessibilityTreeSerializer
import com.droidmcp.agent.accessibility.NodeBounds
import com.droidmcp.agent.accessibility.RawUiNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityTreeSerializerTest {

    @Test
    fun interactiveOnlyPrunesNonInteractiveWrappersAndAssignsDeterministicIds() {
        val serializer = AccessibilityTreeSerializer()
        val rawTree = listOf(
            RawUiNode(
                className = "android.widget.FrameLayout",
                bounds = NodeBounds.of(0, 0, 1080, 2400),
                children = listOf(
                    RawUiNode(
                        className = "android.widget.LinearLayout",
                        bounds = NodeBounds.of(0, 100, 1080, 600),
                        children = listOf(
                            RawUiNode(
                                className = "android.widget.Button",
                                text = "Search",
                                viewIdResourceName = "com.demo:id/btn_search",
                                bounds = NodeBounds.of(100, 200, 300, 280),
                                clickable = true
                            ),
                            RawUiNode(
                                className = "android.widget.EditText",
                                contentDescription = "Query input",
                                bounds = NodeBounds.of(100, 320, 980, 420),
                                editable = true,
                                focused = true
                            ),
                            // Invisible node must be skipped entirely
                            RawUiNode(
                                className = "android.widget.Button",
                                text = "Hidden",
                                bounds = NodeBounds.of(0, 0, 50, 50),
                                clickable = true,
                                visibleToUser = false
                            )
                        )
                    )
                )
            )
        )

        val payload = serializer.serialize(
            rawRoots = rawTree,
            foregroundPackage = "com.demo",
            interactiveOnly = true
        )

        // FrameLayout & LinearLayout wrappers are pruned; only Button (n_0) and EditText (n_1) remain
        assertEquals(2, payload.totalNodes)
        assertEquals(2, payload.roots.size)

        val searchBtn = payload.roots[0]
        assertEquals("n_0", searchBtn.node_id)
        assertEquals("Button", searchBtn.className)
        assertEquals("Search", searchBtn.text)
        assertEquals(200, searchBtn.bounds.centerX)
        assertEquals(240, searchBtn.bounds.centerY)

        val editBox = payload.roots[1]
        assertEquals("n_1", editBox.node_id)
        assertEquals("EditText", editBox.className)
        assertEquals(540, editBox.bounds.centerX)
        assertEquals(370, editBox.bounds.centerY)

        // Deterministic coordinate lookup cache
        val resolved = serializer.resolveBounds("n_0")
        assertNotNull(resolved)
        assertEquals(200, resolved!!.centerX)
        assertEquals(240, resolved.centerY)
        assertNull(serializer.resolveBounds("n_99"))
    }

    @Test
    fun findMatchingNodesMatchesByTextIdAndDescription() {
        val serializer = AccessibilityTreeSerializer()
        val rawTree = listOf(
            RawUiNode(
                className = "android.widget.LinearLayout",
                bounds = NodeBounds.of(0, 0, 1080, 1920),
                children = listOf(
                    RawUiNode(
                        className = "android.widget.TextView",
                        text = "Confirm Order",
                        viewIdResourceName = "com.shop:id/confirm_btn",
                        bounds = NodeBounds.of(50, 1700, 1030, 1820),
                        clickable = true
                    ),
                    RawUiNode(
                        className = "android.widget.ImageButton",
                        contentDescription = "Navigate back",
                        bounds = NodeBounds.of(0, 40, 120, 160),
                        clickable = true
                    )
                )
            )
        )

        val tree = serializer.serialize(rawTree, interactiveOnly = false)
        assertEquals(3, tree.totalNodes)

        val byText = serializer.findMatchingNodes(tree, "confirm", "text")
        assertEquals(1, byText.size)
        assertEquals("Confirm Order", byText[0].text)

        val byId = serializer.findMatchingNodes(tree, "confirm_btn", "id")
        assertEquals(1, byId.size)

        val byDesc = serializer.findMatchingNodes(tree, "navigate", "desc")
        assertEquals(1, byDesc.size)
        assertTrue(byDesc[0].className == "ImageButton")
    }
}
