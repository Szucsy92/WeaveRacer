/*
 * Weave Racer - ui/GalleryUi.kt
 * The element viewer's screen (developer settings, bottom tab): the element chips and the back button.
 */
package com.weaveracer.game.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.weaveracer.game.GameEngine
import com.weaveracer.game.gallery.Gallery
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// The game's own button look (the settings' chips): a thin frosted frame, the chosen one lit.
private val GTextC = Color(0xFFEBEBEE)
private val GMuted = Color(0xFFB4B3BD)
private val GEdge = Color(0x33D4D3DA)
private val GLit = Color(0x26FFFFFF)
private val GChipEdge = Color(0x66FFFFFF)
private val GBar = Color(0x8C0B1220)

private val Ember = Color(0xFFFF2A1A)
private val Portal = Color(0xFFA58CFF)
private val Boost = Color(0xFFFFE81A)
private val Freezer = Color(0xFF1650FF)
private val Ghost = Color(0xFF1EEA4A)
private val Shock = Color(0xFFA818FF)
private val Red = Color(0xFFFF1A10)   // the Follow orb
private val Lemon = Color(0xFFF6FF4F)
private val Leaf = Color(0xFF24D975)
private val Bark = Color(0xFF8A6A4A)

/**
 * The element viewer's screen (developer settings, bottom tab): nothing but the picture and the elements to pick at the bottom. One finger turns the
 * camera round the element, two fingers zoom, a tap on the screen touches it (the game's own pickup sounds). No settings, nothing to tune.
 */
@Composable
fun GalleryOverlay(engine: GameEngine, selected: String, onClose: () -> Unit) {
    Box(
        Modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures(onTap = { engine.galleryTap() }) }
            .pointerInput(Unit) { detectTransformGestures { _, pan, zoom, _ -> engine.galleryOrbit(pan.x, pan.y, zoom) } },
    ) {
        Box(
            Modifier.align(Alignment.TopStart).padding(12.dp).size(38.dp).clip(RoundedCornerShape(8.dp)).background(GBar)
                .border(1.dp, GEdge, RoundedCornerShape(8.dp)).clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) { Text("✕", color = GMuted, fontSize = 16.sp) }

        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(GBar).navigationBarsPadding()
                .horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (item in Gallery.items) GalleryButton(item.label, item.glyph, item.id == selected) { engine.galleryOpen(item.id) }
        }
    }
}

@Composable
private fun GalleryButton(label: String, glyph: String, on: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier.width(68.dp).clip(shape).background(if (on) GLit else Color.Transparent)
            .border(1.dp, if (on) GChipEdge else GEdge, shape).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(34.dp)) { glyphOf(glyph, size.minDimension) }
        Text(label, color = if (on) GTextC else GMuted, fontSize = 9.sp, textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
    }
}

/** The small picture on a button: drawn from the game's own colours and shapes (an orb is its glass sphere, a gate is its ring, ...). */
private fun DrawScope.glyphOf(id: String, s: Float) {
    val c = Offset(s / 2, s / 2)
    fun orb(color: Color, r: Float, at: Offset = c) {
        drawCircle(Brush.radialGradient(listOf(color.copy(alpha = .95f), color.copy(alpha = .55f), color.copy(alpha = 0f)), center = at, radius = r * 1.7f), r * 1.7f, at)
        drawCircle(color.copy(alpha = .85f), r, at, style = Stroke(width = s * .05f))
        drawCircle(Color.White.copy(alpha = .75f), r * .22f, Offset(at.x - r * .3f, at.y - r * .32f))
    }
    fun tri(cx: Float, top: Float, bottom: Float, half: Float, color: Color) {
        val p = Path().apply { moveTo(cx, top); lineTo(cx + half, bottom); lineTo(cx - half, bottom); close() }
        drawPath(p, color)
    }
    when (id) {
        "forest" -> {
            tri(s * .30f, s * .22f, s * .78f, s * .22f, Leaf.copy(alpha = .65f)); tri(s * .70f, s * .18f, s * .76f, s * .22f, Leaf.copy(alpha = .8f)); tri(s * .50f, s * .08f, s * .86f, s * .26f, Leaf)
            drawRect(Bark, Offset(s * .47f, s * .84f), Size(s * .06f, s * .12f))
        }
        "tree0" -> { drawRect(Bark, Offset(s * .45f, s * .55f), Size(s * .10f, s * .38f)); drawCircle(Leaf, s * .30f, Offset(s * .5f, s * .36f)) }
        "tree1" -> {
            drawRect(Bark, Offset(s * .46f, s * .78f), Size(s * .08f, s * .18f))
            tri(s * .5f, s * .06f, s * .46f, s * .22f, Leaf); tri(s * .5f, s * .26f, s * .64f, s * .27f, Leaf); tri(s * .5f, s * .42f, s * .82f, s * .33f, Leaf)
        }
        "tree2" -> { drawRect(Bark, Offset(s * .40f, s * .50f), Size(s * .20f, s * .44f)); drawOval(Leaf, Offset(s * .08f, s * .06f), Size(s * .84f, s * .50f)) }
        "orb-boost" -> orb(Boost, s * .26f)
        "orb-freezer" -> orb(Freezer, s * .26f)
        "orb-ghost" -> orb(Ghost, s * .26f)
        "orb-shock" -> orb(Shock, s * .26f)
        "follow" -> {
            val trail = Path().apply { moveTo(s * .06f, s * .86f); cubicTo(s * .24f, s * .36f, s * .46f, s * .96f, s * .64f, s * .46f) }
            drawPath(trail, Red.copy(alpha = .45f), style = Stroke(width = s * .05f))
            orb(Red, s * .20f, Offset(s * .70f, s * .40f))
        }
        "gate" -> { drawOval(Ember, Offset(s * .22f, s * .08f), Size(s * .56f, s * .84f), style = Stroke(width = s * .08f)); drawLine(Ember.copy(alpha = .4f), Offset(s * .1f, s * .94f), Offset(s * .9f, s * .94f), s * .03f) }
        "daygate" -> {
            drawOval(Portal.copy(alpha = .25f), Offset(s * .10f, s * .38f), Size(s * .80f, s * .34f))
            drawOval(Portal, Offset(s * .10f, s * .38f), Size(s * .80f, s * .34f), style = Stroke(width = s * .07f))
        }
        "relic-spiral" -> {
            for (i in 0 until 26) {
                val a = i * .62f; val r = s * (.05f + i * .0165f)
                drawCircle(Lemon.copy(alpha = .35f + i * .025f), s * .028f, Offset(c.x + cos(a) * r, c.y + sin(a) * r))
            }
        }
        "relic-ring" -> {
            val cols = listOf(Freezer, Ghost, Shock, Color(0xFFFF7A3D), Lemon, Color(0xFFFF6BD6))
            for (i in 0 until 6) {
                val a = (i * 2 * PI / 6).toFloat()
                orb(cols[i], s * .09f, Offset(c.x + cos(a) * s * .32f, c.y + sin(a) * s * .32f))
            }
        }
        "hole" -> {
            drawOval(Portal.copy(alpha = .8f), Offset(s * .04f, s * .34f), Size(s * .92f, s * .32f), style = Stroke(width = s * .05f))
            drawOval(Color(0xFFFF8A3D).copy(alpha = .6f), Offset(s * .14f, s * .40f), Size(s * .72f, s * .20f), style = Stroke(width = s * .03f))
            drawCircle(Color.Black, s * .20f, c)
            drawCircle(Color.White.copy(alpha = .35f), s * .20f, c, style = Stroke(width = s * .015f))
        }
    }
}
