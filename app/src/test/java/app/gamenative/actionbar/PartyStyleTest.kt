package app.gamenative.actionbar

import org.junit.Assert.*
import org.junit.Test

class PartyStyleTest {
    private val expected = mapOf(
        1 to ("WARRIOR" to 0xC69B6D), 2 to ("PALADIN" to 0xF48CBA), 3 to ("HUNTER" to 0xAAD372), 4 to ("ROGUE" to 0xFFF468),
        5 to ("PRIEST" to 0xFFFFFF), 6 to ("DEATHKNIGHT" to 0xC41E3A), 7 to ("SHAMAN" to 0x0070DD), 8 to ("MAGE" to 0x3FC7EB),
        9 to ("WARLOCK" to 0x8788EE), 10 to ("MONK" to 0x00FF98), 11 to ("DRUID" to 0xFF7C0A), 12 to ("DEMONHUNTER" to 0xA330C9),
        13 to ("EVOKER" to 0x33937F),
    )

    @Test fun mapsEveryClassTokenToItsBlizzardColour() {
        for ((id, pair) in expected) {
            assertEquals(pair.first, PartyClasses.token(id))
            assertEquals(id, PartyClasses.id(pair.first))
            assertEquals(0xFF000000.toInt() or pair.second, PartyClasses.color(id))
        }
        assertEquals(13, expected.size)
        assertEquals(PartyClasses.UNKNOWN_COLOR, PartyClasses.color(0))
        assertEquals(PartyClasses.UNKNOWN_COLOR, PartyClasses.color(14))
        assertEquals("", PartyClasses.token(0)); assertEquals("", PartyClasses.token(99))
        assertEquals(0, PartyClasses.id("BARD"))
        assertEquals(3, PartyClasses.id("hunter"))
    }

    @Test fun contrastMathMatchesWcag() {
        assertEquals(21.0, PartyLook.contrast(PartyLook.WHITE, PartyLook.BLACK), 1e-6)
        assertEquals(1.0, PartyLook.contrast(0xFF336699.toInt(), 0xFF336699.toInt()), 1e-9)
        assertEquals(1.0, PartyLook.luminance(PartyLook.WHITE), 1e-9)
        assertEquals(0.0, PartyLook.luminance(PartyLook.BLACK), 1e-9)
        assertEquals(PartyLook.BLACK, PartyLook.readableOn(0xFFFFF468.toInt()))
        assertEquals(PartyLook.WHITE, PartyLook.readableOn(0xFFC41E3A.toInt()))
        assertEquals(0xFF808080.toInt(), PartyLook.mix(PartyLook.BLACK, PartyLook.WHITE, .5f))
    }

    @Test fun cellStaysLegibleForEveryClassInEveryState() {
        for (id in 0..13) for (active in listOf(false, true)) for (flag in listOf(false, true)) {
            val look = PartyLook.of(id, 55, dead = flag, offline = false, active = active)
            val label = "class $id active=$active dim=$flag"
            // The name is white with a black outline: always the maximum contrast between the two.
            assertEquals(label, 21.0, PartyLook.contrast(look.text, look.textOutline), 1e-6)
            // Whichever of black or white reads better on a region always reaches 4.5:1.
            assertTrue(label, PartyLook.contrast(PartyLook.readableOn(look.fill), look.fill) >= 4.5)
            assertTrue(label, PartyLook.contrast(PartyLook.readableOn(look.empty), look.empty) >= 4.5)
            // The missing-health part is always darker than the health part, so the two can be told apart.
            assertTrue(label, PartyLook.luminance(look.empty) < PartyLook.luminance(look.fill))
            if (active) assertTrue(label, PartyLook.contrast(look.stroke, look.fill) >= 4.5)
        }
    }

    @Test fun brightClassesGetADarkBorderWhenSelectedAndKeepTheirColourOtherwise() {
        for (id in listOf(4, 5, 10, 2)) { // Rogue, Priest, Monk, Paladin
            val active = PartyLook.of(id, 100, dead = false, offline = false, active = true)
            assertEquals(PartyLook.BLACK, active.stroke)
        }
        val dk = PartyLook.of(6, 100, dead = false, offline = false, active = true)
        assertEquals(PartyLook.WHITE, dk.stroke)
        val idle = PartyLook.of(8, 100, dead = false, offline = false, active = false)
        assertEquals(PartyLook.withAlpha(PartyClasses.color(8), 255), idle.stroke)
        assertEquals(1f, idle.strokeWidthScale, 0f)
        assertTrue(PartyLook.of(8, 100, false, false, true).strokeWidthScale > idle.strokeWidthScale)
    }

    @Test fun healthShareDecidesHowMuchOfTheCellIsFilled() {
        fun fraction(hp: Int) = PartyLook.of(3, hp, dead = false, offline = false, active = false).healthFraction
        assertEquals(0f, fraction(0), 0f)
        assertEquals(.37f, fraction(37), 1e-6f)
        assertEquals(1f, fraction(100), 0f)
        assertEquals(1f, fraction(150), 0f)
        // Unknown health (-1) is drawn as a full cell, but washed out, see unknownHealthNeverLooksHealthy.
        assertEquals(1f, fraction(-1), 0f)
        // The fill colour is the class colour (opaque enough to read), the rest is a near-black hint of it.
        val look = PartyLook.of(3, 40, false, false, false)
        assertEquals(PartyClasses.color(3) and 0xFFFFFF, look.fill and 0xFFFFFF)
        assertEquals(246, look.fill ushr 24)
        assertEquals(246, look.empty ushr 24)
        val r = look.empty shr 16 and 255; val g = look.empty shr 8 and 255; val b = look.empty and 255
        assertTrue("dark, but still tinted by the class", r in 13 until 60 && g in 15 until 70 && b in 19 until 60)
    }

    @Test fun filledAndMissingHealthAreUnmistakablyDifferentForEveryClass() {
        for (id in 1..13) for (active in listOf(false, true)) {
            val look = PartyLook.of(id, 50, dead = false, offline = false, active = active)
            val label = "class $id active=$active"
            assertTrue(label, PartyLook.contrast(look.fill, look.empty) >= 3.0)
            // The line at the boundary reads on the fill it sits in.
            assertTrue(label, PartyLook.contrast(look.divider, look.fill) >= 4.5)
        }
    }

    @Test fun unknownHealthNeverLooksHealthy() {
        for (id in 1..13) {
            val known = PartyLook.of(id, 100, false, false, false)
            val unknown = PartyLook.of(id, -1, false, false, false)
            assertTrue(known.healthKnown && !unknown.healthKnown)
            assertEquals(1f, unknown.healthFraction, 0f)
            assertTrue("class $id", PartyLook.luminance(unknown.fill) < PartyLook.luminance(known.fill))
            assertNotEquals(known.fill, unknown.fill)
        }
    }

    @Test fun selectionBrightensTheFillAndDeadOrOfflineMembersLoseSaturation() {
        val idle = PartyLook.of(11, 80, false, false, false)
        val active = PartyLook.of(11, 80, false, false, true)
        assertTrue(PartyLook.luminance(active.fill) > PartyLook.luminance(idle.fill))
        assertTrue(PartyLook.luminance(active.empty) > PartyLook.luminance(idle.empty))
        assertEquals(255, active.fill ushr 24)
        fun spread(c: Int) = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255) - minOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        for (dim in listOf(PartyLook.of(11, 80, dead = true, offline = false, active = false),
            PartyLook.of(11, 80, dead = false, offline = true, active = false))) {
            assertTrue(spread(dim.fill) < spread(idle.fill))
            assertNotEquals(idle.fill, dim.fill)
        }
    }

    @Test fun unknownClassStillShowsHealthInANeutralColour() {
        for (id in listOf(0, 14, -3)) {
            val look = PartyLook.of(id, 25, false, false, false)
            assertEquals(PartyClasses.UNKNOWN_COLOR, look.classColor)
            assertEquals(.25f, look.healthFraction, 1e-6f)
        }
    }
}
