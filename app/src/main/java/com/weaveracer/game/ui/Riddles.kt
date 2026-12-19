/*
 * Weave Racer - ui/Riddles.kt
 * The riddles under the menu: the deck (all before any repeat) and the layout beside / under the panel.
 */
package com.weaveracer.game.ui

import kotlin.random.Random

/**
 * The riddles under the menu (bottom left, faint): the exact name of a real phenomenon, a colon, and half a sentence to a sentence
 * of puzzle in the voice of the game, in the manner of the one-line mode descriptions. The name is never repeated in the riddle.
 * The same list is in README.md ("What the forest whispers"): keep the two in step. 36 since 4.0.6 (the 18 first ones mixed in with 18 more
 * thought-provoking ones: identity, infinity, perception, memory, cause; never in order, the deck shuffles them anyway).
 */
object Riddles {
    val all: List<Pair<String, String>> = listOf(
        "Déjà vu" to "You swear you have stood on this very spot, yet the memory will not come, however hard you reach for it.",
        "Ouroboros" to "Follow it far enough and you find it was following you.",
        "Nyctophobia" to "The dark is only the absence of light, so why does it feel like it is breathing?",
        "Fugue state" to "You arrived running, and no one can tell you from where.",
        "Zeno's paradox" to "Half the way to the light, then half of what is left: by every count you never arrive. And yet.",
        "Sorites paradox" to "One tree is not a forest, nor is one more. So at which tree, exactly, did you get lost?",
        "Apophenia" to "A message in the fog, a pattern in the bark, and not one of them meant for you.",
        "Chesterton's fence" to "A gate across the path in the middle of nowhere. Before you leap it, ask who built it, and why.",
        "Lethologica" to "Your own name is right there, one step ahead, like the light that will not be caught.",
        "Liminal space" to "A place made for passing through, that has quietly forgotten where it was going.",
        "Pareidolia" to "The trunks have eyes tonight, and the forest looks back.",
        "Myth of Sisyphus" to "The run never ends. The question is whether you would stop if it did.",
        "Mandela effect" to "Everyone remembers the path bending left. The path insists it never did.",
        "Mirage" to "It shines brightest exactly where nothing is.",
        "Hedonic treadmill" to "Faster with every step, and the place you are running to moves away exactly as fast.",
        "Hypnagogia" to "Between waking and sleep, the trunks lean in and whisper in your own voice.",
        "Ship of Theseus" to "A little of you is left behind with every stride. At which step did the runner stop being you?",
        "Schrödinger's cat" to "Until you turn round, the thing behind you is both there and not; so, will you turn?",
        "Jamais vu" to "Every tree is familiar, every word is known, and still none of it is yours.",
        "Mise en abyme" to "Inside the forest a smaller forest, and in it a runner who has just begun to wonder.",
        "Chronostasis" to "One heartbeat lasts too long, in a world that has not noticed.",
        "Uncanny valley" to "Almost right is the worst kind of wrong.",
        "Umwelt" to "The fox, the owl and you run through the same wood, and not one of you lives in the same world.",
        "Doppelgänger" to "Something behind you keeps your pace, and perhaps your face.",
        "Simulation hypothesis" to "The trees are only drawn where you can see them. Then who is drawing you?",
        "Occam's razor" to "The simplest answer is that nothing is chasing you. Why is that the hardest one to believe?",
        "Paradox" to "You can see it standing right there, and it could not possibly be.",
        "Hiraeth" to "A longing for home, for a home that you cannot return to, and that perhaps never was.",
        "Red Queen hypothesis" to "Here it takes all the running you can do just to stay in the same place.",
        "Vertigo" to "The ground is exactly where it always was; only you have forgotten how to trust it.",
        "Butterfly effect" to "A leaf you brushed a mile back is the reason this trunk stands in your way now.",
        "Anemoia" to "You miss a forest you have never walked.",
        "Will-o'-the-wisp" to "A small light that leads travellers on, and never once says where.",
        "Claustrophobia" to "The sky is still up there somewhere, but the walls lean closer and every way out is the same wall.",
        "Boltzmann brain" to "What if the forest, and every memory of running through it, flickered into being a moment ago?",
        "Solipsism" to "If the forest is only there where you look, who keeps the trees standing behind your back?",
    )

    fun line(r: Pair<String, String>): String = r.first + ": " + r.second
}

/**
 * Hands the riddles out in a shuffled order, none twice before all have been shown, and never the same one twice in a row across a reshuffle.
 * Lives as long as the app does, so every time the menu comes back (a new start, a fall) it is a different one.
 */
class RiddleDeck(private val rnd: Random = Random.Default, private val pool: List<Pair<String, String>> = Riddles.all) {
    private var order: List<Pair<String, String>> = emptyList()
    private var pos = 0
    private var lastShown: Pair<String, String>? = null

    fun next(): Pair<String, String> {
        if (pos >= order.size) {
            var fresh = pool.shuffled(rnd)
            if (pool.size > 1 && fresh.first() == lastShown) fresh = fresh.drop(1) + fresh.first()
            order = fresh; pos = 0
        }
        return order[pos++].also { lastShown = it }
    }

    companion object {
        val shared = RiddleDeck()
    }
}
