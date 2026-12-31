package com.zenith.assistant

import com.zenith.assistant.automation.HorizontalAlignment
import com.zenith.assistant.automation.LocalPerceptionEngine
import com.zenith.assistant.automation.PerceivedNodeKind
import com.zenith.assistant.automation.PerceptionWindowKind
import com.zenith.assistant.automation.RawNodeSnapshot
import com.zenith.assistant.automation.RawWindowSnapshot
import com.zenith.assistant.automation.ReactionOwner
import com.zenith.assistant.automation.ScreenBounds
import com.zenith.assistant.automation.ScreenKind
import com.zenith.assistant.automation.WindowDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalPerceptionEngineTest {

    private val screenW = 1080
    private val screenH = 2400

    private fun whatsappAppWindow(windowId: Int = 10, layer: Int = 1): WindowDescriptor = WindowDescriptor(
        windowId = windowId,
        layer = layer,
        windowType = 1, // TYPE_APPLICATION
        isActive = true,
        isFocused = true,
        packageName = "com.whatsapp",
        title = "WhatsApp",
        bounds = ScreenBounds(0, 0, screenW, screenH),
        kind = PerceptionWindowKind.ACTIVE_APP
    )

    private fun popupWindow(windowId: Int = 20, layer: Int = 5, bounds: ScreenBounds = ScreenBounds(80, 900, 980, 1080)): WindowDescriptor =
        WindowDescriptor(
            windowId = windowId,
            layer = layer,
            windowType = 1,
            isActive = false,
            isFocused = true,
            packageName = "com.whatsapp",
            title = "Reactions",
            bounds = bounds,
            kind = PerceptionWindowKind.POPUP_OVERLAY
        )

    private fun chatChromeNodes(win: WindowDescriptor): MutableList<RawNodeSnapshot> = mutableListOf(
        RawNodeSnapshot(
            snapshotIndex = 0, parentIndex = -1, depth = 0, window = win,
            text = "", contentDescription = "", className = "android.widget.FrameLayout",
            viewIdResourceName = "com.whatsapp:id/conversation_root",
            bounds = ScreenBounds(0, 0, screenW, screenH),
            isClickable = false, isLongClickable = false, isEditable = false,
            isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
        ),
        RawNodeSnapshot(
            snapshotIndex = 1, parentIndex = 0, depth = 1, window = win,
            text = "Rizwan", contentDescription = "Rizwan", className = "android.widget.TextView",
            viewIdResourceName = "com.whatsapp:id/conversation_contact_name",
            bounds = ScreenBounds(150, 110, 520, 190),
            isClickable = true, isLongClickable = false, isEditable = false,
            isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
        ),
        RawNodeSnapshot(
            snapshotIndex = 2, parentIndex = 0, depth = 1, window = win,
            text = "", contentDescription = "Message", className = "android.widget.EditText",
            viewIdResourceName = "com.whatsapp:id/entry",
            bounds = ScreenBounds(120, 2150, 860, 2290),
            isClickable = true, isLongClickable = false, isEditable = true,
            isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
        )
    )

    @Test
    fun test01_incomingMessageClassification_andResourceIdPreserved() {
        val win = whatsappAppWindow()
        val nodes = chatChromeNodes(win)
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 3, parentIndex = 0, depth = 2, window = win,
                text = "Bhai kal milte hain", contentDescription = "Received from Rizwan",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/incoming_message_text",
                bounds = ScreenBounds(48, 1200, 620, 1310),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )

        val obs = LocalPerceptionEngine.analyzeSnapshots(listOf(RawWindowSnapshot(win, nodes)), screenW, screenH)
        assertEquals(ScreenKind.CHAT_SCREEN, obs.screenKind)
        val incoming = obs.elements.firstOrNull { it.text == "Bhai kal milte hain" }
        assertNotNull(incoming)
        assertEquals(PerceivedNodeKind.INCOMING_MESSAGE, incoming!!.semanticKind)
        assertEquals(HorizontalAlignment.LEFT, incoming.alignment)
        assertEquals("com.whatsapp:id/incoming_message_text", incoming.viewIdResourceName)
        assertTrue(incoming.annotations.contains("[INCOMING]"))
        assertTrue(incoming.annotations.contains("[LATEST_INCOMING]"))
        assertEquals(incoming.id, obs.latestIncomingMessage?.id)
    }

    @Test
    fun test02_outgoingMessageClassification_withStatusIndicator() {
        val win = whatsappAppWindow()
        val nodes = chatChromeNodes(win)
        // Parent row container for outgoing bubble + sibling delivery status icon
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 3, parentIndex = 0, depth = 1, window = win,
                text = "", contentDescription = "", className = "android.widget.LinearLayout",
                viewIdResourceName = "com.whatsapp:id/outgoing_message_container",
                bounds = ScreenBounds(420, 1400, 1032, 1520),
                isClickable = false, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 4, parentIndex = 3, depth = 2, window = win,
                text = "Ok done", contentDescription = "",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/message_text",
                bounds = ScreenBounds(560, 1410, 960, 1500),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 5, parentIndex = 3, depth = 2, window = win,
                text = "", contentDescription = "Read",
                className = "android.widget.ImageView",
                viewIdResourceName = "com.whatsapp:id/status",
                bounds = ScreenBounds(970, 1465, 1015, 1505),
                isClickable = false, isLongClickable = false, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )

        val obs = LocalPerceptionEngine.analyzeSnapshots(listOf(RawWindowSnapshot(win, nodes)), screenW, screenH)
        val outgoing = obs.elements.firstOrNull { it.text == "Ok done" }
        assertNotNull(outgoing)
        assertEquals(PerceivedNodeKind.OUTGOING_MESSAGE, outgoing!!.semanticKind)
        assertEquals(HorizontalAlignment.RIGHT, outgoing.alignment)
        assertTrue(outgoing.annotations.contains("[OUTGOING]"))
        assertNull("Outgoing-only chat must not fabricate a latest incoming message", obs.latestIncomingMessage)
    }

    @Test
    fun test03_ambiguousClassificationReturnsUnknown() {
        val win = whatsappAppWindow()
        val nodes = chatChromeNodes(win)
        // Left-aligned generic text with NO bubble container, NO resource ID, and NO description (alignment alone is insufficient!)
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 3, parentIndex = 0, depth = 1, window = win,
                text = "Bare left aligned label", contentDescription = "",
                className = "android.widget.TextView", viewIdResourceName = "",
                bounds = ScreenBounds(50, 900, 480, 980),
                isClickable = false, isLongClickable = false, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )
        // Conflicting signals: left-aligned incoming resId BUT accessibility description says "Delivered" (outgoing)
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 4, parentIndex = 0, depth = 1, window = win,
                text = "Conflicting bubble", contentDescription = "Delivered",
                className = "android.widget.TextView", viewIdResourceName = "com.whatsapp:id/incoming_message_text",
                bounds = ScreenBounds(48, 1100, 540, 1190),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )

        val obs = LocalPerceptionEngine.analyzeSnapshots(listOf(RawWindowSnapshot(win, nodes)), screenW, screenH)
        val bare = obs.elements.firstOrNull { it.text == "Bare left aligned label" }
        val conflicting = obs.elements.firstOrNull { it.text == "Conflicting bubble" }
        assertNotNull(bare)
        assertNotNull(conflicting)
        assertEquals(PerceivedNodeKind.UNKNOWN, bare!!.semanticKind)
        assertEquals(PerceivedNodeKind.UNKNOWN, conflicting!!.semanticKind)
        assertNull(obs.latestIncomingMessage)
    }

    @Test
    fun test04_latestIncomingSurvives52ElementLimit() {
        val win = whatsappAppWindow()
        val nodes = chatChromeNodes(win)
        var nextIdx = nodes.size

        // Add 65 older high-priority/clickable rows above the bottom-most incoming message
        for (i in 1..65) {
            val top = 260 + (i * 22)
            nodes.add(
                RawNodeSnapshot(
                    snapshotIndex = nextIdx++, parentIndex = 0, depth = 1, window = win,
                    text = "Older message $i", contentDescription = "Received from Rizwan",
                    className = "android.widget.TextView",
                    viewIdResourceName = "com.whatsapp:id/message_text",
                    bounds = ScreenBounds(48, top, 600, top + 20),
                    isClickable = true, isLongClickable = true, isEditable = false,
                    isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
                )
            )
        }
        // Bottom-most (latest) incoming message right above compose bar
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = nextIdx++, parentIndex = 0, depth = 1, window = win,
                text = "Rizwan latest incoming msg", contentDescription = "Received from Rizwan",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/message_text",
                bounds = ScreenBounds(48, 1940, 660, 2040),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )

        val obs = LocalPerceptionEngine.analyzeSnapshots(listOf(RawWindowSnapshot(win, nodes)), screenW, screenH, maxItems = 52)
        assertTrue("Retained elements must respect maxItems=52 cap", obs.elements.size <= 52)
        assertNotNull("Latest incoming message must survive 52-element cap", obs.latestIncomingMessage)
        assertEquals("Rizwan latest incoming msg", obs.latestIncomingMessage!!.text)
        assertTrue(obs.renderedScreenMap.contains("[LATEST_INCOMING]"))
    }

    @Test
    fun test05_newerOutgoingDoesNotReplaceLatestIncoming() {
        val win = whatsappAppWindow()
        val nodes = chatChromeNodes(win)
        // Rizwan's latest incoming message at y=1550..1650
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 3, parentIndex = 0, depth = 1, window = win,
                text = "Rizwan asked a question", contentDescription = "Received from Rizwan",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/message_text",
                bounds = ScreenBounds(48, 1550, 640, 1650),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )
        // Owner's NEWER outgoing message below it at y=1760..1860 (the exact WhatsApp benchmark trap!)
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 4, parentIndex = 0, depth = 1, window = win,
                text = "Owner newer reply", contentDescription = "Delivered",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/outgoing_message_text",
                bounds = ScreenBounds(460, 1760, 1028, 1860),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )

        val obs = LocalPerceptionEngine.analyzeSnapshots(listOf(RawWindowSnapshot(win, nodes)), screenW, screenH)
        assertNotNull(obs.latestIncomingMessage)
        assertNotNull(obs.latestOutgoingMessage)
        assertEquals("Rizwan asked a question", obs.latestIncomingMessage!!.text)
        assertEquals("Owner newer reply", obs.latestOutgoingMessage!!.text)
        assertFalse(obs.latestOutgoingMessage!!.isLatestIncoming)
    }

    @Test
    fun test06_correctReactionToMessageAssociation_andOwnerDistinction() {
        val win = whatsappAppWindow()
        val nodes = chatChromeNodes(win)
        // Incoming bubble from Rizwan (no reaction)
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 3, parentIndex = 0, depth = 1, window = win,
                text = "Rizwan message", contentDescription = "Received from Rizwan",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/message_text",
                bounds = ScreenBounds(48, 1300, 620, 1400),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )
        // Outgoing bubble from Owner with Rizwan's thumbs-up reaction directly below it
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 4, parentIndex = 0, depth = 1, window = win,
                text = "Owner message", contentDescription = "Read",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/outgoing_message_text",
                bounds = ScreenBounds(480, 1600, 1028, 1700),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 5, parentIndex = 0, depth = 2, window = win,
                text = "👍", contentDescription = "Rizwan reacted thumbs up",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/reactions_bubble",
                bounds = ScreenBounds(900, 1690, 995, 1748),
                isClickable = true, isLongClickable = false, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )

        val obs = LocalPerceptionEngine.analyzeSnapshots(listOf(RawWindowSnapshot(win, nodes)), screenW, screenH)
        assertEquals(1, obs.reactionAssociations.size)
        val assoc = obs.reactionAssociations.first()
        val ownerMsg = obs.elements.first { it.text == "Owner message" }
        assertEquals(ownerMsg.id, assoc.targetMessageElementId)
        assertEquals(ReactionOwner.OTHER_PARTICIPANT, assoc.owner)
    }

    @Test
    fun test07_unknownReactionOwnershipRemainsUnknown() {
        val win = whatsappAppWindow()
        val nodes = chatChromeNodes(win)
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 3, parentIndex = 0, depth = 1, window = win,
                text = "Rizwan message", contentDescription = "Received from Rizwan",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/message_text",
                bounds = ScreenBounds(48, 1500, 620, 1600),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )
        // Badge has ONLY emoji & count — NO participant ownership evidence!
        nodes.add(
            RawNodeSnapshot(
                snapshotIndex = 4, parentIndex = 0, depth = 2, window = win,
                text = "👍 1", contentDescription = "1 reaction, thumbs up",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/reactions_bubble",
                bounds = ScreenBounds(80, 1592, 190, 1650),
                isClickable = true, isLongClickable = false, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )

        val obs = LocalPerceptionEngine.analyzeSnapshots(listOf(RawWindowSnapshot(win, nodes)), screenW, screenH)
        assertEquals(1, obs.reactionAssociations.size)
        val assoc = obs.reactionAssociations.first()
        assertNotNull(assoc.targetMessageElementId)
        assertEquals(
            "Must never guess reaction ownership from emoji presence alone",
            ReactionOwner.UNKNOWN,
            assoc.owner
        )
    }

    @Test
    fun test08_reactionPickerDetectionThroughMergedWindows() {
        val appWin = whatsappAppWindow(windowId = 10, layer = 1)
        val appNodes = chatChromeNodes(appWin)
        appNodes.add(
            RawNodeSnapshot(
                snapshotIndex = 3, parentIndex = 0, depth = 1, window = appWin,
                text = "Rizwan message", contentDescription = "Received from Rizwan",
                className = "android.widget.TextView",
                viewIdResourceName = "com.whatsapp:id/message_text",
                bounds = ScreenBounds(48, 1150, 620, 1260),
                isClickable = true, isLongClickable = true, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        )

        val trayWin = popupWindow(windowId = 25, layer = 10)
        val emojis = listOf("👍" to "Thumbs up", "❤️" to "Heart", "😂" to "Laugh", "😮" to "Wow", "😢" to "Sad", "🙏" to "Thanks")
        val trayNodes = emojis.mapIndexed { idx, (emoji, desc) ->
            val left = 100 + (idx * 135)
            RawNodeSnapshot(
                snapshotIndex = idx, parentIndex = -1, depth = 1, window = trayWin,
                text = emoji, contentDescription = desc,
                className = "android.widget.ImageView",
                viewIdResourceName = "com.whatsapp:id/reaction_tray_emoji_$idx",
                bounds = ScreenBounds(left, 940, left + 110, 1050),
                isClickable = true, isLongClickable = false, isEditable = false,
                isCheckable = false, isChecked = false, isPassword = false, isSelected = false, isVisibleToUser = true
            )
        }

        val obs = LocalPerceptionEngine.analyzeSnapshots(
            listOf(RawWindowSnapshot(appWin, appNodes), RawWindowSnapshot(trayWin, trayNodes)),
            screenW,
            screenH
        )
        assertTrue("Floating reaction picker must be detected", obs.reactionPickerDetected)
        assertEquals(6, obs.reactionPickerElements.size)
        assertTrue(obs.plannerSummary.contains("Reaction Picker: OPEN"))
        assertTrue(obs.renderedScreenMap.contains("OVERLAY:"))
    }

    @Test
    fun test09_duplicateWindowElementHandling() {
        val winA = whatsappAppWindow(windowId = 10, layer = 2)
        val winB = whatsappAppWindow(windowId = 10, layer = 1)
        val nodesA = chatChromeNodes(winA)
        val nodesB = chatChromeNodes(winB)

        val obs = LocalPerceptionEngine.analyzeSnapshots(
            listOf(RawWindowSnapshot(winA, nodesA), RawWindowSnapshot(winB, nodesB)),
            screenW,
            screenH
        )
        val rizwanMatches = obs.elements.filter { it.label == "Rizwan" }
        assertEquals("Duplicate window elements must be merged without duplicates", 1, rizwanMatches.size)
    }

    @Test
    fun test10_nullOrEmptyRootsDoNotCrashObservation() {
        val emptyObs = LocalPerceptionEngine.analyzeSnapshots(emptyList(), screenW, screenH)
        assertEquals(ScreenKind.UNKNOWN, emptyObs.screenKind)
        assertTrue(emptyObs.elements.isEmpty())
        assertTrue(emptyObs.ambiguities.isNotEmpty())

        val emptyWindow = RawWindowSnapshot(whatsappAppWindow(), emptyList())
        val emptyNodesObs = LocalPerceptionEngine.analyzeSnapshots(listOf(emptyWindow), screenW, screenH)
        assertTrue(emptyNodesObs.elements.isEmpty())
    }
}
