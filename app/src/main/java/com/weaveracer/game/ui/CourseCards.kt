/*
 * Weave Racer - ui/CourseCards.kt
 * (2.7.0) The course cards on the start card of a race: swipe (or tap the arrows) to page through the courses; the card on show is the course
 * that is raced. Each card has a picture of the course (its line seen from above, drawn from the course itself, on the course's own colours),
 * its name, a line about it and what is on it (counted from the built course, so it cannot drift from the course).
 */
package com.weaveracer.game.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.weaveracer.game.sim.CoursePick
import com.weaveracer.game.sim.Courses
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** What a course card shows besides the picture: its colours (sky, ground, the electric violet line) and a line about it. */
private class CardLook(val top: Color, val bottom: Color, val line: String)

private val CardLooks = listOf(
    CardLook(Color(0xFF07251A), Color(0xFF2F7A45), "A loop through the woods: the hills and the gorges follow its curve."),
    CardLook(Color(0xFF062B3D), Color(0xFF1F8C99), "Rolling waves of ground: keep your speed over the crests."),
    CardLook(Color(0xFF2B1209), Color(0xFFB4532A), "A dry gorge: walls to ride, bridges over the drop."),
    CardLook(Color(0xFF241031), Color(0xFFC46A22), "Straights and corners, a canyon, a cave through the rock, and a lake with a glass tube under it."),
)
private val Violet = Color(0xFF9B3DFF)
private val CardText = Color(0xFFEBEBEE)
private val CardMuted = Color(0xFFB4B3BD)

/** A course seen from above: its line scaled into a unit box (x, y pairs), where the lakes are (x, y, radius), and what is on it. */
private class Preview(val line: FloatArray, val lakes: FloatArray, val chips: List<String>)

private fun preview(index: Int): Preview {
    val c = Courses.build(index)
    val n = c.xs.size
    var x0 = Double.MAX_VALUE; var x1 = -Double.MAX_VALUE; var z0 = Double.MAX_VALUE; var z1 = -Double.MAX_VALUE
    for (i in 0 until n) { x0 = min(x0, c.xs[i]); x1 = max(x1, c.xs[i]); z0 = min(z0, c.zs[i]); z1 = max(z1, c.zs[i]) }
    val span = max(max(x1 - x0, z1 - z0), 1.0)
    val ox = (x0 + x1) / 2; val oz = (z0 + z1) / 2
    val step = max(1, n / 140)
    val pts = ArrayList<Float>()
    var i = 0
    while (i < n) { pts += ((c.xs[i] - ox) / span).toFloat(); pts += ((c.zs[i] - oz) / span).toFloat(); i += step }
    val lakes = FloatArray(c.lakes.size * 3)
    for ((k, l) in c.lakes.withIndex()) { lakes[k * 3] = ((l.x - ox) / span).toFloat(); lakes[k * 3 + 1] = ((l.z - oz) / span).toFloat(); lakes[k * 3 + 2] = (l.r / span).toFloat() }
    val chips = ArrayList<String>()
    chips += "${c.length.toInt()} m"
    if (c.ramps.isNotEmpty()) chips += "${c.ramps.size} jumps"
    if (c.canyons.isNotEmpty()) chips += "${c.canyons.size} canyon" + if (c.canyons.size > 1) "s" else ""
    if (c.ridges.isNotEmpty()) chips += "${c.ridges.size} tunnel" + if (c.ridges.size > 1) "s" else ""
    if (c.lakes.isNotEmpty()) chips += "lake tube"
    return Preview(pts.toFloatArray(), lakes, chips)
}

/** The swipeable course cards. The shown one is the course of the next race ([CoursePick]). */
@Composable
fun CourseCarousel(modifier: Modifier = Modifier) {
    val count = Courses.count
    var page by remember { mutableIntStateOf(if (CoursePick.index in 0 until count) CoursePick.index else Courses.FIRST.coerceIn(0, count - 1)) }
    LaunchedEffect(page) { CoursePick.index = page }
    val look = CardLooks[page.coerceIn(0, CardLooks.size - 1)]
    val pv by produceState<Preview?>(null, page) { value = null; value = withContext(Dispatchers.Default) { runCatching { preview(page) }.getOrNull() } }
    fun go(d: Int) { page = (page + d + count) % count }
    var acc by remember { mutableIntStateOf(0) }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, Violet.copy(alpha = .55f), RoundedCornerShape(16.dp))
                .pointerInput(count) {
                    detectHorizontalDragGestures(
                        onDragStart = { acc = 0 }, onDragCancel = { acc = 0 },
                        onDragEnd = { if (acc < -40) go(1) else if (acc > 40) go(-1); acc = 0 },
                    ) { change, d -> change.consume(); acc += d.toInt() }
                },
        ) {
            Canvas(Modifier.matchParentSize()) {
                drawRect(Brush.verticalGradient(listOf(look.top, look.bottom)))
                val p = pv ?: return@Canvas
                val side = min(size.width * .55f, size.height * .86f)
                val cx = size.width * .72f; val cy = size.height * .5f
                fun at(x: Float, y: Float) = Offset(cx + x * side, cy + y * side)
                for (k in 0 until p.lakes.size / 3) drawCircle(Color(0x663F8CFF), p.lakes[k * 3 + 2] * side, at(p.lakes[k * 3], p.lakes[k * 3 + 1]))
                val path = Path()
                for (k in 0 until p.line.size / 2) { val o = at(p.line[k * 2], p.line[k * 2 + 1]); if (k == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
                path.close()
                drawPath(path, Violet.copy(alpha = .30f), style = Stroke(width = 11.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, Violet, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, Color(0xFFF1E4FF), style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                if (p.line.size >= 2) drawCircle(Color.White, 4.dp.toPx(), at(p.line[0], p.line[1]))   // the start
            }
            Column(Modifier.padding(14.dp).fillMaxWidth(.46f)) {
                Text(Courses.specs[page].name, color = CardText, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                Text(look.line, color = CardMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp), lineHeight = 14.sp)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in (pv?.chips ?: emptyList()).take(2)) Chip(c)
                }
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in (pv?.chips ?: emptyList()).drop(2).take(2)) Chip(c)
                }
            }
        }
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("‹", color = CardText, fontSize = 24.sp, modifier = Modifier.clickable { go(-1) }.padding(horizontal = 10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for (i in 0 until count) Box(Modifier.size(if (i == page) 8.dp else 6.dp).clip(RoundedCornerShape(4.dp)).background(if (i == page) Violet else CardMuted.copy(alpha = .45f)))
            }
            Text("›", color = CardText, fontSize = 24.sp, modifier = Modifier.clickable { go(1) }.padding(horizontal = 10.dp))
        }
        Text("Swipe the card for another course", color = CardMuted, fontSize = 10.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun Chip(t: String) {
    Text(t, color = CardText, fontSize = 10.sp, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x33FFFFFF)).padding(horizontal = 6.dp, vertical = 2.dp))
}

