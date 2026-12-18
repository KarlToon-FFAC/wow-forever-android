package app.gamenative.chat

import app.gamenative.actionbar.SoftKeyboardAssist
import app.gamenative.ui.screen.xserver.radialSelectionSlots
import com.winlator.inputcontrols.RadialMenu
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChatChannelPresetTest {
    @Before fun setUp() {
        ChatWhisperSync.resetForTest()
        ChatChannelDispatcher.overrideHandler = null
        SoftKeyboardAssist.resetForTest()
    }

    @After fun tearDown() {
        ChatChannelDispatcher.overrideHandler = null
    }

    @Test fun buildRadialSlots_withoutWhispersIncludesBaseChannelsAndReplyFallback() {
        val slots = ChatChannelPreset.buildRadialSlots(emptyList())
        assertEquals(5, slots.size)
        assertEquals(listOf("本地", "队伍", "公会", "团队", "回复"), slots.map { it.displayLabel })
        assertEquals(
            listOf("/s ", "/p ", "/g ", "/ra ", "/r "),
            slots.map { it.chatCommand },
        )
        assertTrue(slots.all { it.isEnabled })
    }

    @Test fun buildRadialSlots_withRecentWhispersGeneratesDynamicReplyTargetsAndStaysWithinWheelLimit() {
        val whispers = listOf(
            "张三-白银之手",
            "Alice",
            "张三-白银之手", // duplicate should be deduplicated
            "吉安娜-凤凰之神",
            "Thrall-Area52",
            "OverflowTarget", // 5th unique target should be capped at 4
        )
        val slots = ChatChannelPreset.buildRadialSlots(whispers)
        assertEquals(8, slots.size)
        assertTrue(slots.size <= RadialMenu.AUTO_GRID_ABOVE)
        assertEquals(
            listOf("本地", "队伍", "公会", "团队", "回复 张三", "回复 Alice", "回复 吉安娜", "回复 Thrall"),
            slots.map { it.displayLabel },
        )
        assertEquals(
            listOf("/s ", "/p ", "/g ", "/ra ", "/w 张三-白银之手 ", "/w Alice ", "/w 吉安娜-凤凰之神 ", "/w Thrall-Area52 "),
            slots.map { it.chatCommand },
        )
    }

    @Test fun radialMenu_chatChannelsModeAndSlotCommandRoundTripAndStayExclusive() {
        val menu = RadialMenu().apply {
            id = "chat"
            name = "发言频道"
            isChatChannels = true
        }
        val restored = RadialMenu.fromJSONObject(menu.toJSONObject())
        assertTrue(restored.isChatChannels)
        assertFalse(restored.isNearbyEnemies)
        assertFalse(restored.isLayerSwitch)

        // Nearby enemies wins over chatChannels when both flags are present in JSON.
        val conflicting = RadialMenu.fromJSONObject(
            JSONObject().put("nearbyEnemies", true).put("chatChannels", true),
        )
        assertTrue(conflicting.isNearbyEnemies)
        assertFalse(conflicting.isChatChannels)

        // Individual slot with chatCommand round-trips cleanly.
        val slot = RadialMenu.Slot().apply {
            chatCommand = "/w 小明-白银之手 "
        }
        assertTrue(slot.isEnabled)
        assertEquals("回复 小明", slot.displayLabel)
        val restoredSlot = RadialMenu.Slot.fromJSONObject(slot.toJSONObject())
        assertEquals("/w 小明-白银之手 ", restoredSlot.chatCommand)
        assertEquals("回复 小明", restoredSlot.displayLabel)
    }

    @Test fun radialSelectionSlots_usesDynamicWhispersForChatChannelsMenu() {
        val menu = RadialMenu().apply { isChatChannels = true }
        val slots = radialSelectionSlots(menu, emptyList(), emptyList(), listOf("暗牧-影之哀伤"))
        assertEquals(5, slots.size)
        assertEquals("回复 暗牧", slots.last().displayLabel)
        assertEquals("/w 暗牧-影之哀伤 ", slots.last().chatCommand)
    }

    @Test fun dispatcher_normalizesCommandAndInvokesHandler() {
        var receivedCmd: String? = null
        var receivedClear: Boolean? = null
        ChatChannelDispatcher.overrideHandler = ChatChannelDispatcher.Handler { cmd, clear ->
            receivedCmd = cmd
            receivedClear = clear
            true
        }
        assertTrue(ChatChannelDispatcher.activate("  /w 张三-白银之手\n"))
        assertEquals("/w 张三-白银之手 ", receivedCmd)
        assertEquals(false, receivedClear)
        assertFalse(ChatChannelDispatcher.activate("   "))
    }

    @Test fun accentColors_distinguishChannels() {
        assertEquals(ChatChannelPreset.COLOR_SAY, ChatChannelPreset.accentColor("/s "))
        assertEquals(ChatChannelPreset.COLOR_PARTY, ChatChannelPreset.accentColor("/p "))
        assertEquals(ChatChannelPreset.COLOR_GUILD, ChatChannelPreset.accentColor("/g "))
        assertEquals(ChatChannelPreset.COLOR_RAID, ChatChannelPreset.accentColor("/ra "))
        assertEquals(ChatChannelPreset.COLOR_WHISPER, ChatChannelPreset.accentColor("/w 张三 "))
        assertEquals(ChatChannelPreset.COLOR_WHISPER, ChatChannelPreset.accentColor("/r "))
    }
}
