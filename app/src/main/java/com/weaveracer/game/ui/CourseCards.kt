/*
 * Weave Racer - ui/CourseCards.kt
 * The course cards on the start card of a race: swipe (or tap the arrows) to page through the courses; the card on show is the course that is
 * raced. Each card has a picture of the course (taken in the game itself, assets/courses), its name, a line about it, its laps and length, and
 * what is on it, all from the catalogue (world/CourseCatalog). While a card is on show its course is built in the background; once it stands
 * it takes its place behind the menu, and the race starts on it at once.
 */
package com.weaveracer.game.ui

import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.weaveracer.game.sim.CoursePick
import com.weaveracer.game.world.CourseCatalog
import com.weaveracer.game.world.CourseSpec
import com.weaveracer.game.world.CourseWorlds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Violet = Color(0xFF9B3DFF)
private val CardText = Color(0xFFF2F0F6)
private val CardMuted = Color(0xFFC9C5D4)
private val CardShape = RoundedCornerShape(16.dp)
/** A card stays this long on show before its course is built (ms): paging through quickly builds nothing. */
private const val BUILD_AFTER_MS = 350L

/** The swipeable course cards. The shown one is the course of the next race ([CoursePick]); [onCourse] is told once it stands. */
@Composable
fun CourseCarousel(modifier: Modifier = Modifier, onCourse: (Int) -> Unit = {}) {
    val count = CourseCatalog.count
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var page by remember { mutableIntStateOf(if (CoursePick.index in 0 until count) CoursePick.index else 0) }
    var length by remember { mutableIntStateOf(0) }           // of the course on show (m), 0 until it is built
    var width by remember { mutableIntStateOf(1) }
    val slide = remember { Animatable(0f) }                   // where the cards stand (px), 0: the card on show in the middle
    // the pictures: all seven stay decoded while the menu is up
    val pictures by produceState<Map<String, ImageBitmap>>(emptyMap()) {
        value = withContext(Dispatchers.IO) {
            val out = HashMap<String, ImageBitmap>()
            for (c in CourseCatalog.specs) runCatching { context.assets.open("courses/${c.id}.jpg").use { BitmapFactory.decodeStream(it) } }.getOrNull()?.let { out[c.id] = it.asImageBitmap() }
            out
        }
    }
    LaunchedEffect(page) {
        CoursePick.index = page; length = 0
        if (!CourseWorlds.ready(page)) delay(BUILD_AFTER_MS)
        val w = withContext(Dispatchers.Default) { CourseWorlds.get(page) }
        length = (if (w.spec.closed) w.route.main.length else w.goal).toInt()
        onCourse(page)
    }
    /** Lets the cards glide on by [d] (-1, 0, 1) and makes the one that comes the card on show. */
    fun go(d: Int) {
        scope.launch {
            slide.animateTo(-d * width.toFloat(), tween(if (d == 0) 160 else 230, easing = FastOutSlowInEasing))
            if (d != 0) page = (page + d + count) % count
            slide.snapTo(0f)
        }
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(186.dp).clip(CardShape).background(Color(0xFF0B0A14)).onSizeChanged { width = it.width.coerceAtLeast(1) }
                .pointerInput(count) {
                    detectHorizontalDragGestures(
                        onDragCancel = { go(0) },
                        onDragEnd = { val at = slide.value; val far = width * .18f; go(if (at < -far) 1 else if (at > far) -1 else 0) },
                    ) { change, d -> change.consume(); scope.launch { slide.snapTo((slide.value + d).coerceIn(-width.toFloat(), width.toFloat())) } }
                },
        ) {
            for (d in -1..1) {
                val k = (page + d + count) % count
                key(k) {
                    Box(Modifier.fillMaxSize().graphicsLayer { translationX = slide.value + d * size.width }) {
                        CourseCard(CourseCatalog.specs[k], pictures[CourseCatalog.specs[k].id], if (d == 0) length else 0)
                    }
                }
            }
            Box(Modifier.fillMaxSize().border(1.dp, Violet.copy(alpha = .60f), CardShape))
        }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("‹", color = CardText, fontSize = 24.sp, modifier = Modifier.clickable { go(-1) }.padding(horizontal = 14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                for (i in 0 until count) Box(Modifier.size(if (i == page) 8.dp else 6.dp).clip(RoundedCornerShape(4.dp)).background(if (i == page) Violet else CardMuted.copy(alpha = .45f)))
            }
            Text("›", color = CardText, fontSize = 24.sp, modifier = Modifier.clickable { go(1) }.padding(horizontal = 14.dp))
        }
    }
}

/** One card: the picture, and over its darker foot the name, the line and what is on the course. */
@Composable
private fun CourseCard(c: CourseSpec, picture: ImageBitmap?, length: Int) {
    Box(Modifier.fillMaxSize()) {
        if (picture != null) Image(picture, contentDescription = c.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color(0x22000000), .38f to Color(0x00000000), .62f to Color(0x99060510), 1f to Color(0xE6060510))))
        Text(if (c.laps > 1) "${c.laps} laps" else "one long run", color = CardText, fontSize = 11.sp,
            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x99060510)).padding(horizontal = 8.dp, vertical = 3.dp))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(c.name, color = CardText, fontSize = 19.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(c.line, color = CardMuted, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (length > 0) Chip(if (length >= 1000) "%.1f km".format(java.util.Locale.ROOT, length / 1000.0) else "$length m")
                for (t in c.tags.take(3)) Chip(t)
            }
        }
    }
}

@Composable
private fun Chip(t: String) {
    Text(t, color = CardText, fontSize = 10.sp, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color(0x55402A66)).padding(horizontal = 6.dp, vertical = 2.dp))
}
