/*
 * Weave Racer - RiddlesTest.kt (unit test)
 * Tests: the riddles' shape (name, colon, a puzzle that does not name itself) and the deck.
 */
package com.weaveracer.game

import com.weaveracer.game.ui.RiddleDeck
import com.weaveracer.game.ui.Riddles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class RiddlesTest {
    @Test fun everyRiddleIsANameThenAColonThenAShortPuzzle() {
        for ((name, text) in Riddles.all) {
            assertTrue(name, name.isNotBlank() && !name.contains(":"))
            assertTrue(name, text.length in 20..120)
            assertTrue("the riddle must not give the name away: $name", !text.contains(name, ignoreCase = true))
            assertTrue(Riddles.line(name to text).startsWith("$name: "))
        }
        assertEquals(Riddles.all.size, Riddles.all.map { it.first }.toSet().size)
    }

    @Test fun theDeckShowsEveryRiddleBeforeAnyRepeatsAndNeverTwiceInARow() {
        val deck = RiddleDeck(Random(7))
        val n = Riddles.all.size
        var prev = deck.next()
        val seen = mutableSetOf(prev)
        repeat(n - 1) { val r = deck.next(); seen += r; prev = r }
        assertEquals(n, seen.size)
        repeat(5 * n) { val r = deck.next(); assertNotEquals(prev, r); prev = r }
    }
}
