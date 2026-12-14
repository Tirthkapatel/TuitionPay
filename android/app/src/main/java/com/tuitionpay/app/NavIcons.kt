package com.tuitionpay.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * Animated bottom-nav icons, hand-drawn on Canvas in the same 24x24
 * coordinate space / stroke style as [Ic]. Each icon plays a distinct,
 * clearly visible ~580ms animation when its tab becomes selected (and
 * replays on re-tap). Inactive icons render the finished frame (p = 1)
 * and never loop. Only path-draw / transform / opacity — low-end safe.
 */

// ---- easing helpers -------------------------------------------------------

/** Progress of segment [a]..[b] within overall progress [p], clamped 0..1. */
private fun seg(p: Float, a: Float, b: Float): Float =
    ((p - a) / (b - a)).coerceIn(0f, 1f)

private fun easeOutCubic(t: Float): Float = 1f - (1f - t).pow(3)

/** Overshoot ease: goes a little past 1, then settles back. */
private fun easeOutBack(t: Float): Float {
    val c = 1.9f
    val u = t - 1f
    return 1f + (c + 1f) * u.pow(3) + c * u.pow(2)
}

/** 0 -> 1 -> 0 hump over segment [a]..[b] (for bobs and pops). */
private fun hump(p: Float, a: Float, b: Float): Float =
    sin(PI.toFloat() * seg(p, a, b))

// ---- composable -----------------------------------------------------------

@Composable
fun AnimatedNavIcon(
    route: String,
    selected: Boolean,
    replay: Int,
    tint: Color,
    bg: Color,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val progress = remember(route) { Animatable(if (selected) 0f else 1f) }
    LaunchedEffect(selected, replay, reduceMotion) {
        if (!selected || reduceMotion) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(580, easing = LinearEasing))
        }
    }
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val p = progress.value
        when (route) {
            "home" -> drawHome(p, tint, u)
            "students" -> drawStudents(p, tint, u)
            "collect" -> drawWallet(p, tint, bg, u)
            "history" -> drawReceipt(p, tint, u)
            else -> drawGrid(p, tint, u)
        }
    }
}

// ---- drawing primitives (24-unit space, scaled by u) ----------------------

private fun DrawScope.stroke(u: Float) =
    Stroke(width = 2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun pathOf(u: Float, block: Path.() -> Unit): Path = Path().apply(block)

/** Draw only the first [fraction] of [path] (stroke draw-in effect). */
private fun DrawScope.drawPartial(path: Path, fraction: Float, color: Color, u: Float) {
    if (fraction <= 0f) return
    if (fraction >= 1f) {
        drawPath(path, color, style = stroke(u))
        return
    }
    val measure = PathMeasure()
    measure.setPath(path, false)
    val out = Path()
    measure.getSegment(0f, measure.length * fraction, out, true)
    drawPath(out, color, style = stroke(u))
}

private fun DrawScope.line(x1: Float, y1: Float, x2: Float, y2: Float,
                           color: Color, u: Float, alpha: Float = 1f) {
    drawLine(color.copy(alpha = alpha),
        Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u),
        strokeWidth = 2f * u, cap = StrokeCap.Round)
}

private fun DrawScope.circle(cx: Float, cy: Float, r: Float,
                             color: Color, u: Float, alpha: Float = 1f,
                             filled: Boolean = false) {
    if (r <= 0f) return
    drawCircle(color.copy(alpha = alpha), radius = r * u,
        center = Offset(cx * u, cy * u),
        style = if (filled) androidx.compose.ui.graphics.drawscope.Fill else stroke(u))
}

// ---- Home: roof draws in, house bounces, door swings open -----------------

private fun DrawScope.drawHome(p: Float, color: Color, u: Float) {
    val bounce = -2.4f * hump(p, 0.05f, 0.75f)          // whole house hops up
    val squash = 1f + 0.10f * hump(p, 0.55f, 1f)        // landing squash
    withTransform({
        translate(0f, bounce * u)
        scale(2f - squash, squash, pivot = Offset(12f * u, 21f * u))
    }) {
        // Roof: left eave -> peak -> right eave, drawn in.
        val roof = pathOf(u) {
            moveTo(3f * u, 10.5f * u); lineTo(12f * u, 3f * u); lineTo(21f * u, 10.5f * u)
        }
        drawPartial(roof, easeOutCubic(seg(p, 0f, 0.45f)), color, u)
        // Walls + floor draw in after the roof.
        val walls = pathOf(u) {
            moveTo(5f * u, 9.5f * u); lineTo(5f * u, 21f * u)
            lineTo(19f * u, 21f * u); lineTo(19f * u, 9.5f * u)
        }
        drawPartial(walls, easeOutCubic(seg(p, 0.2f, 0.65f)), color, u)
        // Door swings open (right edge pulls toward the hinge) then closes.
        val open = hump(p, 0.45f, 1f)
        val doorRight = 14.5f - 3.6f * open
        val doorAlpha = easeOutCubic(seg(p, 0.4f, 0.6f))
        line(9.5f, 21f, 9.5f, 15f, color, u, doorAlpha)                    // hinge
        line(9.5f, 15f, doorRight, 15f + 1.2f * open, color, u, doorAlpha) // top
        line(doorRight, 15f + 1.2f * open, doorRight, 21f, color, u, doorAlpha)
        if (open > 0.05f) // knob on the swinging edge
            circle(doorRight - 0.7f, 18.2f, 0.55f, color, u, doorAlpha, filled = true)
    }
}

// ---- Students: heads bob one after the other, shoulders rise --------------

private fun DrawScope.drawStudents(p: Float, color: Color, u: Float) {
    val frontBob = -2.6f * hump(p, 0f, 0.6f)
    val backBob = -2.6f * hump(p, 0.25f, 0.85f)
    val frontRise = -1.2f * hump(p, 0.1f, 0.7f)
    val backRise = -1.2f * hump(p, 0.35f, 0.95f)

    // Back person (right): partial head arc + shoulder.
    val backHead = pathOf(u) {
        // arc of circle centre (16.2, 8.4) r 3.4, from top around the right
        moveTo(14.2f * u, 5.6f * u)
        cubicTo(17.8f * u, 4.6f * u, 20.2f * u, 7.2f * u, 19.4f * u, 10.6f * u)
        cubicTo(19f * u, 12f * u, 17.8f * u, 12.6f * u, 16.4f * u, 12.4f * u)
    }
    withTransform({ translate(0f, backBob * u) }) {
        drawPath(backHead, color, style = stroke(u))
    }
    val backShoulder = pathOf(u) {
        moveTo(17.6f * u, 15.4f * u)
        cubicTo(19.6f * u, 16.2f * u, 21f * u, 17.8f * u, 21.4f * u, 20f * u)
    }
    withTransform({ translate(0f, backRise * u) }) {
        drawPath(backShoulder, color, style = stroke(u))
    }

    // Front person (left): full head + shoulders.
    circle(9f, 8f + frontBob, 3.5f, color, u)
    val frontShoulder = pathOf(u) {
        moveTo(2.5f * u, 20f * u)
        cubicTo(3.3f * u, 16.6f * u, 5.9f * u, 14.8f * u, 9f * u, 14.8f * u)
        cubicTo(12.1f * u, 14.8f * u, 14.7f * u, 16.6f * u, 15.5f * u, 20f * u)
    }
    withTransform({ translate(0f, frontRise * u) }) {
        drawPath(frontShoulder, color, style = stroke(u))
    }
}

// ---- Collect Fee: card slides out of the wallet, coin pops ----------------

private fun DrawScope.drawWallet(p: Float, color: Color, bg: Color, u: Float) {
    val squash = 1f - 0.07f * hump(p, 0.5f, 1f)
    withTransform({
        scale(2f - squash, squash, pivot = Offset(12f * u, 20f * u))
    }) {
        // Card behind the wallet: slides up out, then settles back in.
        val cardLift = -4.8f * hump(p, 0.05f, 0.95f)
        val cardTop = 8f + cardLift
        if (cardLift < -0.4f) {
            drawRoundRect(color, topLeft = Offset(6.5f * u, cardTop * u),
                size = Size(11f * u, 7f * u),
                cornerRadius = CornerRadius(1.6f * u, 1.6f * u), style = stroke(u))
            line(6.5f, cardTop + 2.4f, 17.5f, cardTop + 2.4f, color, u) // card stripe
        }
        // Wallet body (same outline as Ic.Wallet).
        val body = pathOf(u) {
            moveTo(3f * u, 7f * u)
            lineTo(3f * u, 18f * u)
            quadraticBezierTo(3f * u, 20f * u, 5f * u, 20f * u)
            lineTo(20f * u, 20f * u)
            quadraticBezierTo(21f * u, 20f * u, 21f * u, 19f * u)
            lineTo(21f * u, 11f * u)
            quadraticBezierTo(21f * u, 10f * u, 20f * u, 10f * u)
            lineTo(5f * u, 10f * u)
            quadraticBezierTo(3f * u, 10f * u, 3f * u, 7f * u)
        }
        // Fill with the nav surface colour so the card is hidden inside
        // the wallet and only the part lifted above the top edge shows.
        drawPath(body, bg)
        drawPath(body, color, style = stroke(u))
        // Top flap line.
        val flap = pathOf(u) {
            moveTo(3f * u, 7f * u)
            quadraticBezierTo(3f * u, 5f * u, 5f * u, 5f * u)
            lineTo(18f * u, 5f * u)
            quadraticBezierTo(19f * u, 5f * u, 19f * u, 6f * u)
            lineTo(19f * u, 8f * u)
        }
        drawPath(flap, color, style = stroke(u))
        // Coin dot pops bigger, then settles to the clasp dot.
        val pop = hump(p, 0.35f, 1f)
        circle(16.4f, 15f, 0.9f + 1.2f * pop, color, u, filled = pop > 0.15f)
    }
}

// ---- History: receipt unrolls, lines draw in one by one -------------------

private fun DrawScope.drawReceipt(p: Float, color: Color, u: Float) {
    val unroll = 0.35f + 0.65f * easeOutBack(seg(p, 0f, 0.7f)).coerceAtMost(1.06f)
    val alpha = easeOutCubic(seg(p, 0f, 0.3f))
    withTransform({
        scale(1f, unroll, pivot = Offset(12f * u, 3.5f * u))
    }) {
        val outline = pathOf(u) {
            moveTo(5f * u, 3.5f * u); lineTo(19f * u, 3.5f * u); lineTo(19f * u, 21f * u)
            lineTo(16.7f * u, 19.4f * u); lineTo(14.3f * u, 21f * u)
            lineTo(12f * u, 19.4f * u); lineTo(9.7f * u, 21f * u)
            lineTo(7.3f * u, 19.4f * u); lineTo(5f * u, 21f * u)
            close()
        }
        drawPath(outline, color.copy(alpha = alpha), style = stroke(u))
    }
    // Lines draw left -> right, one after another (not squashed).
    val l1 = easeOutCubic(seg(p, 0.35f, 0.65f))
    val l2 = easeOutCubic(seg(p, 0.55f, 0.85f))
    val l3 = easeOutCubic(seg(p, 0.72f, 1f))
    if (l1 > 0f) line(8.5f, 8f, 8.5f + 7f * l1, 8f, color, u)
    if (l2 > 0f) line(8.5f, 12f, 8.5f + 7f * l2, 12f, color, u)
    if (l3 > 0f) line(8.5f, 16f, 8.5f + 4.5f * l3, 16f, color, u)
    // Tick draws itself at the end, like the checkbox in the reference.
    val tick = pathOf(u) {
        moveTo(13.8f * u, 16.2f * u); lineTo(15.2f * u, 17.6f * u); lineTo(17.8f * u, 14.6f * u)
    }
    drawPartial(tick, easeOutCubic(seg(p, 0.78f, 1f)), color, u)
}

// ---- More: four squares pop in staggered with a rotation settle -----------

private fun DrawScope.drawGrid(p: Float, color: Color, u: Float) {
    val cells = listOf(
        Offset(3.5f, 3.5f), Offset(13.5f, 3.5f),
        Offset(3.5f, 13.5f), Offset(13.5f, 13.5f)
    )
    cells.forEachIndexed { i, cell ->
        val t = seg(p, i * 0.14f, i * 0.14f + 0.5f)
        val scale = easeOutBack(t).coerceAtLeast(0f)
        if (scale <= 0.01f) return@forEachIndexed
        val cx = (cell.x + 3.5f) * u
        val cy = (cell.y + 3.5f) * u
        withTransform({
            rotate(degrees = -14f * (1f - easeOutCubic(t)), pivot = Offset(cx, cy))
            scale(scale, scale, pivot = Offset(cx, cy))
        }) {
            drawRoundRect(color,
                topLeft = Offset(cell.x * u, cell.y * u),
                size = Size(7f * u, 7f * u),
                cornerRadius = CornerRadius(2f * u, 2f * u), style = stroke(u))
        }
    }
}

// ---- Quick Actions (Home): same alive-icon treatment ----------------------

/** Plays once when it appears on Home (staggered by [delayMs]). */
@Composable
fun AnimatedQuickIcon(route: String, tint: Color, modifier: Modifier = Modifier, delayMs: Int = 0) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val reduce = remember {
        android.provider.Settings.Global.getFloat(
            ctx.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val progress = remember(route) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(route) {
        if (!reduce) {
            if (delayMs > 0) kotlinx.coroutines.delay(delayMs.toLong())
            progress.snapTo(0f)
            progress.animateTo(1f, tween(620, easing = LinearEasing))
        }
    }
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val p = progress.value
        when (route) {
            "addStudent" -> { // circle pops, plus draws itself
                val s = easeOutBack(seg(p, 0f, 0.55f)).coerceAtLeast(0f)
                if (s > 0.01f) withTransform({ scale(s, s, pivot = Offset(12f*u, 12f*u)) }) {
                    circle(12f, 12f, 9f, tint, u)
                }
                val d = easeOutCubic(seg(p, 0.35f, 0.95f))
                if (d > 0f) {
                    line(12f, 12f - 4f*d, 12f, 12f + 4f*d, tint, u)
                    line(12f - 4f*d, 12f, 12f + 4f*d, 12f, tint, u)
                }
            }
            "pending" -> { // chat bubble + typing dots (like reference video)
                val s = easeOutBack(seg(p, 0f, 0.5f)).coerceAtLeast(0f)
                if (s > 0.01f) withTransform({
                    scale(s, s, pivot = Offset(6f*u, 20f*u))
                }) {
                    val bubble = pathOf(u) {
                        moveTo(21f*u, 11.5f*u)
                        cubicTo(21f*u, 16.5f*u, 17f*u, 20f*u, 12f*u, 20f*u)
                        cubicTo(10.4f*u, 20f*u, 8.9f*u, 19.6f*u, 7.6f*u, 18.9f*u)
                        lineTo(3.5f*u, 20f*u); lineTo(4.6f*u, 16.2f*u)
                        cubicTo(3.6f*u, 14.8f*u, 3f*u, 13.2f*u, 3f*u, 11.5f*u)
                        cubicTo(3f*u, 6.5f*u, 7f*u, 3f*u, 12f*u, 3f*u)
                        cubicTo(17f*u, 3f*u, 21f*u, 6.5f*u, 21f*u, 11.5f*u)
                        close()
                    }
                    drawPath(bubble, tint, style = stroke(u))
                }
                for (i in 0..2) {
                    val d = hump(p, 0.35f + i*0.18f, 0.75f + i*0.18f)
                    val a = easeOutCubic(seg(p, 0.3f + i*0.15f, 0.55f + i*0.15f))
                    if (a > 0f) circle(8f + i*4f, 11.5f - 1.6f*d, 1.05f, tint, u,
                        alpha = a, filled = true)
                }
            }
            "reports" -> { // axis draws, bars grow one by one
                val axis = pathOf(u) {
                    moveTo(4f*u, 4f*u); lineTo(4f*u, 20f*u); lineTo(20f*u, 20f*u)
                }
                drawPartial(axis, easeOutCubic(seg(p, 0f, 0.4f)), tint, u)
                val heights = listOf(5f, 9f, 13f)
                heights.forEachIndexed { i, h ->
                    val g = easeOutBack(seg(p, 0.3f + i*0.18f, 0.75f + i*0.18f))
                        .coerceIn(0f, 1.08f)
                    if (g > 0.01f) line(8.5f + i*4.5f, 20f, 8.5f + i*4.5f,
                        20f - h*g, tint, u)
                }
            }
            else -> drawReceipt(p, tint, u)
        }
    }
}
