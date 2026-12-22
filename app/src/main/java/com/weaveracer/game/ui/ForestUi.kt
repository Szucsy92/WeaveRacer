/*
 * Weave Racer - ui/ForestUi.kt
 * The Jetpack Compose UI in the original glass style: menu, HUD, pause, settings, developer settings, the riddle.
 */
package com.weaveracer.game.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.content.pm.PackageInfoCompat
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.weaveracer.game.GameEngine
import com.weaveracer.game.UiState
import com.weaveracer.game.RaceHud
import com.weaveracer.game.data.DEFAULT_DAY_GATES
import com.weaveracer.game.data.DEFAULT_TREES
import com.weaveracer.game.data.Settings
import com.weaveracer.game.gl.FX_MAX
import com.weaveracer.game.gl.FX_MIN
import com.weaveracer.game.gl.FX_NEUTRAL
import com.weaveracer.game.gl.PerfStatus
import com.weaveracer.game.gl.GlassState
import com.weaveracer.game.gl.GameView
import com.weaveracer.game.input.TOUCH_ANCHOR_SLACK
import com.weaveracer.game.input.TOUCH_FULL_DRAG_DP
import com.weaveracer.game.input.TouchFinger
import com.weaveracer.game.input.TouchHold
import com.weaveracer.game.net.FriendUi
import com.weaveracer.game.net.NetUi
import com.weaveracer.game.net.RaceNet
import com.weaveracer.game.net.RaceRules
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import com.weaveracer.game.sim.*
import com.weaveracer.game.world.CourseCatalog
import com.weaveracer.game.update.UpdateController
import com.weaveracer.game.update.UpdateState
import com.weaveracer.game.update.describeUpdateEvent
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot

// The forest palette and glass look from styles.css.
// oklch(0.94 .004 290), oklch(0.77 .015 290), oklch(0.36 .009 290 / .3), oklch(0.87 .01 290 / .2)
private val TextC = Color(0xFFEBEBEE)
private val Muted = Color(0xFFB4B3BD)
private val RiddleName = Color(0xD9D2CDA6)   // (85 % opaque, the body is 80 %) the riddle name: Muted's lightness, a dull yellow (hue 54, saturation ~25 %), a touch brighter so the bold reads
private val GlassC = Color(0x4D3D3C42)   // only used when no GL backdrop is available
private val Edge = Color(0x33D4D3DA)
private val Lit = Color(0x1AFFFFFF)
private val ChipEdge = Color(0x66FFFFFF)   // the frame of a chosen value

/** The effect pass blurs the picture behind the glass panels; panels report where they are through this. */
private val LocalGlass = staticCompositionLocalOf<GlassState?> { null }

class Actions(
    val setSound: (Boolean) -> Unit,
    val setMusic: (Boolean) -> Unit,
    val setHaptics: (Boolean) -> Unit,
    val setOrbColour: (Int) -> Unit,
    val setCameraView: (CameraView) -> Unit,
    val setTreeSway: (Boolean) -> Unit,
    val setTouch: (Boolean) -> Unit,
    val setAnyOrientation: (Boolean) -> Unit,
    val setDifficulty: (Difficulty) -> Unit,
    val setMode: (GameMode) -> Unit,
    val setMood: (ForestMood) -> Unit,
    val setChristmas: (ChristmasMode) -> Unit,
    val setTimeOfDay: (Float) -> Unit,
    val setFx: (String, Float) -> Unit,
    val setDev: (String, Float) -> Unit,
    val setRunLog: (Boolean) -> Unit,
    val runLogInfo: () -> String,
    val saveRunLog: () -> Unit,
    val clearRunLog: () -> Unit,
    val finish: () -> Unit,
    /** Opens the element viewer (developer settings, bottom tab). */
    val openGallery: () -> Unit,
)

@Composable
fun ForestApp(engine: GameEngine, gameView: GameView, actions: Actions, updates: UpdateController) {
    val ui by engine.ui.collectAsState()
    val density = LocalDensity.current.density
    var settingsOpen by remember { mutableStateOf(false) }
    var multiOpen by remember { mutableStateOf(false) }
    val net = engine.net
    val netUi by (net?.ui ?: NoNet).collectAsState()
    var fxDrag by remember { mutableStateOf<FxDrag?>(null) }
    val settingsNow by rememberUpdatedState(settingsOpen)
    val uiNow by rememberUpdatedState(ui)
    val s = ui.settings
    val running = ui.phase == Phase.AWAKENING || ui.phase == Phase.RUNNING
    val menu = ui.phase == Phase.MENU || ui.phase == Phase.FALLEN
    val paused = ui.pause == PauseState.PAUSED
    val inGallery = ui.gallery != null   // the element viewer: just the picture and its buttons

    BackHandler {
        when {
            ui.gallery != null -> engine.galleryOpen(null)
            settingsOpen -> settingsOpen = false
            multiOpen -> multiOpen = false
            running && ui.race?.net == true -> engine.exitToMenu()
            running && ui.pause == PauseState.NONE -> engine.pause()
            paused -> engine.resume()
            else -> actions.finish()
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = TextC, surface = Color(0xFF101A2C), onSurface = TextC)) {
      CompositionLocalProvider(LocalGlass provides engine.glass) {
        Box(
            Modifier
                .fillMaxSize()
                .onSizeChanged { engine.glass.rootWidthDp = it.width / density; engine.glass.rootHeightDp = it.height / density }
                .background(Color(0xFF282828))
                // Touch steering: the finger is a small joystick laid down where it touches; its drag from there steers either way, so one thumb on either side is enough (see TouchSteer).
                // The newest finger steers; if it lifts, an older one that is still down takes over. In the menu a tap starts the run and a
                // horizontal drag looks around. Anything a button handled is ignored.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Final)
                        if (uiNow.gallery != null) return@awaitEachGesture
                        val look = uiNow.phase == Phase.MENU || uiNow.phase == Phase.FALLEN || uiNow.pause == PauseState.PAUSED
                        val startX = down.position.x
                        var moved = false
                        // A run starts only from a real tap beside the panel: not from the strip above or below it, nor the screen edges (the status bar,
                        // the navigation bar and the back gesture live there), and not from a swipe or a long press.
                        val dp = density
                        val inStartZone = startTapZone(down.position.x, down.position.y, size.width.toFloat(), size.height.toFloat(), dp)
                        val downAt = down.uptimeMillis
                        var slop = false
                        var upAt = downAt
                        val fingers = LinkedHashMap<PointerId, TouchFinger>()
                        fun touchDown(c: PointerInputChange) { fingers[c.id] = TouchFinger(if (c.position.x < size.width / 2f) -1 else 1, c.position.x, c.uptimeMillis) }
                        fun apply(x: Float) {
                            if (look) {
                                val dx = x - startX
                                if (abs(dx) > 8f) moved = true
                                engine.touch = (-dx / 90f).coerceIn(-1f, 1f).toDouble()
                            } else if (uiNow.pause == PauseState.NONE) {
                                val f = fingers.values.lastOrNull()
                                // in the pod race the side a finger is on is the pedal (right: accelerator, left: brake), not a lean: it only steers by its drag
                                engine.touchHold = f?.let { TouchHold(if (engine.sim.mode.pod) 0 else it.side, it.dragDp(dp), it.since) }
                                engine.throttle = fingers.values.any { it.side > 0 }
                                engine.brake = fingers.values.any { it.side < 0 }
                            }
                        }
                        touchDown(down)
                        apply(down.position.x)
                        while (true) {
                            val ev = awaitPointerEvent(PointerEventPass.Final)
                            val c = ev.changes.firstOrNull() ?: break
                            if (ev.changes.size > 1) slop = true
                            if (hypot(c.position.x - down.position.x, c.position.y - down.position.y) > 12f * dp) slop = true
                            upAt = c.uptimeMillis
                            for (e in ev.changes) {
                                val f = fingers[e.id]
                                if (!e.pressed) fingers.remove(e.id)
                                else if (f != null) f.move(e.position.x, TOUCH_FULL_DRAG_DP * TOUCH_ANCHOR_SLACK * dp)
                                else if (!e.previousPressed && !e.isConsumed) touchDown(e)
                            }
                            if (ev.changes.none { it.pressed }) break
                            apply(c.position.x)
                        }
                        engine.touchHold = null
                        engine.throttle = false; engine.brake = false
                        engine.touch = 0.0
                        if (look && inStartZone && !slop && upAt - downAt <= 450L && !moved && uiNow.phase.let { it == Phase.MENU || it == Phase.FALLEN } && uiNow.pause == PauseState.NONE && !settingsNow) engine.start()
                    }
                },
        ) {
            AndroidView(factory = { gameView }, modifier = Modifier.fillMaxSize())

            val power = ui.power ?: ui.leavingPower
            if (power != null) PowerFrame(power, active = ui.power != null)

            // (the settings panel reaches up to where the HUD is: with it open the HUD is not shown, so the two never overlap)
            if (!inGallery && !settingsOpen && (running || ui.phase == Phase.FALLING)) { val r = ui.race; if (r != null) RaceHudView(r) else Hud(ui) }
            if (!inGallery && !settingsOpen && running && ui.pause == PauseState.NONE && ui.settings.mode == GameMode.FOLLOW) OrbCompass(engine)
            if (!inGallery && !settingsOpen && running && ui.pause == PauseState.NONE && ui.race?.net != true) PauseButton(hits = ui.hits, onClick = engine::pause)
            // (a race with friends: no pause; the back button leaves it)
            if (!inGallery && running && ui.race?.net == true) LeaveButton(onClick = engine::exitToMenu)
            val panel = when { inGallery -> null; settingsOpen -> PanelKind.SETTINGS; menu && multiOpen && net != null -> PanelKind.MULTI; menu -> PanelKind.MENU; paused -> PanelKind.PAUSE; else -> null }
            PanelHost(
                panel, ui, actions, updates, fxDrag, { fxDrag = it },
                onSettings = { settingsOpen = true }, onCloseSettings = { settingsOpen = false; multiOpen = false },
                net = net, netUi = netUi, onMulti = { multiOpen = true }, onCourse = engine::showCourse,
                onResume = engine::resume, onExit = { settingsOpen = false; engine.exitToMenu() },
            )
            // The riddle in the bottom left corner: only while the menu is what the player sees (not in the settings, not in the gallery).
            // an invite from a friend, and the moment a race with friends starts: over everything but a running race
            if (net != null && !inGallery && !running) { InviteCard(netUi, net); StartsIn(netUi) }
            FxReadout(fxDrag)
            ui.gallery?.let { GalleryOverlay(engine, it) { engine.galleryOpen(null) } }
        }
      }
    }
}

/**
 * Where a tap may start a run: beside the centred panel (so not the strip above and below it), clear of the screen edges (back gesture) and of the top and
 * bottom 15% (status bar, navigation bar, their swipes). [density] converts the dp margins.
 */
internal fun startTapZone(x: Float, y: Float, w: Float, h: Float, density: Float): Boolean {
    val edge = 24f * density   // (2.7.3: anywhere clear of the edges and the top and bottom bands: the panel is wide now, and a button or a swipe has taken its own touch already)
    return x > edge && x < w - edge && y > h * 0.15f && y < h * 0.85f
}

// ---- glass pieces ------------------------------------------------------------------------------

/** The frosted card. [alpha] fades it (and the GL backdrop blur behind it) in and out; its size follows the content. */
@Composable
private fun Glass(alpha: Float, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val glass = LocalGlass.current
    val density = LocalDensity.current.density
    val shape = RoundedCornerShape(10.dp)
    val alphaNow by rememberUpdatedState(alpha)
    val bounds = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    // The GL pass draws backdrop-filter blur(20px) saturate(70%) and the shadow. The rectangle is handed over straight
    // from layout, every frame it changes, so the blurred glass keeps up with the border while the card morphs.
    fun publish() {
        val b = bounds[0]
        glass?.set(0, if (b == null) null else GlassState.Panel(b.left / density, b.top / density, b.right / density, b.bottom / density, 20f, .7f, true, alphaNow))
    }
    SideEffect { publish() }
    DisposableEffect(Unit) { onDispose { glass?.set(0, null) } }
    Column(
        modifier
            .graphicsLayer { this.alpha = alpha }
            .onGloballyPositioned { bounds[0] = it.boundsInRoot(); publish() }
            .clip(shape)
            .then(if (glass == null) Modifier.background(GlassC) else Modifier)
            .border(1.dp, Edge, shape)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** A floating readout of the effect being adjusted (the card is nearly invisible meanwhile). */
@Composable
private fun FxReadout(drag: FxDrag?) {
    var last by remember { mutableStateOf(FxDrag("", 0f)) }
    SideEffect { if (drag != null) last = drag }
    val a by animateFloatAsState(if (drag != null) 1f else 0f, tween(if (drag != null) 120 else 300), label = "readout")
    if (a <= 0.01f) return
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(bottom = 28.dp), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.graphicsLayer { alpha = a }.clip(shape).background(Color(0xB30E0E14)).border(1.dp, Edge, shape).padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("${last.label}   ${fxWord(last.value)}", color = TextC, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(7.dp))
            Box(Modifier.width(170.dp).height(3.dp).background(Edge)) {
                val amount = (last.value / 100f).coerceIn(-1f, 1f)
                Box(Modifier.fillMaxHeight().fillMaxWidth(abs(amount)).align(if (amount < 0f) Alignment.CenterStart else Alignment.CenterEnd).background(TextC))
            }
        }
    }
}

/** What the player is dragging in the graphics fine-tuning right now. */
private data class FxDrag(val label: String, val value: Float)

private enum class PanelKind { MENU, PAUSE, SETTINGS, MULTI }

/** (no multiplayer: an empty state to show) */
private val NoNet = kotlinx.coroutines.flow.MutableStateFlow(NetUi())

/**
 * One card for the menu, the pause menu and the settings. Switching between them morphs the card (its size glides to
 * the new content, an accordion), while the old content blurs and fades out and the new one blurs in.
 */
@Composable
private fun PanelHost(
    kind: PanelKind?, ui: UiState, a: Actions, updates: UpdateController, fxDrag: FxDrag?, onFxDrag: (FxDrag?) -> Unit,
    onSettings: () -> Unit, onCloseSettings: () -> Unit, onResume: () -> Unit, onExit: () -> Unit,
    net: RaceNet?, netUi: NetUi, onMulti: () -> Unit, onCourse: (Int) -> Unit,
) {
    val ease = CubicBezierEasing(.25f, .1f, .25f, 1f)
    val arrive = remember { Animatable(0f) }
    LaunchedEffect(kind != null) { arrive.animateTo(if (kind != null) 1f else 0f, tween(if (kind != null) 700 else 260, easing = ease)) }
    // While the card fades out, keep showing what it last held.
    var last by remember { mutableStateOf(PanelKind.MENU) }
    SideEffect { if (kind != null) last = kind }
    val target = kind ?: last
    if (kind == null && arrive.value <= 0.002f) return
    val noRipple = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    // While an effect slider is being dragged the card all but disappears, so the picture can be judged.
    val dim by animateFloatAsState(if (fxDrag != null && kind == PanelKind.SETTINGS) .07f else 1f, tween(if (fxDrag != null) 140 else 380, easing = FastOutSlowInEasing), label = "dim")
    Box(
        Modifier.fillMaxSize().safeDrawingPadding().padding(18.dp)
            .then(if (kind == PanelKind.SETTINGS || kind == PanelKind.MULTI) Modifier.clickable(indication = null, interactionSource = noRipple, onClick = onCloseSettings) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Glass(
            arrive.value * dim,
            // Taps inside the settings must not reach the "tap outside to close" layer.
            if (target == PanelKind.SETTINGS || target == PanelKind.MULTI) Modifier.clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {} else Modifier,
        ) {
            AnimatedContent(
                targetState = target,
                transitionSpec = {
                    (fadeIn(tween(280, delayMillis = 140)) togetherWith fadeOut(tween(170)))
                        .using(SizeTransform(clip = false) { _, _ -> tween(420, easing = FastOutSlowInEasing) })
                },
                label = "panel",
            ) { k ->
                val blurRadius by transition.animateDp(label = "blur", transitionSpec = { tween(320) }) { if (it == EnterExitState.Visible) 0.dp else 14.dp }
                Box(Modifier.blur(blurRadius, BlurredEdgeTreatment.Unbounded)) {
                    when (k) {
                        PanelKind.MENU -> MenuContent(ui, a, updates, onSettings, onMulti = if (net != null) onMulti else null, onCourse = onCourse)
                        PanelKind.MULTI -> if (net != null) MultiContent(netUi, net, ui.settings.difficulty, ui.settings.mode == GameMode.RIDE, onCloseSettings)
                        PanelKind.PAUSE -> PauseContent(onResume, onSettings, onExit)
                        PanelKind.SETTINGS -> SettingsContent(ui, a, onCloseSettings, onFxDrag)
                    }
                }
            }
        }
    }
}

@Composable
private fun Title(text: String) {
    val density = LocalDensity.current.density
    // .forest-title::before / ::after: a purple and a green copy that flicker sideways for a moment every 3.4 s.
    val clock = rememberInfiniteTransition(label = "glitch").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(3400, easing = LinearEasing)), label = "t",
    )
    Box {
        Text(text, color = TextC, fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.44.sp)
        Text(
            text, color = Color(0xFF883CDB), fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.44.sp,
            modifier = Modifier.graphicsLayer {
                val t = clock.value
                alpha = if (t < .89f) 0f else if (t < .92f) .85f else if (t < .95f) .6f else 0f
                translationX = (if (t < .89f) 0f else if (t < .92f) 2f else if (t < .95f) -2f else 0f) * density
            },
        )
        Text(
            text, color = Color(0xFF24D975), fontSize = 18.sp, fontWeight = FontWeight.Medium, letterSpacing = 1.44.sp,
            modifier = Modifier.graphicsLayer {
                val t = clock.value
                alpha = if (t < .90f) 0f else if (t < .93f) .8f else if (t < .96f) .55f else 0f
                translationX = (if (t < .90f) 0f else if (t < .93f) -2f else if (t < .96f) 2f else 0f) * density
            },
        )
    }
}

@Composable
private fun IconBtn(label: String, onClick: () -> Unit) {
    Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = Muted, fontSize = 16.sp)
    }
}

@Composable
private fun Hud(ui: UiState) {
    val density = LocalDensity.current.density
    // text-shadow: 0 1px 14px oklch(0.1 0.01 290 / 0.6)
    val shadow = Shadow(Color(0x99030306), Offset(0f, density), 14f * density)
    val big = TextStyle(shadow = shadow, fontFeatureSettings = "tnum")
    val small = TextStyle(shadow = shadow)
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(top = 4.dp)) {
        Row(Modifier.align(Alignment.TopCenter), verticalAlignment = Alignment.Bottom) {
            Text("${ui.distance}", color = TextC, fontSize = 26.sp, fontWeight = FontWeight.Light, letterSpacing = 1.04.sp, style = big)
            Text("m", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp), style = small)
            ui.secretCount?.let {
                val best = if (ui.bestSecrets > 0) " · best ${ui.bestSecrets}" else ""
                Text(" · $it ${if (it == 1) "secret" else "secrets"}$best", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp), style = small)
            }
            // Follow mode: the catches of this run and of all runs, always shown
            ui.catchCount?.let {
                Text(" · $it ${if (it == 1) "catch" else "catches"} · ${ui.totalCatches} total", color = Color(0xFFFFE81A), fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 4.dp), style = small)
            }
        }
    }
}

/**
 * Follow mode: a red glow on the screen's edge points to the orb like a compass, and slides round the screen with the orb's bearing
 * (forward is up): along the top while it is ahead, down the left or right edge when it is beside you, into the bottom corner when it
 * is behind-left / behind-right and along the bottom when it is straight behind. It shows when the orb is out of the picture; fainter,
 * along the top edge, also when the orb is in view but far (nearly lost). Stronger the nearer the orb is to being lost (FOLLOW_FAIL).
 */
@Composable
private fun OrbCompass(engine: GameEngine) {
    var on by remember { mutableStateOf(false) }
    var bearing by remember { mutableStateOf(0f) }
    var gap by remember { mutableStateOf(0f) }
    LaunchedEffect(engine) {
        var last = 0L
        var wasOn = false
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceAtMost(0.1f)
                last = now
                val live = engine.orbHintOn
                val raw = engine.orbBearing.toFloat()
                if (!live || !wasOn) bearing = raw
                else {
                    // Smoothed along the shortest way round, so it never jumps when the orb passes straight behind.
                    var d = raw - bearing
                    while (d > kotlin.math.PI.toFloat()) d -= 2f * kotlin.math.PI.toFloat()
                    while (d < -kotlin.math.PI.toFloat()) d += 2f * kotlin.math.PI.toFloat()
                    bearing += d * minOf(1f, dt * 12f)
                }
                wasOn = live
                on = live; gap = engine.orbGap.toFloat()
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val aspect = maxWidth.value / maxHeight.value
        // The renderer's field of view is 72 degrees vertical: the half-angle across the screen follows from the aspect ratio.
        val halfH = kotlin.math.atan(kotlin.math.tan(Math.toRadians(36.0)) * aspect).toFloat()
        val beyond = abs(bearing) - halfH                       // rad past the screen edge (< 0: still in view)
        val off = if (on) ((beyond + 0.12f) / 0.35f).coerceIn(0f, 1f) else 0f
        val danger = ((gap - FOLLOW_GAP.toFloat()) / (FOLLOW_FAIL.toFloat() - FOLLOW_GAP.toFloat())).coerceIn(0f, 1f)
        val warnFrom = FOLLOW_GAP.toFloat() + 9f     // where the orb is already slowing for the runner (see stepFollowOrb); full strength at the point it is lost
        val warn = if (on) ((gap - warnFrom) / (FOLLOW_FAIL.toFloat() - warnFrom)).coerceIn(0f, 1f) * 0.75f else 0f   // in view but far: a marker on the top edge
        val target = maxOf(off * (0.75f + 0.25f * danger), warn * (1f - off))
        val glow by animateFloatAsState(target, tween(140), label = "orbGlow")
        Box(Modifier.fillMaxSize().drawBehind {
            if (glow > 0.01f) orbGlow(glow, bearing, halfH)
        })
    }
}

/**
 * One soft red glow centred on the screen's outline, where the orb's bearing points: its place runs round the left half of the outline
 * (top centre, top-left corner, left middle, bottom-left corner, bottom centre) and is mirrored for the right. It is stretched along the
 * edge it sits on and round in the corners, so it fills a corner when the orb is diagonal. [alpha] 0..1.
 */
private fun DrawScope.orbGlow(alpha: Float, bearing: Float, halfH: Float) {
    val w = size.width; val h = size.height
    val b = abs(bearing)
    val pi = kotlin.math.PI.toFloat()
    val b1 = 0.6f * halfH      // ahead and a little to the side: top edge up to the corner
    val b3 = 2.356f            // 135 degrees: behind-left / behind-right is the bottom corner
    var x: Float
    val y: Float
    when {
        b <= b1 -> { x = w / 2f - (w / 2f) * (b / b1); y = 0f }                                   // top centre -> top-left corner
        b <= halfH -> { x = 0f; y = (h / 2f) * ((b - b1) / (halfH - b1)) }                        // corner -> left middle (the edge of the view)
        b <= b3 -> { x = 0f; y = h / 2f + (h / 2f) * ((b - halfH) / (b3 - halfH)) }               // left middle -> bottom-left corner
        else -> { x = (w / 2f) * ((b - b3) / (pi - b3)); y = h }                                  // bottom-left corner -> bottom centre
    }
    if (bearing < 0f) x = w - x
    val toSide = minOf(x, w - x)
    val toTop = minOf(y, h - y)
    var sx = 1f
    var sy = 1f
    if (toSide < toTop) sy = 1f + 1.4f * (toTop / (0.25f * h)).coerceIn(0f, 1f)   // on a side edge: stretched up and down
    else sx = 1f + 1.4f * (toSide / (0.25f * w)).coerceIn(0f, 1f)                 // on the top or bottom: stretched across
    val r = 0.5f * h
    val c = Offset(x, y)
    val red = Color(0xFFFF3B30)
    withTransform({ scale(sx, sy, c) }) {
        // A wide soft body and a tighter, brighter core on the edge itself.
        drawCircle(
            Brush.radialGradient(
                0f to red.copy(alpha = .75f * alpha), .3f to red.copy(alpha = .45f * alpha),
                .65f to red.copy(alpha = .18f * alpha), 1f to Color.Transparent,
                center = c, radius = r,
            ),
            radius = r, center = c,
        )
        drawCircle(
            Brush.radialGradient(
                0f to Color(0xFFFF8A80).copy(alpha = .65f * alpha), 1f to Color.Transparent,
                center = c, radius = r * 0.3f,
            ),
            radius = r * 0.3f, center = c,
        )
    }
}

@Composable
private fun PauseButton(hits: Int, onClick: () -> Unit) {
    val glass = LocalGlass.current
    val density = LocalDensity.current.density
    var bounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val b = bounds
    SideEffect {
        // .forest-pause: backdrop-filter: blur(8px), opacity .45 (the GL pass applies both).
        glass?.set(1, if (b == null) null else GlassState.Panel(b.left / density, b.top / density, b.right / density, b.bottom / density, 8f, 1f, false, .45f))
    }
    DisposableEffect(Unit) { onDispose { glass?.set(1, null) } }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 12.dp, top = 6.dp)) {
        Box(
            Modifier.align(Alignment.TopStart).size(40.dp).alpha(.45f)
                .onGloballyPositioned { bounds = it.boundsInRoot() }
                .clip(RoundedCornerShape(10.dp))
                .then(if (glass == null) Modifier.background(GlassC) else Modifier)
                .border(1.dp, Edge, RoundedCornerShape(10.dp)).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(2) { Box(Modifier.size(width = 4.dp, height = 15.dp).clip(RoundedCornerShape(1.dp)).background(TextC)) }
            }
        }
        HitOutline(hits, Modifier.align(Alignment.TopStart).size(40.dp))
    }
}

private val HitRed = Color(0xFFFF4A44)

/**
 * The tree hits, kept quiet: the pause button's thin outline fills in red, a quarter of its length per hit (bottom, left,
 * top, right), so the fourth hit closes the frame and the next one is the last. It is one continuous line that draws itself
 * on round the button (no joints), with a soft glow; no number, nothing else on the screen.
 */
@Composable
private fun HitOutline(hits: Int, modifier: Modifier) {
    val shown = hits.coerceIn(0, 4)
    val fill = remember { Animatable(shown / 4f) }   // starts at the present count: coming back from the pause menu plays nothing again
    LaunchedEffect(shown) {
        if (shown == 0) fill.snapTo(0f) else fill.animateTo(shown / 4f, tween(520, easing = FastOutSlowInEasing))
    }
    Box(modifier.drawBehind {
        val f = fill.value
        if (f <= 0.001f) return@drawBehind
        val i = .5.dp.toPx()   // the button's 1 dp edge is drawn inside its bounds: the red line sits exactly on it
        val r = 10.dp.toPx() - i
        val l = i; val t = i; val rt = size.width - i; val b = size.height - i
        // One closed path from the bottom-right corner's middle: along the bottom, up the left, along the top, down the right.
        val path = Path().apply {
            arcTo(Rect(rt - 2 * r, b - 2 * r, rt, b), 45f, 45f, true)
            lineTo(l + r, b)
            arcTo(Rect(l, b - 2 * r, l + 2 * r, b), 90f, 90f, false)
            lineTo(l, t + r)
            arcTo(Rect(l, t, l + 2 * r, t + 2 * r), 180f, 90f, false)
            lineTo(rt - r, t)
            arcTo(Rect(rt - 2 * r, t, rt, t + 2 * r), 270f, 90f, false)
            lineTo(rt, b - r)
            arcTo(Rect(rt - 2 * r, b - 2 * r, rt, b), 0f, 45f, false)
            close()
        }
        val line = if (f >= .999f) path else Path().also {
            val m = PathMeasure().apply { setPath(path, false) }
            m.getSegment(0f, m.length * f, it, true)
        }
        // Soft glow and the line itself: the same path twice, so nothing can break between them.
        drawPath(line, HitRed.copy(alpha = .28f), style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(line, HitRed.copy(alpha = .6f), style = Stroke(1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    })
}

/**
 * Every power-up: the same frame glowing inward from the screen outline (a flare on pickup that settles into a soft
 * pulse) plus a faint veil in the power-up's colour. Mirrors .forest-power-glow / .forest-power-veil.
 */
@Composable
private fun PowerFrame(type: PowerUpType, active: Boolean) {
    val c = when (type) { PowerUpType.FREEZER -> Color(0xFF1650FF); PowerUpType.GHOST -> Color(0xFF1EEA4A); PowerUpType.SHOCKWAVE -> Color(0xFFA818FF); PowerUpType.BOOST -> Color(0xFFFFE81A) }
    val density = LocalDensity.current.density
    val entry = remember { Animatable(0f) }
    val pulse = remember { Animatable(.55f) }
    val veilIn = remember { Animatable(0f) }
    LaunchedEffect(Unit) { veilIn.animateTo(1f, tween(600, easing = LinearOutSlowInEasing)) }
    LaunchedEffect(active, type) {
        if (active) {
            entry.snapTo(0f)
            entry.animateTo(1f, tween(700, easing = LinearOutSlowInEasing))
            pulse.snapTo(.55f)
            while (true) {
                pulse.animateTo(1f, tween(1700, easing = FastOutSlowInEasing))
                pulse.animateTo(.55f, tween(1700, easing = FastOutSlowInEasing))
            }
        }
    }
    // The ending is a slow, even fade for frame and veil alike.
    val fade by animateFloatAsState(if (active) 1f else 0f, tween(if (active) 0 else 1100, easing = FastOutSlowInEasing), label = "fade")
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = veilIn.value * fade }.background(c.copy(alpha = .10f)))
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer {
                    val e = entry.value
                    // forest-power-in: 0% (0, scale 1.14) -> 30% (1, scale 1) -> 100% (.55), then the pulse.
                    val a = if (e < 1f) (if (e < .3f) e / .3f else 1f - (e - .3f) / .7f * .45f) else pulse.value
                    alpha = a * fade
                    val sc = if (e < .3f) 1.14f - .14f * (e / .3f) else 1f
                    scaleX = sc; scaleY = sc
                }
                .drawBehind { frameGlow(c, density) },
        )
    }
}

private fun erf(x: Float): Float {
    val t = 1f / (1f + 0.3275911f * abs(x))
    val y = 1f - (((((1.061405429f * t - 1.453152027f) * t) + 1.421413741f) * t - 0.284496736f) * t + 0.254829592f) * t * exp(-x * x)
    return if (x >= 0f) y else -y
}
private fun phi(x: Float) = 0.5f * (1f + erf(x / 1.41421356f))

/** box-shadow: inset 0 0 90px 18px (colour @ 38%), inset 0 0 6px 1px (white @ 45%): a soft frame from the edges. */
private fun DrawScope.frameGlow(c: Color, d: Float) {
    fun bands(reachDp: Float, dists: FloatArray, alphaAt: (Float) -> Float, color: Color) {
        val reach = reachDp * d
        val stops = Array(dists.size) { i -> (dists[i] / reachDp) to color.copy(alpha = alphaAt(dists[i]).coerceIn(0f, 1f)) }
        drawRect(Brush.verticalGradient(*stops, startY = 0f, endY = reach), Offset(0f, 0f), Size(size.width, reach))
        drawRect(Brush.verticalGradient(*stops, startY = size.height, endY = size.height - reach), Offset(0f, size.height - reach), Size(size.width, reach))
        drawRect(Brush.horizontalGradient(*stops, startX = 0f, endX = reach), Offset(0f, 0f), Size(reach, size.height))
        drawRect(Brush.horizontalGradient(*stops, startX = size.width, endX = size.width - reach), Offset(size.width - reach, 0f), Size(reach, size.height))
    }
    bands(165f, floatArrayOf(0f, 12f, 24f, 40f, 60f, 80f, 105f, 135f, 165f), { x -> .38f * (1f - phi((x - 18f) / 45f)) }, c)
    bands(14f, floatArrayOf(0f, 1f, 2f, 3.5f, 5f, 7f, 10f, 14f), { x -> .45f * (1f - phi((x - 1f) / 3f)) }, Color.White)
}

@Composable
private fun MenuContent(ui: UiState, a: Actions, updates: UpdateController, onSettings: () -> Unit, onMulti: (() -> Unit)?, onCourse: (Int) -> Unit) {
    val s = ui.settings
    // (2.7.2) no free ride for now: the menu is the race's alone, in two columns so it all fits the landscape screen with no scrolling
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Title(if (ui.phase == Phase.FALLEN) "tap and race again!" else "tap and race!") }
            IconBtn("⚙", onSettings)
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                val rh = ui.race
                // after a race: where everyone came in; else the last race, the record and the fastest lap
                if (rh != null && rh.finished && rh.board.size > 1) ResultBoard(rh.board)
                else if (rh != null) {
                    val last = if (rh.finished) rh.finishTime else if (s.raceLastMs > 0) s.raceLastMs / 1000.0 else -1.0
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimeScore("Last", last, Modifier.weight(1f))
                        TimeScore("Record", rh.recordTime, Modifier.weight(1f))
                        if (rh.laps > 1) TimeScore("Best lap", rh.recordLap, Modifier.weight(1f))
                    }
                }
                UpdateBanner(updates)
                Spacer(Modifier.height(8.dp))
                Seg(listOf(Difficulty.EASY to "Easy", Difficulty.NORMAL to "Normal", Difficulty.HARD to "Hard"), s.difficulty, a.setDifficulty, fill = true, widthFraction = 1f)
                Text(
                    "Swipe to choose a course. Three computer orbs race against you. Tap anywhere else to start.",
                    color = Muted, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
                )
                if (onMulti != null) Pill("Multiplayer  ›", on = true, onClick = onMulti)
            }
            CourseCarousel(Modifier.weight(1.15f), onCourse)   // the courses as cards: the one on show is raced
        }
    }
}

/** The result of a race: the places, the names, the times (or "racing…" / "out"). */
@Composable
private fun ResultBoard(board: List<Standing>) {
    Column(Modifier.fillMaxWidth()) {
        for (b in board) Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${b.place}.", color = Muted, fontSize = 13.sp, modifier = Modifier.width(26.dp))
            Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(podColour(b.colour)))
            Text(b.name, color = if (b.me) TextC else Muted, fontSize = 13.sp, fontWeight = if (b.me) FontWeight.Medium else FontWeight.Normal,
                modifier = Modifier.weight(1f).padding(start = 8.dp), maxLines = 1)
            Text(if (b.out) "out" else if (b.finishTime < 0) "racing…" else raceClock(b.finishTime), color = TextC, fontSize = 13.sp,
                style = TextStyle(fontFeatureSettings = "tnum"))
        }
    }
}

/** An orb's colour on screen (0 until 5: ui.OrbChoice). */
private fun podColour(k: Int): Color = Color(0xFF000000.toInt() or OrbChoice.rgb(k.mod(OrbChoice.COUNT)))

/** The five colours an orb can have, as round swatches: the chosen one has a bright ring. */
@Composable
private fun OrbPicker(selected: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (i in 0 until OrbChoice.COUNT) {
            val on = i == selected
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(15.dp)).background(podColour(i))
                    .border(if (on) 2.dp else 1.dp, if (on) TextC else Edge, RoundedCornerShape(15.dp))
                    .clickable { onPick(i) },
            )
        }
    }
}

/** A one-line text field in the card's style. */
@Composable
private fun Field(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Box(modifier.heightIn(min = 34.dp).clip(shape).background(Color(0x14FFFFFF)).border(1.dp, Edge, shape).padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text(hint, color = Muted.copy(alpha = .6f), fontSize = 12.sp, maxLines = 1)
        BasicTextField(value, onChange, singleLine = true, textStyle = TextStyle(color = TextC, fontSize = 12.sp), cursorBrush = SolidColor(TextC),
            modifier = Modifier.fillMaxWidth())
    }
}

/**
 * The multiplayer: your name, your link to share, adding a friend (paste their link or message), your friends (a green dot: online
 * now), and an invite to the ones you tick, with the difficulty of the menu. While you host: who said yes or no, and Start / Cancel;
 * having said yes: waiting for the host's start.
 */
@Composable
private fun MultiContent(n: NetUi, net: RaceNet, difficulty: Difficulty, ride: Boolean, onClose: () -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(n.name) }
    var paste by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var hint by remember { mutableStateOf<String?>(null) }
    Column(Modifier.widthIn(max = 344.dp).fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Title("multiplayer") }
            IconBtn("✕", onClose)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(name, { name = it.take(20); net.setName(it) }, "Your name", Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Pill("Share my link", on = false) {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, net.shareMessage())
                context.startActivity(android.content.Intent.createChooser(send, "Send your Weave Racer link"))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Field(paste, { paste = it }, "Paste a friend's link or message", Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Pill("Add", on = false, enabled = paste.isNotBlank()) {
                hint = if (net.addFriend(paste)) null else "There is no Weave Racer link or code in that"
                if (hint == null) paste = ""
            }
        }
        Spacer(Modifier.height(10.dp))
        if (n.friends.isEmpty()) Text("No friends yet: send them your link, or add theirs.", color = Muted, fontSize = 11.sp)
        Column(Modifier.heightIn(max = 150.dp).verticalScroll(rememberScrollState())) {
            for (f in n.friends) FriendRow(f, f.code in picked, { picked = if (f.code in picked) picked - f.code else picked + f.code }) {
                net.removeFriend(f.code); picked = picked - f.code
            }
        }
        Spacer(Modifier.height(10.dp))
        val host = n.hosting
        when {
            host != null -> {
                Text("Invited: ${host.invited.joinToString()}", color = Muted, fontSize = 11.sp)
                Text("Yes: ${host.accepted.joinToString().ifEmpty { "—" }}   No: ${host.declined.joinToString().ifEmpty { "—" }}", color = TextC, fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("Start now", on = true, enabled = host.canStart) { net.startRace() }
                    Pill("Cancel", on = false) { net.cancel() }
                }
            }
            n.waiting != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(n.waiting, color = TextC, fontSize = 12.sp, modifier = Modifier.weight(1f))
                Pill("Cancel", on = false) { net.cancel() }
            }
            else -> Pill("${if (ride) "Ride together" else "Challenge"}${if (picked.isNotEmpty()) " (${picked.size})" else ""}  ·  ${difficulty.name.lowercase().replaceFirstChar { it.uppercase() }}", on = true, enabled = picked.isNotEmpty()) {
                val track = CourseCatalog.norm(CoursePick.index)   // (the course on the card)
                net.challenge(n.friends.filter { it.code in picked }.map { it.code }, RaceRules(CourseCatalog.specs[track].laps, difficulty.ordinal, if (ride) 0 else 1, track))
            }
        }
        (hint ?: n.message)?.let { Text(it, color = Color(0xFFEAFF40), fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp)) }
    }
}

/** One friend: online dot, name, ticked for the next invite, and a small cross to remove them. */
@Composable
private fun FriendRow(f: FriendUi, picked: Boolean, onPick: () -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (picked) Lit else Color.Transparent).clickable(onClick = onPick)
        .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(if (f.online) Color(0xFF7DFF6A) else Color(0x55FFFFFF)))
        Text(f.name, color = TextC, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 10.dp), maxLines = 1)
        Text(if (picked) "✓" else "", color = TextC, fontSize = 13.sp, modifier = Modifier.width(20.dp))
        Text("✕", color = Muted, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onRemove).padding(6.dp))
    }
}

/** A friend's invite: who, and the race; Accept / Decline. */
@Composable
private fun InviteCard(n: NetUi, net: RaceNet) {
    val v = n.incoming ?: return
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(top = 14.dp), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 344.dp).clip(shape).background(Color(0xE60E1420)).border(1.dp, ChipEdge, shape).padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            val diff = listOf("Easy", "Normal", "Hard").getOrElse(v.rules.difficulty) { "" }
            Text(if (v.rules.course == 0) "${v.fromName} wants to ride with you" else "${v.fromName} challenges you", color = TextC, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(if (v.rules.course == 0) "a free ride together · $diff" else CourseCatalog.specs[CourseCatalog.norm(v.rules.track)].let { c -> "${c.name} · ${if (c.laps > 1) "${c.laps} laps" else "one long run"} · $diff" }, color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Pill("Accept", on = true) { net.answer(true) }
                Pill("Decline", on = false) { net.answer(false) }
            }
        }
    }
}

/** The race with friends is set: the seconds to its start, big in the middle. */
@Composable
private fun StartsIn(n: NetUi) {
    val at = n.startsInMs ?: return
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(at) { while (true) { now = System.currentTimeMillis(); delay(100) } }
    val left = ((at - now) / 1000.0).coerceAtLeast(0.0)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("Race with friends starts in ${kotlin.math.ceil(left).toInt()}", color = TextC, fontSize = 22.sp, fontWeight = FontWeight.Light,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xB30E0E14)).padding(horizontal = 18.dp, vertical = 10.dp))
    }
}

/** In a race with friends: a small "leave" in the corner where the pause button would be (a race with friends cannot be paused). */
@Composable
private fun LeaveButton(onClick: () -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(start = 12.dp, top = 6.dp)) {
        Text("✕ leave", color = Muted, fontSize = 12.sp, modifier = Modifier.align(Alignment.TopStart).alpha(.6f).clip(RoundedCornerShape(8.dp))
            .border(1.dp, Edge, RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp))
    }
}

/**
 * A faint riddle bottom left, like the one-line mode descriptions but a little larger so it can be read: the name of a real phenomenon, a colon,
 * and a puzzle that does not say its own name. One riddle per appearance of the menu, [RIDDLE_DELAY_MS] after the menu panel has appeared:
 * it fades in slowly over [RIDDLE_WIPE_MS] and, at the same time, is turned in from the left like a page: a sharp edge sweeping to the right with only a narrow band of blurred
 * text just ahead of it ([RIDDLE_SOFT]); the rest of the text is not seen at all until the edge has reached it,
 * and when it has been turned in it glitches once for [RIDDLE_GLITCH_MS], with the purple and green copies of the "tap and run!" title.
 * It stays for [RIDDLE_EVERY_MS] (31 s, one second longer than it was); only if the player lingers that long does it fade away into blur where it stands and the next
 * one turn in. It leaves the menu the same way: fading into blur over the whole awakening when a run starts ([RIDDLE_START_OUT_MS], gone just before the run),
 * else over [RIDDLE_OUT_MS]. It never reaches onto the panel (see [riddleWidthDp]) and takes no touches (a tap beside the panel still starts the run).
 */
private const val RIDDLE_EVERY_MS = 31_000L
private const val RIDDLE_DELAY_MS = 250L   // after the menu panel has appeared
private const val RIDDLE_WIPE_MS = 2800   // the sweep and the fade-in take the same time: slowly
private const val RIDDLE_GLITCH_MS = 240   // the title's glitch: 7 % of its 3.4 s cycle
private const val RIDDLE_OUT_MS = 500
private const val RIDDLE_START_OUT_MS = 1100
private const val RIDDLE_BLUR_DP = 18f
private const val RIDDLE_SWAP_OUT_MS = 1000   // the old riddle blurs away in place, then the next one is turned in
private const val RIDDLE_SOFT = .28f         // how far ahead of the sharp edge the blurred text still shows (of the width): beyond it, nothing of the text is seen
private const val RIDDLE_EDGE = .12f         // the width of the crossfade from sharp to blurred at the edge

/**
 * Width of the riddle's column in dp, [areaDp] being the width of the safe area. The menu panel is centred and as wide as the 344 dp card plus its 18 dp margins
 * (380 dp, or the whole area when that is less). Where there is room beside it (a phone in landscape) the riddle is as wide as that room, so it never overlaps
 * the panel; where there is none (portrait) it sits under the panel, as wide as the screen allows.
 */
internal fun riddleWidthDp(areaDp: Float, panelDp: Float = 380f, startDp: Float = 22f, gapDp: Float = 14f, minBesideDp: Float = 110f): Float {
    val beside = (areaDp - minOf(areaDp, panelDp)) / 2f - startDp - gapDp
    return if (beside >= minBesideDp) minOf(beside, 230f) else (areaDp - startDp - 18f).coerceIn(0f, 300f)
}

@Composable
private fun MenuRiddle(show: Boolean, starting: Boolean) {
    val visible = remember { Animatable(0f) }   // 0 while hidden; the line itself turns in, so this only fades it OUT
    LaunchedEffect(show) {
        if (show) {
            delay(RIDDLE_DELAY_MS)
            visible.snapTo(1f)
        } else {
            visible.animateTo(0f, tween(if (starting) RIDDLE_START_OUT_MS else RIDDLE_OUT_MS, easing = FastOutSlowInEasing))
        }
    }
    if (!show && visible.value <= 0.002f) return   // leaves the composition, so the next time it is a fresh riddle
    RiddleText(show, visible.value)
}

@Composable
private fun RiddleText(show: Boolean, visible: Float) {
    var riddle by remember { mutableStateOf(RiddleDeck.shared.next()) }
    var first by remember { mutableStateOf(true) }
    val wipe = remember { Animatable(0f) }     // 0 not turned in yet .. 1 turned in
    val gone = remember { Animatable(0f) }     // 0 .. 1: fading away into blur in place
    val glitch = remember { Animatable(0f) }   // 0 .. 1 while the one glitch runs, otherwise it is idle
    LaunchedEffect(show) {
        if (!show) return@LaunchedEffect
        if (first) first = false else {          // the menu came back while the last one was still fading out
            riddle = RiddleDeck.shared.next(); wipe.snapTo(0f); gone.snapTo(0f); glitch.snapTo(0f)
        }
        delay(RIDDLE_DELAY_MS)
        while (true) {
            wipe.animateTo(1f, tween(RIDDLE_WIPE_MS, easing = LinearEasing))
            glitch.snapTo(0f)
            glitch.animateTo(1f, tween(RIDDLE_GLITCH_MS, easing = LinearEasing))
            delay(RIDDLE_EVERY_MS)
            gone.animateTo(1f, tween(RIDDLE_SWAP_OUT_MS, easing = FastOutSlowInEasing))
            riddle = RiddleDeck.shared.next(); wipe.snapTo(0f); gone.snapTo(0f); glitch.snapTo(0f)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val textWidth = riddleWidthDp(maxWidth.value).dp
        Box(
            Modifier.fillMaxSize()
                .blur((RIDDLE_BLUR_DP * (1f - visible)).dp, BlurredEdgeTreatment.Unbounded)
                .graphicsLayer { alpha = visible },
            contentAlignment = Alignment.BottomStart,
        ) {
            RiddleLine(riddle, wipe.value, gone.value, glitch.value, textWidth, Modifier.padding(start = 22.dp, bottom = 18.dp))
        }
    }
}

/**
 * One riddle, drawn as three layers: the sharp text left of the sweeping edge, the same text blurred in a band ahead of it (crossfading over [RIDDLE_EDGE]),
 * and nothing beyond; then, for one moment, the purple and green copies of the title's glitch. [gone] fades the whole line away into blur.
 */
@Composable
private fun RiddleLine(r: Pair<String, String>, wipe: Float, gone: Float, glitch: Float, width: Dp, modifier: Modifier) {
    val density = LocalDensity.current.density
    // The name is bold and, very faintly, a dull yellow: grey like the rest (the same lightness as Muted), leaning towards the yellow of the catch counter.
    val text = remember(r) {
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = RiddleName)) { append(r.first + ":") }
            append(" " + r.second)
        }
    }
    val plain = remember(r) {   // for the glitch copies: they carry their own colours
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(r.first + ":") }
            append(" " + r.second)
        }
    }
    val fadeIn = wipe * wipe * (3f - 2f * wipe)         // the whole line also brightens slowly with the sweep (smoothstep)
    val e = wipe * (1f + RIDDLE_SOFT) - RIDDLE_SOFT     // the sharp edge, as a fraction of the width: -soft (nothing yet) .. 1 (all of it)
    val ink = Muted.copy(alpha = .80f)
    val shadow = TextStyle(shadow = Shadow(Color.Black.copy(alpha = .60f), Offset(0f, 1f), 6f))
    Box(modifier.blur((RIDDLE_BLUR_DP * gone).dp, BlurredEdgeTreatment.Unbounded).graphicsLayer { alpha = (1f - gone) * fadeIn }) {
        Box(Modifier.maskX { x -> if (x <= e) 1f else if (x >= e + RIDDLE_EDGE) 0f else 1f - (x - e) / RIDDLE_EDGE }) {
            RiddleBody(text, ink, width, shadow)
        }
        if (wipe < 1f) {
            Box(Modifier.maskX { x ->
                if (x <= e) 0f else if (x < e + RIDDLE_EDGE) (x - e) / RIDDLE_EDGE
                else if (x < e + RIDDLE_SOFT) 1f - (x - e - RIDDLE_EDGE) / (RIDDLE_SOFT - RIDDLE_EDGE) else 0f
            }) {
                RiddleBody(text, ink, width, shadow, Modifier.blur(RIDDLE_BLUR_DP.dp, BlurredEdgeTreatment.Unbounded))
            }
        }
        if (glitch > 0f && glitch < 1f) {
            // The title's glitch (see Title), its 7 % window stretched over [glitch] 0 .. 1: purple first, then green, each jumping 2 dp one way and then the other.
            val g = glitch
            Box(Modifier.graphicsLayer {
                alpha = if (g < .4286f) .85f else if (g < .857f) .6f else 0f
                translationX = (if (g < .4286f) 2f else if (g < .857f) -2f else 0f) * density
            }) { RiddleBody(plain, Color(0xFF883CDB), width, TextStyle.Default) }
            Box(Modifier.graphicsLayer {
                alpha = if (g < .1429f) 0f else if (g < .5714f) .8f else .55f
                translationX = (if (g < .1429f) 0f else if (g < .5714f) -2f else 2f) * density
            }) { RiddleBody(plain, Color(0xFF24D975), width, TextStyle.Default) }
        }
    }
}

@Composable
private fun RiddleBody(text: AnnotatedString, color: Color, width: Dp, style: TextStyle, modifier: Modifier = Modifier) {
    Text(text, color = color, fontSize = 14.sp, lineHeight = 19.sp, style = style, modifier = modifier.width(width))
}

/** Shows this layer only where [profile] (0..1, over x = 0 .. 1 across its width) says so: a horizontal alpha mask, drawn on an offscreen layer. */
private fun Modifier.maskX(profile: (Float) -> Float): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val stops = Array(17) { i -> val x = i / 16f; x to Color.Black.copy(alpha = profile(x).coerceIn(0f, 1f)) }
        drawRect(Brush.horizontalGradient(*stops, startX = 0f, endX = size.width), blendMode = BlendMode.DstIn)
    }

@Composable
private fun TimeScore(label: String, seconds: Double, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, fontSize = 10.sp)
        Text(raceClock(seconds), color = TextC, fontSize = 20.sp, fontWeight = FontWeight.Light, style = TextStyle(fontFeatureSettings = "tnum"))
    }
}

/**
 * The Race mode's HUD: the lap (on a course of one long run: how much of it is done) and the race clock at the top, the last and best lap under it, the speed in big numbers at the bottom
 * (lemon while boosting), the countdown in the middle (3, 2, 1, GO) and the finish time once over the line.
 */
@Composable
private fun RaceHudView(r: RaceHud) {
    val density = LocalDensity.current.density
    val shadow = Shadow(Color(0x99030306), Offset(0f, density), 14f * density)
    val big = TextStyle(shadow = shadow, fontFeatureSettings = "tnum")
    val small = TextStyle(shadow = shadow)
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(top = 4.dp, bottom = 10.dp)) {
        if (!r.ride) Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(if (r.laps > 1) "LAP ${r.lap}/${r.laps}" else "${r.done} %", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp, bottom = 4.dp), style = small)
                Text(raceClock(r.time), color = TextC, fontSize = 26.sp, fontWeight = FontWeight.Light, letterSpacing = 1.04.sp, style = big)
            }
            if (r.lastLap > 0 && r.laps > 1) Text("last ${raceClock(r.lastLap)} · best ${raceClock(r.bestLap)}", color = Muted, fontSize = 11.sp, style = small)
        }
        // the place, and the others' order on the right (dot = their engine colour)
        if (r.board.size > 1 && !r.ride) Column(Modifier.align(Alignment.TopEnd).padding(end = 14.dp, top = 2.dp), horizontalAlignment = Alignment.End) {
            Text("P${r.place}/${r.board.size}", color = TextC, fontSize = 24.sp, fontWeight = FontWeight.Light, style = big)
            for (b in r.board.take(8)) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (b.out) "${b.name} · out" else b.name, color = if (b.me) TextC else Muted, fontSize = 11.sp, style = small, maxLines = 1,
                    fontWeight = if (b.me) FontWeight.Medium else FontWeight.Normal)
                Box(Modifier.padding(start = 6.dp).size(7.dp).clip(RoundedCornerShape(4.dp)).background(podColour(b.colour)))
            }
        }
        Row(Modifier.align(Alignment.BottomCenter), verticalAlignment = Alignment.Bottom) {
            Text("${r.kmh}", color = if (r.turbo) Color(0xFFEAFF40) else TextC, fontSize = 34.sp, fontWeight = FontWeight.Light, style = big)
            Text("km/h", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp), style = small)
        }
        val centre = when {
            r.finished -> "FINISH  ${raceClock(r.finishTime)}"
            r.countdown > 0 -> "${r.countdown}"
            r.time in 0.0..0.8 -> "GO!"
            else -> null
        }
        if (centre != null) Text(centre, color = if (r.finished) Color(0xFFEAFF40) else TextC, fontSize = if (r.finished) 30.sp else 64.sp, fontWeight = FontWeight.Light,
            modifier = Modifier.align(Alignment.Center), style = big)
        // 1.8.0: the name of the course, under the countdown and the GO
        if (!r.ride && (r.countdown > 0 || r.time in 0.0..2.5)) Text(RaceTrack.name.uppercase(), color = Muted, fontSize = 13.sp, letterSpacing = 3.sp,
            modifier = Modifier.align(Alignment.Center).padding(top = 84.dp), style = small)
    }
}

@Composable
private fun Score(label: String, value: Int, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = Muted, fontSize = 10.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Text("$value", color = TextC, fontSize = 24.sp, fontWeight = FontWeight.Light)
            Text("m", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(start = 4.dp, bottom = 3.dp))
        }
    }
}

@Composable
private fun PauseContent(onResume: () -> Unit, onSettings: () -> Unit, onExit: () -> Unit) {
    Row(Modifier.widthIn(max = 264.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onResume).padding(horizontal = 6.dp), contentAlignment = Alignment.CenterStart) { Title("resume") }
        Row(Modifier.padding(start = 10.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) { IconBtn("⚙", onSettings); IconBtn("✕", onExit) }
    }
}

// ---- settings ----------------------------------------------------------------------------------

@Composable
private fun SettingsContent(ui: UiState, a: Actions, onClose: () -> Unit, onFxDrag: (FxDrag?) -> Unit) {
    val s = ui.settings
    // Developer settings stay hidden until the version number at the bottom has been tapped five times.
    var devOpen by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    LaunchedEffect(devOpen) { if (devOpen) { delay(360); scroll.animateScrollTo(scroll.maxValue) } }   // after the list has grown
    Column(Modifier.widthIn(max = 320.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.align(Alignment.CenterStart)) { IconBtn("←", onClose) }
            Text("Settings", color = Muted, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.height(4.dp))
        Column(
            Modifier.heightIn(max = 340.dp)
                // mask-image: the list fades out over 26px at both ends.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val f = (26.dp.toPx() / size.height).coerceIn(0f, .5f)
                    drawRect(
                        Brush.verticalGradient(0f to Color.Transparent, f to Color.Black, (1f - f) to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                }
                .verticalScroll(scroll),
        ) {
            // Rows that open or close (the graphics fine-tuning) glide the list's height like an accordion.
            Column(Modifier.fillMaxWidth().animateContentSize(tween(320, easing = FastOutSlowInEasing))) {
                TimeOfDayRow(s, a)                  // Forest: the time-of-day slider and Auto
                GraphicsBlock(s, a, onFxDrag)
                SettingRow("Orb colour", "Others see it in a race with friends") { OrbPicker(s.orbColour, a.setOrbColour) }
                SettingRow("Camera", "Race: where the eye is") { Seg(listOf(CameraView.WOODLAND to "Woodland", CameraView.NEAR to "Close", CameraView.CHASE to "Far"), s.cameraView, a.setCameraView) }
                SettingRow("Controls") { Seg(listOf(false to "Tilt", true to "Touch"), s.touch, a.setTouch) }
                // Two switches (4.0.8): the sound effects and the forest music apart, so the game's sounds can stay while other music plays.
                SettingRow("Audio") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Pill("FX", s.sound) { a.setSound(!s.sound) }
                        Pill("Music", s.music) { a.setMusic(!s.music) }
                    }
                }
                SettingRow("Haptics") { OnOff(s.haptics, a.setHaptics) }
                VersionLine(onFiveTaps = { devOpen = true })
                if (devOpen) DeveloperBlock(s, a)
            }
        }
    }
}

/** The app's version at the very bottom of the settings. Five quick taps on it open the developer settings. */
@Composable
private fun VersionLine(onFiveTaps: () -> Unit) {
    val ctx = LocalContext.current
    val text = remember {
        try {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            "Version ${info.versionName} (build ${PackageInfoCompat.getLongVersionCode(info)})"
        } catch (_: Exception) { "Version" }
    }
    var taps by remember { mutableStateOf(0) }
    var last by remember { mutableStateOf(0L) }
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            text, color = TextC, fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp,
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                val now = System.currentTimeMillis()
                taps = if (now - last > 1500) 1 else taps + 1   // the taps must follow each other
                last = now
                if (taps >= 5) { taps = 0; onFiveTaps() }
            }.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** Developer settings (hidden behind the version number): the orientation, how often things occur (100% = as designed), the Xmas mode and the run log. */
@Composable
private fun DeveloperBlock(s: Settings, a: Actions) {
    Column(Modifier.fillMaxWidth()) {
        Text("Developer settings", color = Muted, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 12.dp))
        SettingRow("Orientation") { Seg(listOf(false to "Landscape", true to "Any"), s.anyOrientation, a.setAnyOrientation) }
        Text("Occurrence", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
        DevSlider("Freezer", s.dev.freezer) { a.setDev("freezer", it) }
        DevSlider("Ghost", s.dev.ghost) { a.setDev("ghost", it) }
        DevSlider("Shockwave", s.dev.shockwave) { a.setDev("shockwave", it) }
        DevSlider("Boost", s.dev.boost) { a.setDev("boost", it) }
        DevSlider("Day gates", s.dev.dayGates, max = 1000f) { a.setDev("daygates", it) }
        DevSlider("Survive gates", s.dev.surviveGates) { a.setDev("survivegates", it) }
        DevSlider("Black holes", s.dev.blackHoles) { a.setDev("blackholes", it) }
        DevSlider("Secrets", s.dev.secrets) { a.setDev("secrets", it) }
        DevSlider("Trees", s.dev.trees, max = 100f) { a.setDev("trees", it) }
        Text("Follow orb", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
        ColourSlider("Colour", s.dev.followColour) { a.setDev("followcolour", it) }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Text(
                "Reset to default", color = Muted, fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                    for (k in listOf("freezer", "ghost", "shockwave", "boost", "survivegates", "blackholes", "secrets")) a.setDev(k, 100f)
                    a.setDev("trees", DEFAULT_TREES)
                    a.setDev("daygates", DEFAULT_DAY_GATES)
                    a.setDev("followcolour", OrbColour.DEFAULT)
                }.padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
        SettingRow("Xmas mode", hint = "Auto: 24-31 December.") {
            Seg(listOf(ChristmasMode.AUTO to "Auto", ChristmasMode.ON to "On", ChristmasMode.OFF to "Off"), s.christmas, a.setChristmas)
        }
        // The diary of every run (with the Follow orb's track and his own way): off by default; switched on, it is saved as a .txt to send in.
        val logInfo by produceState(a.runLogInfo(), a) { while (true) { value = a.runLogInfo(); delay(1000) } }
        SettingRow("Run log", hint = if (s.runLog) logInfo else "Off: nothing is recorded.") { OnOff(s.runLog, a.setRunLog) }
        if (s.runLog) SettingRow("Log file") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Pill("Save .txt", false) { a.saveRunLog() }; Pill("Clear", false) { a.clearRunLog() } }
        }
        // The last tab: every element of the game on its own, drawn by the game's own shaders (no settings there, only the picture).
        SettingRow("Elements", hint = "The game's elements one by one, turn them round.") { Pill("Open", false) { a.openGallery() } }
    }
}

/**
 * An occurrence slider: 0% = never, 100% = as designed, up to [max] (300% unless given). The thumb is placed on a scale of its own
 * (4.1.2): 0-100% on the first third of the track and 100%-[max] on the rest, so every slider's 100% sits in one line, whatever its
 * top (the Day gates' 1000% put their 100% far left of the others). The values themselves are unchanged.
 */
@Composable
private fun DevSlider(label: String, value: Float, max: Float = 300f, onChange: (Float) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val v = (drag ?: value).coerceIn(0f, max)
    val third = 1f / 3f
    // (1.8.0: up to 100 the slider is linear over its whole length, so the Trees slider reaches both 0 and 100)
    fun toPos(x: Float) = if (max <= 100f) x / max else if (x <= 100f) x / 100f * third else third + (x - 100f) / (max - 100f) * (1f - third)
    fun toValue(p: Float) = if (max <= 100f) p * max else if (p <= third) p / third * 100f else 100f + (p - third) / (1f - third) * (max - 100f)
    Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextC, fontSize = 11.sp, modifier = Modifier.width(96.dp))
        Slider(
            value = toPos(v), onValueChange = { val x = toValue(it).coerceIn(0f, max); drag = x; onChange(x) }, onValueChangeFinished = { drag = null },
            valueRange = 0f..1f, modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = TextC, activeTrackColor = TextC, inactiveTrackColor = Edge),
        )
        Text("${v.toInt()}%", color = Muted, fontSize = 10.sp, modifier = Modifier.width(40.dp), textAlign = TextAlign.End)
    }
}

/**
 * The Follow orb's colour (4.2.0): a slider over the colour scale itself (ui.OrbColour: its own red round the wheel, then to white), and the
 * result beside it as a lit orb, live while dragging; the game draws the orb with it from the next frame. [value] is 0..100 %.
 */
@Composable
private fun ColourSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    val v = (drag ?: value).coerceIn(0f, 100f)
    val track = remember { OrbColour.stops(25).map { Color(0xFF000000.toInt() or it) } }
    val now = Color(0xFF000000.toInt() or OrbColour.rgb(v / 100f))
    Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextC, fontSize = 11.sp, modifier = Modifier.width(96.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Brush.horizontalGradient(track)))
            Slider(
                value = v / 100f, onValueChange = { val x = (it * 100f).coerceIn(0f, 100f); drag = x; onChange(x) }, onValueChangeFinished = { drag = null },
                valueRange = 0f..1f, modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(thumbColor = now, activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
            )
        }
        // the orb as it will look: lit from the upper left, darker at its rim
        Box(Modifier.width(40.dp), contentAlignment = Alignment.CenterEnd) {
            val rim = now.copy(red = now.red * .45f, green = now.green * .45f, blue = now.blue * .45f)
            Box(
                Modifier.size(24.dp).border(1.dp, Edge, RoundedCornerShape(12.dp)).drawBehind {
                    drawCircle(
                        Brush.radialGradient(
                            0f to Color.White.copy(alpha = .9f), .25f to now, 1f to rim,
                            center = androidx.compose.ui.geometry.Offset(size.width * .36f, size.height * .3f), radius = size.minDimension * .85f,
                        ),
                    )
                },
            )
        }
    }
}

/** Graphics: one tap-to-open row that holds three grouped, zero-centred sliders. */
@Composable
private fun GraphicsBlock(s: Settings, a: Actions, onDrag: (FxDrag?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Spacer(Modifier.height(7.dp))
        run {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable { open = !open }.padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Graphics", color = TextC, fontSize = 13.sp)
                Text(if (open) "▴" else "▾", color = Muted, fontSize = 11.sp)
            }
            AnimatedVisibility(
                visible = open,
                enter = expandVertically(tween(320, easing = FastOutSlowInEasing)) + fadeIn(tween(320)),
                exit = shrinkVertically(tween(260, easing = FastOutSlowInEasing)) + fadeOut(tween(160)),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    // The slider follows the contrast; the bloom rides along (it tops out at High, 150%, like everything else).
                    FxSlider("Image & contrast", fxOffset(s.fx.tone, s.fx.tone), onDrag) { value ->
                        val strength = fxStrength(value)
                        a.setFx("bloom", strength); a.setFx("tone", strength)
                    }
                    FxSlider("Light & atmosphere", fxOffset(s.fx.shadows, s.fx.shafts), onDrag) { value ->
                        val strength = fxStrength(value)
                        a.setFx("shadows", strength); a.setFx("shafts", strength)
                    }
                    FxSlider("DOF & motion blur", fxOffset(s.fx.dof, s.fx.motion), onDrag) { value ->
                        val strength = fxStrength(value)
                        a.setFx("dof", strength); a.setFx("motion", strength)
                    }
                    SettingRow("Tree sway", hint = "Wind in the treetops; off is a little lighter") { OnOff(s.treeSway, a.setTreeSway) }
                    // What the automatic scaler is doing: so an eased picture on a modest phone reads as intended, not as a fault.
                    val eased by produceState(false) { while (true) { value = PerfStatus.eased; delay(500) } }
                    Text(
                        if (eased) "Auto: eased a little to keep it smooth" else "Auto: full quality",
                        color = Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp),
                    )
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        Text(
                            "Reset", color = Muted, fontSize = 11.sp,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable {
                                for (k in listOf("bloom", "tone", "shadows", "shafts", "dof", "motion")) a.setFx(k, FX_NEUTRAL)
                            }.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * The centre (0) is Medium = FX_NEUTRAL (1 x); +100 is High (FX_MAX, 1.5 x). Downwards the strength falls with the square of the distance to
 * the end (-50 is a quarter), and -100 is exactly 0: the effect is off, and its passes are not run at all.
 */
internal fun fxStrength(offset: Float): Float {
    val o = offset.coerceIn(-100f, 100f) / 100f
    if (o < 0f) return FX_MIN + (FX_NEUTRAL - FX_MIN) * (1f + o) * (1f + o)
    return FX_NEUTRAL + o * (FX_MAX - FX_NEUTRAL)
}
internal fun fxOffset(first: Float, second: Float): Float {
    val m = (first + second) * .5f
    if (m < FX_NEUTRAL) return ((kotlin.math.sqrt(((m - FX_MIN) / (FX_NEUTRAL - FX_MIN)).coerceAtLeast(0f)) - 1f) * 100f).coerceIn(-100f, 0f)
    return ((m - FX_NEUTRAL) / (FX_MAX - FX_NEUTRAL) * 100f).coerceIn(0f, 100f)
}
/** The ends and the centre pull the thumb in, so Low, Medium and High are easy to hit. */
private fun fxSnap(raw: Float): Float = when {
    raw <= -94f -> -100f
    raw >= 94f -> 100f
    abs(raw) < 7f -> 0f
    else -> raw
}
private fun fxWord(v: Float): String = when {
    v <= -99f -> "Off"
    v >= 99f -> "High"
    v.toInt() == 0 -> "Medium"
    v > 0f -> "+${v.toInt()}%"
    else -> "${v.toInt()}%"
}

@Composable
private fun FxSlider(label: String, value: Float, onDrag: (FxDrag?) -> Unit, onChange: (Float) -> Unit) {
    var drag by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(Unit) { onDispose { onDrag(null) } }
    val v = (drag ?: value).coerceIn(-100f, 100f)
    Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextC, fontSize = 11.sp, modifier = Modifier.width(112.dp))
        Box(Modifier.weight(1f).height(34.dp).drawBehind {
            val x = size.width * .5f
            drawLine(Muted.copy(alpha = .9f), Offset(x, size.height * .5f - 4.dp.toPx()), Offset(x, size.height * .5f + 4.dp.toPx()), strokeWidth = 2.dp.toPx())
        }, contentAlignment = Alignment.Center) {
            Slider(
                value = v, onValueChange = { raw -> val s = fxSnap(raw); drag = s; onChange(s); onDrag(FxDrag(label, s)) }, onValueChangeFinished = { drag = null; onDrag(null) },
                valueRange = -100f..100f, modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(thumbColor = TextC, activeTrackColor = TextC, inactiveTrackColor = Edge),
            )
        }
        Text(fxWord(v), color = Muted, fontSize = 10.sp, modifier = Modifier.width(50.dp), textAlign = TextAlign.End)
    }
}

/** Time of day: a slider through night, dawn, day and dusk, with Auto (follow the clock) as a button beside it. */
@Composable
private fun TimeOfDayRow(s: Settings, a: Actions) {
    val auto = s.mood == ForestMood.AUTO
    var drag by remember { mutableStateOf<Float?>(null) }
    var clockPos by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(auto) {
        while (auto) {
            val now = java.util.Calendar.getInstance()
            clockPos = cyclePos(now.get(java.util.Calendar.HOUR_OF_DAY) + now.get(java.util.Calendar.MINUTE) / 60.0).toFloat()
            kotlinx.coroutines.delay(1000L)
        }
    }
    val v = drag ?: if (auto) clockPos else s.timeOfDay
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Spacer(Modifier.height(7.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Forest", color = TextC, fontSize = 13.sp)
            Pill("Auto", auto) { a.setMood(ForestMood.AUTO) }
        }
        Slider(
            value = v,
            onValueChange = {
                drag = it
                // Apply every pointer movement immediately so the rendered forest previews the exact position.
                a.setTimeOfDay(it)
            },
            onValueChangeFinished = { drag = null },
            valueRange = 0f..1f, modifier = Modifier.fillMaxWidth(),
            colors = SliderDefaults.colors(thumbColor = Color(0xFFFFC477), activeTrackColor = Color(0xFFFFA64D), inactiveTrackColor = Edge),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for (label in listOf("Night", "Dawn", "Day", "Dusk", "Night")) Text(label, color = Muted, fontSize = 10.sp)
        }
    }
}

@Composable
private fun SettingRow(label: String, hint: String? = null, control: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = TextC, fontSize = 13.sp)
            control()
        }
        if (hint != null) Text(hint, color = Muted.copy(alpha = .8f), fontSize = 10.sp)
    }
}

@Composable
private fun <T> Seg(items: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit, fill: Boolean = false, widthFraction: Float = 1f) {
    // No frame or dividers round the row: only the chosen value is marked, with its own rounded, framed chip.
    val track = RoundedCornerShape(11.dp)
    val chip = RoundedCornerShape(8.dp)
    Row((if (fill) Modifier.fillMaxWidth(widthFraction) else Modifier).clip(track).background(Color(0x0DFFFFFF)).padding(3.dp)) {
        for ((value, label) in items) {
            val on = value == selected
            Box(
                (if (fill) Modifier.weight(1f) else Modifier).heightIn(min = 34.dp).clip(chip)
                    .then(if (on) Modifier.background(Lit).border(1.dp, ChipEdge, chip) else Modifier.border(1.dp, Color.Transparent, chip))
                    .clickable { onPick(value) }.padding(horizontal = if (fill) 4.dp else 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = if (on) TextC else Muted, fontSize = 11.sp, fontWeight = if (on) FontWeight.Medium else FontWeight.Normal, textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun Pill(label: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        Modifier.widthIn(min = 52.dp).heightIn(min = 34.dp).alpha(if (enabled) 1f else .5f).clip(shape)
            .background(if (on) Lit else Color.Transparent)
            .border(1.dp, if (on) ChipEdge else Edge, shape)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (on) TextC else Muted, fontSize = 12.sp) }
}

@Composable
private fun OnOff(value: Boolean, onChange: (Boolean) -> Unit) = Pill(if (value) "On" else "Off", value) { onChange(!value) }

// ---- updates (the in-app OTA, same flow as the web build) ----------------------------------------

@Composable
private fun UpdateBanner(updates: UpdateController) {
    val pending by updates.pending.collectAsState()
    val ready by updates.ready.collectAsState()
    val event by updates.event.collectAsState()
    // "Later" hides it until the menu comes back (after a run) or the next start; a kept download is then offered again, not downloaded anew (4.0.7)
    var dismissed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    LaunchedEffect(event) { event?.let { if (it.state != UpdateState.PROGRESS) downloading = false } }
    if (dismissed || (pending == null && ready == null)) return
    val text = when {
        downloading -> event?.let { describeUpdateEvent(it) } ?: "Downloading…"
        event != null && event?.state != UpdateState.READY -> describeUpdateEvent(event!!)
        ready != null -> "Update downloaded. Install it now?"
        else -> "New update available!"
    }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = TextC, fontSize = 12.sp, modifier = Modifier.weight(1f, fill = false))
            if (!downloading) {
                val r = ready; val p = pending
                if (r != null && p == null) Pill("Install", on = true) { updates.clearEvent(); updates.installKept() }
                else if (p != null) Pill("Update", on = true) { updates.clearEvent(); downloading = true; updates.download(p) }
                Pill("Later", on = false) { updates.clearEvent(); dismissed = true }
            }
        }
    }
}
