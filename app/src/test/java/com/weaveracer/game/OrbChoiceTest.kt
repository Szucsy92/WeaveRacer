/*
 * Weave Racer - OrbChoiceTest.kt
 * The orb's five colours (ui/OrbChoice, 1.2.0): they are five, all different; the computer orbs leave out the player's own; and the choice
 * travels in the invite, the answer and the start list (older phones without it still parse), the host keeping every orb's colour apart.
 */
package com.weaveracer.game

import com.weaveracer.game.net.*
import com.weaveracer.game.sim.Difficulty
import com.weaveracer.game.sim.ORB_COLOURS
import com.weaveracer.game.sim.aiField
import com.weaveracer.game.ui.OrbChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrbChoiceTest {
    @Test fun thereAreFiveDifferentColours() {
        assertEquals(5, OrbChoice.COUNT); assertEquals(ORB_COLOURS, OrbChoice.COUNT)
        assertEquals(5, OrbChoice.RGB.toSet().size); assertEquals(5, OrbChoice.NAMES.size)
        assertEquals(0xff1a10, OrbChoice.rgb(0))   // the first is the Follow orb's own red
        assertEquals(OrbChoice.rgb(4), OrbChoice.rgb(99))   // (out of range: clamped)
    }

    @Test fun theComputerOrbsLeaveOutMyColour() {
        for (mine in 0 until ORB_COLOURS) {
            val field = aiField(3, Difficulty.NORMAL, mine)
            assertTrue("none has mine", field.none { it.colour == mine })
            assertEquals("all different", 3, field.map { it.colour }.toSet().size)
            assertTrue(field.all { it.colour in 0 until ORB_COLOURS })
        }
    }

    @Test fun theColourTravelsInInviteAnswerAndStart() {
        val inv = Invite(newCode(), RaceRules(3, 1, 0), "Anna", newCode(12), fromColour = 3)
        assertEquals(3, parseInvite(encodeInvite(inv))!!.fromColour)
        val ans = Answer(inv.id, true, "Bob", newCode(12), colour = 4)
        assertEquals(4, parseAnswer(encodeAnswer(ans))!!.colour)
        val st = Start(inv.id, 1_766_000_000_000L, listOf(Entry(inv.fromDev, "Anna", 0, 3), Entry(ans.dev, "Bob, the: fast", 1, 4)), inv.rules)
        assertEquals(st, parseStart(encodeStart(st)))
    }

    @Test fun anOlderPhoneWithoutColoursStillParses() {
        val dev = newCode(12); val id = newCode()
        val oldInvite = encodeKv(mapOf("id" to id, "laps" to "3", "diff" to "1", "course" to "0", "name" to "Old", "dev" to dev))
        assertEquals(0, parseInvite(oldInvite)!!.fromColour)
        val oldAnswer = encodeKv(mapOf("id" to id, "yes" to "1", "name" to "Old", "dev" to dev))
        assertEquals(0, parseAnswer(oldAnswer)!!.colour)
        val oldStart = encodeKv(mapOf("id" to id, "go" to "5", "laps" to "3", "diff" to "1", "course" to "0", "grid" to "$dev:2:Old"))
        assertEquals(2, parseStart(oldStart)!!.entries.single().colour)   // (the slot's colour)
        // a colour out of range is not trusted
        val bad = encodeKv(mapOf("id" to id, "yes" to "1", "name" to "X", "dev" to dev, "col" to "77"))
        assertEquals(0, parseAnswer(bad)!!.colour)
    }

    @Test fun theHostKeepsEveryOrbsColourApart() {
        val list = listOf(Entry("a", "A", 0, 2), Entry("b", "B", 1, 2), Entry("c", "C", 2, 2), Entry("d", "D", 3, 0))
        val out = uniqueColours(list)
        assertEquals(2, out[0].colour)                       // the host keeps its own
        assertEquals(4, out.map { it.colour }.toSet().size)  // the others are apart
        assertEquals(0, out[1].colour)                       // the first free one
        assertNotNull(out.firstOrNull { it.dev == "d" })
        // more racers than colours: nobody loses a place, the colours repeat only then
        val many = uniqueColours((0 until 8).map { Entry("p$it", "P$it", it, 1) })
        assertEquals(8, many.size); assertEquals(ORB_COLOURS, many.map { it.colour }.toSet().size)
    }

    @Test fun everyColourHasItsLauncherIconInTheManifest() {
        assertEquals(OrbChoice.COUNT, OrbChoice.ALIASES.size)
        val manifest = java.io.File("src/main/AndroidManifest.xml").takeIf { it.exists() }?.readText() ?: return   // (run from the app module)
        for ((i, alias) in OrbChoice.ALIASES.withIndex()) {
            assertTrue("$alias is in the manifest", manifest.contains("android:name=\".$alias\""))
            assertTrue("$alias has its icon", manifest.contains("@mipmap/pp_icon_${OrbChoice.NAMES[i].lowercase()}"))
            assertTrue(java.io.File("src/main/res/mipmap-anydpi-v26/pp_icon_${OrbChoice.NAMES[i].lowercase()}.xml").exists())
            assertTrue(java.io.File("src/main/res/drawable-nodpi/pp_fg_${OrbChoice.NAMES[i].lowercase()}.png").exists())
        }
        // exactly the first (red, the default) starts enabled, and the activity itself is no launcher
        assertEquals(1, Regex("android:enabled=\"true\"").findAll(manifest).count())
        assertEquals(OrbChoice.COUNT, Regex("android.intent.category.LAUNCHER").findAll(manifest).count())
    }
}
