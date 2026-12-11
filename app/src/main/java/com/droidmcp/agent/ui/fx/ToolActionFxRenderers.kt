package com.droidmcp.agent.ui.fx

import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.SweepGradient
import android.os.Build
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

internal object FxOpticalPalette {
    val SpecularWhite = Color(0xFFFFFFFF)
    val IceCyan = Color(0xFF5AC8FA)
    val IrisIndigo = Color(0xFF7B74FF)
    val OrchidPink = Color(0xFFE668FF)
    val WarmApricot = Color(0xFFFF9F68)
    val WarmTorch = Color(0xFFFFD180)
    val MintEmerald = Color(0xFF34D399)

    val IridescentArgbStops = intArrayOf(
        IceCyan.toArgb(),
        IrisIndigo.toArgb(),
        OrchidPink.toArgb(),
        WarmApricot.toArgb(),
        IceCyan.toArgb()
    )
    val IridescentPositions = floatArrayOf(0f, 0.28f, 0.56f, 0.80f, 1f)
}

/**
 * Reusable zero-allocation scratchpad remembered once per [ToolActionFxCanvas] instance.
 * Eliminates heap churn inside the 120Hz `onDraw` loop while supporting AGSL `RuntimeShader`
 * on API 33+ and `SweepGradient`/`BlurMaskFilter` optical rendering on API 29–32.
 */
internal class FxDrawScratch {
    val screenOrigin = IntArray(2)

    val swipeFullPath = Path()
    val swipeTailPath = Path()
    val swipeMidPath = Path()
    val swipeCorePath = Path()
    val swipeMeasure = PathMeasure()

    val inputBorderPath = Path()
    val inputBeamPath = Path()
    val inputMeasure = PathMeasure()

    val navPath = Path()
    val glintPath = Path()

    val shaderMatrix = Matrix()
    val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    val sweepStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val bloomPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private var cachedSweepW = -1f
    private var cachedSweepH = -1f
    private var cachedSweepShader: SweepGradient? = null

    private var cachedBlurRadius = -1f

    val agslAuraShader: RuntimeShader? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        runCatching { RuntimeShader(APPLE_AURA_AGSL) }.getOrNull()
    } else {
        null
    }

    fun obtainSweepShader(width: Float, height: Float): SweepGradient {
        val existing = cachedSweepShader
        if (existing != null && cachedSweepW == width && cachedSweepH == height) {
            return existing
        }
        val created = SweepGradient(
            width * 0.5f,
            height * 0.5f,
            FxOpticalPalette.IridescentArgbStops,
            FxOpticalPalette.IridescentPositions
        )
        cachedSweepW = width
        cachedSweepH = height
        cachedSweepShader = created
        return created
    }

    fun configureBlur(radiusPx: Float) {
        val clamped = radiusPx.coerceAtLeast(1f)
        if (cachedBlurRadius != clamped) {
            cachedBlurRadius = clamped
            bloomPaint.maskFilter = runCatching {
                BlurMaskFilter(clamped, BlurMaskFilter.Blur.NORMAL)
            }.getOrNull()
        }
    }

    companion object {
        // Golden-ratio distributed angles & speed multipliers for crisp radiating micro light-sparks
        val SPARK_ANGLES = floatArrayOf(0.24f, 1.08f, 1.89f, 2.71f, 3.55f, 4.38f, 5.14f, 5.91f, 0.66f, 3.12f)
        val SPARK_SPEEDS = floatArrayOf(1.00f, 0.78f, 1.12f, 0.86f, 1.05f, 0.74f, 1.08f, 0.88f, 0.96f, 0.82f)

        /**
         * API 33+ AGSL shader rendering an Apple Intelligence-inspired flowing iridescent
         * luminous perimeter aura around the display's rounded edges with organic wave modulation.
         */
        private const val APPLE_AURA_AGSL = """
            uniform float2 uResolution;
            uniform float uTime;
            uniform float uIntensity;
            uniform float uCornerRadius;

            float sdRoundBox(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + r;
                return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
            }

            half4 main(float2 fragCoord) {
                float2 halfRes = uResolution * 0.5;
                float2 p = fragCoord - halfRes;
                float d = -sdRoundBox(p, halfRes, uCornerRadius);
                if (d < 0.0) {
                    return half4(0.0);
                }

                float angle = atan(p.y, p.x);
                float flow = angle * 0.15915494 + uTime * 0.55;
                float wave = sin(angle * 3.0 - uTime * 4.2) * 0.5 + 0.5;
                float bandWidth = (24.0 + 14.0 * wave) * (uResolution.x / 1080.0 + 0.35);

                float outerGlow = exp(-d / max(bandWidth, 1.0));
                float innerLip = exp(-d / max(bandWidth * 0.18, 1.0));

                half3 cCyan = half3(0.353, 0.784, 0.980);
                half3 cIndigo = half3(0.482, 0.455, 1.000);
                half3 cOrchid = half3(0.902, 0.408, 1.000);
                half3 cWarm = half3(1.000, 0.624, 0.408);

                float t = fract(flow);
                half3 col = cCyan;
                if (t < 0.25) {
                    col = mix(cCyan, cIndigo, t * 4.0);
                } else if (t < 0.50) {
                    col = mix(cIndigo, cOrchid, (t - 0.25) * 4.0);
                } else if (t < 0.75) {
                    col = mix(cOrchid, cWarm, (t - 0.50) * 4.0);
                } else {
                    col = mix(cWarm, cCyan, (t - 0.75) * 4.0);
                }

                half3 finalRgb = mix(col, half3(1.0, 1.0, 1.0), innerLip * 0.68);
                float alpha = clamp((outerGlow * 0.42 + innerLip * 0.58) * uIntensity, 0.0, 0.88);
                return half4(finalRgb * alpha, alpha);
            }
        """
    }
}

/**
 * 3-Phase Optical Tap Ripple (~620ms):
 * 1. Impact (0–80ms): instant specular flash (`scale 0.2 -> 1.0`) with additive core.
 * 2. Expressive Mid: glass-refraction shockwave + delayed harmonic echo ring (`+110ms`).
 * 3. Organic Decay: 8 decelerating micro light-sparks dissolving smoothly.
 */
internal fun DrawScope.drawOpticalTapRipple(
    center: Offset,
    elapsedMs: Float,
    durationMs: Float,
    reducedMotion: Boolean,
    primaryAccent: Color = FxOpticalPalette.IceCyan,
    echoAccent: Color = FxOpticalPalette.OrchidPink,
    sparkCount: Int = 8,
    radiusScale: Float = 1f
) {
    val d = density
    val progress = (elapsedMs / durationMs.coerceAtLeast(1f)).coerceIn(0f, 1f)

    if (reducedMotion) {
        val env = sin(progress * PI).toFloat().coerceIn(0f, 1f)
        drawCircle(color = primaryAccent.copy(alpha = 0.22f * env), radius = 24f * d * radiusScale, center = center)
        drawCircle(
            color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.88f * env),
            radius = 5.5f * d,
            center = center,
            blendMode = BlendMode.Screen
        )
        return
    }

    // Phase 1: Instant specular impact flash (0..95ms)
    val impactP = (elapsedMs / 95f).coerceIn(0f, 1f)
    if (impactP < 1f) {
        val impactScale = 0.2f + 0.8f * easeOutExpo(impactP)
        val impactFade = (1f - impactP).pow(1.45f)
        drawCircle(
            color = primaryAccent.copy(alpha = 0.36f * impactFade),
            radius = 22f * d * impactScale * radiusScale,
            center = center
        )
        drawCircle(
            color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.96f * impactFade),
            radius = 9.5f * d * impactScale,
            center = center,
            blendMode = BlendMode.Plus
        )
    }

    // Phase 2A: Primary 3-layer glass-refraction shockwave ring
    val primaryP = (elapsedMs / (durationMs * 0.88f)).coerceIn(0f, 1f)
    if (primaryP < 1f) {
        val eased = easeOutExpo(primaryP)
        val decay = organicDecay(primaryP)
        val ringR = (8f + 42f * eased) * d * radiusScale
        drawOpticalRing(
            center = center,
            radius = ringR,
            ambientColor = FxOpticalPalette.IrisIndigo,
            bodyColor = primaryAccent,
            alpha = decay,
            strokeWidthPx = (3.0f - 1.6f * eased).coerceAtLeast(1.0f) * d
        )
    }

    // Phase 2B: Delayed harmonic echo ring (+110ms)
    val echoElapsed = elapsedMs - 110f
    if (echoElapsed > 0f) {
        val echoP = (echoElapsed / (durationMs - 110f).coerceAtLeast(180f)).coerceIn(0f, 1f)
        if (echoP < 1f) {
            val eased = easeOutCubic(echoP)
            val decay = organicDecay(echoP) * 0.82f
            val echoR = (6f + 34f * eased) * d * radiusScale
            drawOpticalRing(
                center = center,
                radius = echoR,
                ambientColor = echoAccent,
                bodyColor = FxOpticalPalette.IceCyan,
                alpha = decay,
                strokeWidthPx = (2.1f - 1.0f * eased).coerceAtLeast(0.75f) * d
            )
        }
    }

    // Phase 3: Radiating micro light-sparks that burst & decelerate cleanly
    val sparkElapsed = elapsedMs - 25f
    if (sparkElapsed > 0f) {
        val sparkP = (sparkElapsed / (durationMs - 25f).coerceAtLeast(220f)).coerceIn(0f, 1f)
        if (sparkP < 1f) {
            val travel = easeOutExpo(sparkP)
            val decay = organicDecay(sparkP)
            val count = sparkCount.coerceAtMost(FxDrawScratch.SPARK_ANGLES.size)
            for (i in 0 until count) {
                val angle = FxDrawScratch.SPARK_ANGLES[i]
                val speed = FxDrawScratch.SPARK_SPEEDS[i]
                val dist = (10f + 40f * speed * travel) * d * radiusScale
                val sx = center.x + cos(angle) * dist
                val sy = center.y + sin(angle) * dist
                val dotR = (2.4f - 1.4f * sparkP).coerceAtLeast(0.8f) * d
                val sparkColor = if (i % 2 == 0) primaryAccent else echoAccent
                drawCircle(
                    color = sparkColor.copy(alpha = 0.34f * decay),
                    radius = dotR * 2.4f,
                    center = Offset(sx, sy)
                )
                drawCircle(
                    color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.90f * decay),
                    radius = dotR,
                    center = Offset(sx, sy),
                    blendMode = BlendMode.Screen
                )
            }
        }
    }
}

/**
 * Rhythmic 1–2 Double-Tap (~760ms):
 * First pulse blooms then subtly compresses as the second brighter shockwave overtakes it
 * with an iridescent interference halo and wider micro-spark burst.
 */
internal fun DrawScope.drawOpticalDoubleTap(
    fx: ToolActionFx.DoubleTapRipple,
    center: Offset,
    elapsedMs: Float,
    reducedMotion: Boolean
) {
    val secondDelay = fx.secondRippleDelayMs.toFloat()
    val firstDuration = (fx.durationMs * 0.72f).coerceAtLeast(360f)

    // Beat 1: subtly compresses once Beat 2 strikes
    if (elapsedMs < firstDuration) {
        val compression = if (elapsedMs > secondDelay) 0.88f else 1.0f
        drawOpticalTapRipple(
            center = center,
            elapsedMs = elapsedMs,
            durationMs = firstDuration,
            reducedMotion = reducedMotion,
            primaryAccent = FxOpticalPalette.IceCyan,
            echoAccent = FxOpticalPalette.IrisIndigo,
            sparkCount = 4,
            radiusScale = 0.86f * compression
        )
    }

    // Beat 2: brighter overtaking shockwave + interference halo
    val secondElapsed = elapsedMs - secondDelay
    if (secondElapsed > 0f) {
        val secondDuration = (fx.durationMs - secondDelay).coerceAtLeast(420f)
        drawOpticalTapRipple(
            center = center,
            elapsedMs = secondElapsed,
            durationMs = secondDuration,
            reducedMotion = reducedMotion,
            primaryAccent = FxOpticalPalette.OrchidPink,
            echoAccent = FxOpticalPalette.IceCyan,
            sparkCount = 10,
            radiusScale = 1.18f
        )

        if (!reducedMotion) {
            val interP = (secondElapsed / 380f).coerceIn(0f, 1f)
            if (interP < 1f) {
                val env = sin(interP * PI).toFloat().coerceIn(0f, 1f)
                drawCircle(
                    color = FxOpticalPalette.WarmApricot.copy(alpha = 0.16f * env),
                    radius = (16f + 32f * easeOutCubic(interP)) * density,
                    center = center,
                    blendMode = BlendMode.Screen
                )
            }
        }
    }
}

/**
 * Tactile Radial Long-Press Charge (`holdDurationMs + 350ms`):
 * Converging outer shimmer + rising core luminance + glowing 0->360° chromatic sweep arc
 * with comet tip -> crisp emerald-cyan release burst on completion.
 */
internal fun DrawScope.drawOpticalLongPress(
    fx: ToolActionFx.LongPressCharge,
    center: Offset,
    elapsedMs: Float,
    reducedMotion: Boolean
) {
    val d = density
    val holdMs = fx.holdDurationMs.coerceAtLeast(150L).toFloat()

    if (elapsedMs <= holdMs) {
        val charge = (elapsedMs / holdMs).coerceIn(0f, 1f)
        val easedCharge = easeInOutSine(charge)
        val radius = (24f + if (reducedMotion) 0f else 5f * easedCharge) * d

        // Converging energy gather ring (pulls inward into the press radius)
        if (!reducedMotion) {
            val gatherR = (52f - 24f * easedCharge) * d
            drawCircle(
                color = FxOpticalPalette.OrchidPink.copy(alpha = 0.24f * (1f - charge * 0.4f)),
                radius = gatherR,
                center = center,
                style = Stroke(width = 1.5f * d)
            )
        }

        // Rising ambient radial energy fill
        drawCircle(
            color = FxOpticalPalette.IrisIndigo.copy(alpha = 0.14f + 0.18f * charge),
            radius = radius * 1.32f,
            center = center
        )
        drawCircle(
            color = FxOpticalPalette.IceCyan.copy(alpha = 0.16f + 0.16f * charge),
            radius = radius,
            center = center
        )
        // Subtle frosted base track
        drawCircle(
            color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.20f),
            radius = radius,
            center = center,
            style = Stroke(width = 2.6f * d)
        )

        val topLeft = Offset(center.x - radius, center.y - radius)
        val arcSize = Size(radius * 2f, radius * 2f)
        val sweep = 360f * charge

        // Layer 1: Wide ambient arc bloom
        drawArc(
            color = FxOpticalPalette.IrisIndigo.copy(alpha = 0.36f),
            startAngle = -90f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = 8.5f * d, cap = StrokeCap.Round)
        )
        // Layer 2: Chromatic charging arc body
        drawArc(
            color = FxOpticalPalette.IceCyan.copy(alpha = 0.94f),
            startAngle = -90f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = 3.4f * d, cap = StrokeCap.Round)
        )
        // Layer 3: Crisp specular core
        drawArc(
            color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.82f),
            startAngle = -90f,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = 1.3f * d, cap = StrokeCap.Round),
            blendMode = BlendMode.Screen
        )

        // Luminous comet tip riding the leading edge of the charging arc
        if (!reducedMotion && sweep > 4f) {
            val rad = ((-90f + sweep) * PI / 180.0).toFloat()
            val tip = Offset(center.x + cos(rad) * radius, center.y + sin(rad) * radius)
            drawCircle(color = FxOpticalPalette.IceCyan.copy(alpha = 0.45f), radius = 8f * d, center = tip)
            drawCircle(
                color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.96f),
                radius = 3.2f * d,
                center = tip,
                blendMode = BlendMode.Plus
            )
        }

        // Rising central core dot
        drawCircle(
            color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.55f + 0.45f * charge),
            radius = (3.8f + 2.2f * charge) * d,
            center = center,
            blendMode = BlendMode.Screen
        )
    } else {
        // Outward emerald-cyan release burst
        val releaseElapsed = elapsedMs - holdMs
        val releaseDuration = (fx.durationMs - fx.holdDurationMs).coerceAtLeast(240L).toFloat()
        drawOpticalTapRipple(
            center = center,
            elapsedMs = releaseElapsed,
            durationMs = releaseDuration,
            reducedMotion = reducedMotion,
            primaryAccent = FxOpticalPalette.MintEmerald,
            echoAccent = FxOpticalPalette.IceCyan,
            sparkCount = 8,
            radiusScale = 1.12f
        )
    }
}

/**
 * Silky Bezier Light-Ribbon Comet (`gestureDurationMs + 320ms`):
 * Origin anchor pulse -> multi-layer variable-width tapered glowing ribbon -> bright comet head
 * -> soft landing deceleration ripple at the endpoint.
 */
internal fun DrawScope.drawOpticalSwipeComet(
    fx: ToolActionFx.SwipeComet,
    offsetX: Float,
    offsetY: Float,
    progress: Float,
    reducedMotion: Boolean,
    scratch: FxDrawScratch
) {
    val d = density
    val sx = fx.startX + offsetX
    val sy = fx.startY + offsetY
    val cx = fx.controlX + offsetX
    val cy = fx.controlY + offsetY
    val ex = fx.endX + offsetX
    val ey = fx.endY + offsetY

    scratch.swipeFullPath.reset()
    scratch.swipeFullPath.moveTo(sx, sy)
    scratch.swipeFullPath.quadraticTo(cx, cy, ex, ey)

    if (reducedMotion) {
        val alpha = sin(progress * PI).toFloat().coerceIn(0f, 1f)
        drawPath(
            path = scratch.swipeFullPath,
            color = FxOpticalPalette.IceCyan.copy(alpha = 0.48f * alpha),
            style = Stroke(width = 4.5f * d, cap = StrokeCap.Round)
        )
        return
    }

    // Origin anchor pulse (first 38% of animation)
    if (progress < 0.42f) {
        val originP = (progress / 0.42f).coerceIn(0f, 1f)
        val originFade = organicDecay(originP)
        drawOpticalRing(
            center = Offset(sx, sy),
            radius = (6f + 18f * easeOutExpo(originP)) * d,
            ambientColor = FxOpticalPalette.IrisIndigo,
            bodyColor = FxOpticalPalette.IceCyan,
            alpha = originFade * 0.72f,
            strokeWidthPx = 2.0f * d
        )
    }

    scratch.swipeMeasure.setPath(scratch.swipeFullPath, forceClosed = false)
    val totalLen = scratch.swipeMeasure.length
    if (totalLen <= 1f) return

    val headT = easeOutCubic((progress * 1.24f).coerceIn(0f, 1f))
    val tailT = easeInQuad(((progress - 0.16f) / 0.84f).coerceIn(0f, 1f))
    val headDist = (totalLen * headT).coerceIn(0f, totalLen)
    val tailDist = (totalLen * tailT).coerceIn(0f, headDist)
    val trailLen = headDist - tailDist
    val fade = organicDecay(((progress - 0.62f) / 0.38f).coerceIn(0f, 1f))

    if (trailLen > 1f) {
        // Tapered multi-band optical light ribbon (tail -> mid -> leading specular core)
        scratch.swipeTailPath.reset()
        scratch.swipeMeasure.getSegment(tailDist, headDist, scratch.swipeTailPath, startWithMoveTo = true)
        drawPath(
            path = scratch.swipeTailPath,
            color = FxOpticalPalette.IrisIndigo.copy(alpha = 0.24f * fade),
            style = Stroke(width = 16f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        drawPath(
            path = scratch.swipeTailPath,
            color = FxOpticalPalette.OrchidPink.copy(alpha = 0.30f * fade),
            style = Stroke(width = 7.5f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val midStart = (headDist - trailLen * 0.70f).coerceAtLeast(tailDist)
        scratch.swipeMidPath.reset()
        scratch.swipeMeasure.getSegment(midStart, headDist, scratch.swipeMidPath, startWithMoveTo = true)
        drawPath(
            path = scratch.swipeMidPath,
            color = FxOpticalPalette.IceCyan.copy(alpha = 0.78f * fade),
            style = Stroke(width = 5.4f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val coreStart = (headDist - trailLen * 0.42f).coerceAtLeast(tailDist)
        scratch.swipeCorePath.reset()
        scratch.swipeMeasure.getSegment(coreStart, headDist, scratch.swipeCorePath, startWithMoveTo = true)
        drawPath(
            path = scratch.swipeCorePath,
            color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.94f * fade),
            style = Stroke(width = 2.4f * d, cap = StrokeCap.Round),
            blendMode = BlendMode.Screen
        )
    }

    // Luminous comet head
    val headPos = scratch.swipeMeasure.getPosition(headDist)
    if (headPos != Offset.Unspecified) {
        drawCircle(
            color = FxOpticalPalette.IrisIndigo.copy(alpha = 0.26f * fade),
            radius = 18f * d,
            center = headPos
        )
        drawCircle(
            color = FxOpticalPalette.IceCyan.copy(alpha = 0.56f * fade),
            radius = 10f * d,
            center = headPos
        )
        drawCircle(
            color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.96f * fade),
            radius = 4.6f * d,
            center = headPos,
            blendMode = BlendMode.Plus
        )
    }

    // Soft landing deceleration ripple at endpoint once head nears destination
    if (progress > 0.56f) {
        val landP = ((progress - 0.56f) / 0.44f).coerceIn(0f, 1f)
        val landFade = organicDecay(landP)
        drawOpticalRing(
            center = Offset(ex, ey),
            radius = (7f + 26f * easeOutExpo(landP)) * d,
            ambientColor = FxOpticalPalette.IceCyan,
            bodyColor = FxOpticalPalette.OrchidPink,
            alpha = landFade * 0.85f,
            strokeWidthPx = (2.4f - 1.2f * landP).coerceAtLeast(0.8f) * d
        )
    }
}

/**
 * Signature Apple Intelligence-style Luminous Perimeter Aura (~860ms):
 * - AGSL `RuntimeShader` flowing iridescent edge glow on API 33+ (zero-alloc rotating
 *   `SweepGradient` + multi-layer optical bloom fallback on API 29–32 / Robolectric).
 * - Gossamer translucent scan-wave gliding top-to-bottom.
 * - Precision animated corner-bracket reticles (`┌ ┐ └ ┘`) spring-snapping onto matched nodes
 *   with staggered `40ms` cascade delays and soft inner glass tint.
 */
internal fun DrawScope.drawOpticalPerceptionAura(
    fx: ToolActionFx.PerceptionAura,
    offsetX: Float,
    offsetY: Float,
    elapsedMs: Float,
    progress: Float,
    reducedMotion: Boolean,
    scratch: FxDrawScratch
) {
    val d = density
    // Smooth 3-phase envelope: rapid entry (0..18%), luminous hold/flow (18..62%), organic decay (62..100%)
    val envelope = when {
        progress < 0.18f -> easeOutCubic(progress / 0.18f)
        progress < 0.62f -> 1f
        else -> organicDecay((progress - 0.62f) / 0.38f)
    }

    val cornerRadiusPx = 34f * d
    val agsl = if (!reducedMotion && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        scratch.agslAuraShader
    } else {
        null
    }

    if (agsl != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val drewAgsl = runCatching {
            agsl.setFloatUniform("uResolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
            agsl.setFloatUniform("uTime", elapsedMs / 1_000f)
            agsl.setFloatUniform("uIntensity", envelope)
            agsl.setFloatUniform("uCornerRadius", cornerRadiusPx)
            scratch.shaderPaint.shader = agsl
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, scratch.shaderPaint)
            }
            true
        }.getOrDefault(false)
        if (!drewAgsl) {
            drawSweepPerimeterFallback(progress, envelope, cornerRadiusPx, reducedMotion, scratch)
        }
    } else {
        drawSweepPerimeterFallback(progress, envelope, cornerRadiusPx, reducedMotion, scratch)
    }

    // Gossamer translucent scan-wave sweep (gliding smoothly top -> bottom)
    if (!reducedMotion && progress in 0.06f..0.78f) {
        val waveP = ((progress - 0.06f) / 0.72f).coerceIn(0f, 1f)
        val waveY = size.height * easeInOutSine(waveP)
        val waveFade = sin(waveP * PI).toFloat().coerceIn(0f, 1f)
        val bandH = 38f * d
        drawRect(
            color = FxOpticalPalette.IceCyan.copy(alpha = 0.07f * waveFade),
            topLeft = Offset(0f, (waveY - bandH).coerceAtLeast(0f)),
            size = Size(size.width, bandH)
        )
        drawLine(
            color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.32f * waveFade),
            start = Offset(12f * d, waveY),
            end = Offset(size.width - 12f * d, waveY),
            strokeWidth = 1.4f * d,
            blendMode = BlendMode.Screen
        )
    }

    // Precision spring-snap corner-bracket reticles (`┌ ┐ └ ┘`) with 40ms staggered cascade
    val boxRadius = 10f * d
    for (i in fx.highlightBounds.indices) {
        val raw = fx.highlightBounds[i]
        if (raw.width <= 0f || raw.height <= 0f) continue

        val staggerMs = i * 40f
        val nodeElapsed = elapsedMs - staggerMs
        if (nodeElapsed <= 0f) continue
        val nodeDuration = (fx.durationMs - staggerMs).coerceAtLeast(320f)
        val nodeP = (nodeElapsed / nodeDuration).coerceIn(0f, 1f)

        val snapP = (nodeElapsed / 240f).coerceIn(0f, 1f)
        val springFactor = if (reducedMotion) 1f else easeOutBack(snapP, overshoot = 1.45f)
        val extraExpand = (1f - springFactor) * 14f * d
        val nodeFade = if (nodeP < 0.65f) easeOutCubic((nodeP / 0.16f).coerceIn(0f, 1f))
        else organicDecay((nodeP - 0.65f) / 0.35f)

        val pad = 3.5f * d + extraExpand
        val left = (raw.left + offsetX - pad).coerceAtLeast(2f)
        val top = (raw.top + offsetY - pad).coerceAtLeast(2f)
        val right = (raw.right + offsetX + pad).coerceAtMost(size.width - 2f)
        val bottom = (raw.bottom + offsetY + pad).coerceAtMost(size.height - 2f)
        val w = (right - left).coerceAtLeast(4f)
        val h = (bottom - top).coerceAtLeast(4f)

        // Soft inner frosted glass tint
        drawRoundRect(
            color = FxOpticalPalette.IceCyan.copy(alpha = 0.11f * nodeFade),
            topLeft = Offset(left, top),
            size = Size(w, h),
            cornerRadius = CornerRadius(boxRadius, boxRadius)
        )
        // Subtle connecting hairline
        drawRoundRect(
            color = FxOpticalPalette.IrisIndigo.copy(alpha = 0.30f * nodeFade),
            topLeft = Offset(left, top),
            size = Size(w, h),
            cornerRadius = CornerRadius(boxRadius, boxRadius),
            style = Stroke(width = 1.0f * d)
        )

        // Crisp 3-layer optical corner brackets (`┌ ┐ └ ┘`)
        val arm = (minOf(w, h) * 0.28f).coerceIn(9f * d, 22f * d)
        drawCornerBrackets(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            arm = arm,
            ambientColor = FxOpticalPalette.IrisIndigo,
            bodyColor = FxOpticalPalette.IceCyan,
            alpha = nodeFade,
            strokePx = 2.4f * d
        )
    }
}

private fun DrawScope.drawSweepPerimeterFallback(
    progress: Float,
    envelope: Float,
    cornerRadiusPx: Float,
    reducedMotion: Boolean,
    scratch: FxDrawScratch
) {
    val d = density
    val sweep = scratch.obtainSweepShader(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
    scratch.shaderMatrix.reset()
    if (!reducedMotion) {
        scratch.shaderMatrix.postRotate(progress * 220f, size.width * 0.5f, size.height * 0.5f)
    }
    sweep.setLocalMatrix(scratch.shaderMatrix)

    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas

        // Layer 1: Wide soft ambient bloom
        scratch.configureBlur(14f * d)
        scratch.bloomPaint.shader = sweep
        scratch.bloomPaint.strokeWidth = 18f * d
        scratch.bloomPaint.alpha = (envelope * 115f).toInt().coerceIn(0, 255)
        val inset1 = 8f * d
        native.drawRoundRect(
            inset1, inset1,
            (size.width - inset1).coerceAtLeast(inset1 + 1f),
            (size.height - inset1).coerceAtLeast(inset1 + 1f),
            cornerRadiusPx, cornerRadiusPx,
            scratch.bloomPaint
        )

        // Layer 2: Iridescent chromatic perimeter body
        scratch.sweepStrokePaint.shader = sweep
        scratch.sweepStrokePaint.strokeWidth = 5.0f * d
        scratch.sweepStrokePaint.alpha = (envelope * 195f).toInt().coerceIn(0, 255)
        val inset2 = 3.0f * d
        native.drawRoundRect(
            inset2, inset2,
            (size.width - inset2).coerceAtLeast(inset2 + 1f),
            (size.height - inset2).coerceAtLeast(inset2 + 1f),
            cornerRadiusPx, cornerRadiusPx,
            scratch.sweepStrokePaint
        )
    }

    // Layer 3: Crisp thin specular white inner lip
    val innerW = 1.6f * d
    drawRoundRect(
        color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.42f * envelope),
        topLeft = Offset(innerW, innerW),
        size = Size((size.width - innerW * 2f).coerceAtLeast(1f), (size.height - innerW * 2f).coerceAtLeast(1f)),
        cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
        style = Stroke(width = innerW),
        blendMode = BlendMode.Screen
    )
}

/**
 * Crisp Camera Viewfinder Screenshot Shutter (~520ms, emitted strictly AFTER capture):
 * 4 luminous brackets spring-snapping inward + subtle feathered glass vignette + diagonal
 * specular lens glint sweeping across the frame.
 */
internal fun DrawScope.drawOpticalScreenshotShutter(
    fx: ToolActionFx.ScreenshotShutter,
    offsetX: Float,
    offsetY: Float,
    progress: Float,
    reducedMotion: Boolean,
    scratch: FxDrawScratch
) {
    val d = density
    val entry = easeOutBack((progress / 0.34f).coerceIn(0f, 1f), overshoot = 1.35f)
    val envelope = if (progress < 0.48f) easeOutCubic((progress / 0.16f).coerceIn(0f, 1f))
    else organicDecay((progress - 0.48f) / 0.52f)

    val springSnapInset = if (reducedMotion) 18f * d else (30f - 12f * entry) * d

    val left: Float
    val top: Float
    val right: Float
    val bottom: Float
    if (fx.cropRect != null && fx.cropRect.width > 10f && fx.cropRect.height > 10f) {
        val snapPad = if (reducedMotion) 0f else (1f - entry) * 14f * d
        left = (fx.cropRect.left + offsetX - snapPad).coerceIn(4f, size.width - 8f)
        top = (fx.cropRect.top + offsetY - snapPad).coerceIn(4f, size.height - 8f)
        right = (fx.cropRect.right + offsetX + snapPad).coerceIn(left + 4f, size.width - 4f)
        bottom = (fx.cropRect.bottom + offsetY + snapPad).coerceIn(top + 4f, size.height - 4f)
    } else {
        left = springSnapInset.coerceAtLeast(8f * d)
        top = springSnapInset.coerceAtLeast(8f * d)
        right = (size.width - left).coerceAtLeast(left + 4f)
        bottom = (size.height - top).coerceAtLeast(top + 4f)
    }

    val w = right - left
    val h = bottom - top

    // Subtle feathered glass flash + vignette border
    drawRect(
        color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.08f * envelope),
        topLeft = Offset(left, top),
        size = Size(w, h)
    )
    drawRect(
        color = Color.Black.copy(alpha = 0.12f * envelope),
        topLeft = Offset(left, top),
        size = Size(w, h),
        style = Stroke(width = 14f * d)
    )

    // Fast diagonal specular lens glint sweeping across the frame
    if (!reducedMotion && progress in 0.08f..0.72f) {
        val glintP = ((progress - 0.08f) / 0.64f).coerceIn(0f, 1f)
        val glintFade = sin(glintP * PI).toFloat().coerceIn(0f, 1f)
        val diagSpan = w + h
        val sweepPos = -0.15f * diagSpan + glintP * (diagSpan * 1.3f)
        val bandW = 42f * d

        scratch.glintPath.reset()
        scratch.glintPath.moveTo(left + sweepPos, top)
        scratch.glintPath.lineTo(left + sweepPos + bandW, top)
        scratch.glintPath.lineTo(left + sweepPos + bandW - h * 0.45f, bottom)
        scratch.glintPath.lineTo(left + sweepPos - h * 0.45f, bottom)
        scratch.glintPath.close()

        drawPath(
            path = scratch.glintPath,
            color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.24f * glintFade),
            blendMode = BlendMode.Screen
        )
    }

    // 4 luminous spring-snapping viewfinder brackets
    val arm = (minOf(w, h) * 0.13f).coerceIn(20f * d, 42f * d)
    drawCornerBrackets(
        left = left,
        top = top,
        right = right,
        bottom = bottom,
        arm = arm,
        ambientColor = FxOpticalPalette.IceCyan,
        bodyColor = FxOpticalPalette.SpecularWhite,
        alpha = envelope,
        strokePx = 3.0f * d
    )
}

/**
 * Luminous Input Field Orbit (~700ms):
 * Smooth specular beam orbiting the focused field's rounded border + subtle caret glow pulse.
 */
internal fun DrawScope.drawOpticalInputShimmer(
    fx: ToolActionFx.InputFieldShimmer,
    offsetX: Float,
    offsetY: Float,
    progress: Float,
    reducedMotion: Boolean,
    scratch: FxDrawScratch
) {
    val d = density
    val rect = fx.bounds
    val envelope = if (progress < 0.20f) easeOutCubic(progress / 0.20f)
    else organicDecay(((progress - 0.55f) / 0.45f).coerceIn(0f, 1f))

    val pad = 3.5f * d
    val left = (rect.left + offsetX - pad).coerceAtLeast(2f)
    val top = (rect.top + offsetY - pad).coerceAtLeast(2f)
    val w = (rect.width + pad * 2f).coerceAtLeast(8f)
    val h = (rect.height + pad * 2f).coerceAtLeast(8f)
    val corner = (minOf(w, h) * 0.28f).coerceIn(8f * d, 16f * d)

    // Soft translucent glass halo around input field
    drawRoundRect(
        color = FxOpticalPalette.IceCyan.copy(alpha = 0.10f * envelope),
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = CornerRadius(corner, corner)
    )
    drawRoundRect(
        color = FxOpticalPalette.IrisIndigo.copy(alpha = 0.36f * envelope),
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = CornerRadius(corner, corner),
        style = Stroke(width = 1.6f * d)
    )

    if (!reducedMotion) {
        // Orbiting specular beam along the rounded-rect perimeter via reusable PathMeasure
        scratch.inputBorderPath.reset()
        scratch.inputBorderPath.addRoundRect(
            RoundRect(
                rect = Rect(left, top, left + w, top + h),
                cornerRadius = CornerRadius(corner, corner)
            )
        )
        scratch.inputMeasure.setPath(scratch.inputBorderPath, forceClosed = true)
        val perim = scratch.inputMeasure.length
        if (perim > 4f) {
            val beamLen = perim * 0.30f
            val head = (easeInOutSine(progress) * perim * 1.15f) % perim
            val start = head - beamLen

            scratch.inputBeamPath.reset()
            if (start >= 0f) {
                scratch.inputMeasure.getSegment(start, head, scratch.inputBeamPath, startWithMoveTo = true)
            } else {
                scratch.inputMeasure.getSegment(perim + start, perim, scratch.inputBeamPath, startWithMoveTo = true)
                scratch.inputMeasure.getSegment(0f, head, scratch.inputBeamPath, startWithMoveTo = true)
            }

            // 3-layer orbiting light beam
            drawPath(
                path = scratch.inputBeamPath,
                color = FxOpticalPalette.IrisIndigo.copy(alpha = 0.32f * envelope),
                style = Stroke(width = 7.5f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = scratch.inputBeamPath,
                color = FxOpticalPalette.IceCyan.copy(alpha = 0.88f * envelope),
                style = Stroke(width = 3.0f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = scratch.inputBeamPath,
                color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.94f * envelope),
                style = Stroke(width = 1.2f * d, cap = StrokeCap.Round),
                blendMode = BlendMode.Screen
            )

            val headPos = scratch.inputMeasure.getPosition(head)
            if (headPos != Offset.Unspecified) {
                drawCircle(
                    color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.92f * envelope),
                    radius = 3.6f * d,
                    center = headPos,
                    blendMode = BlendMode.Plus
                )
            }
        }
    }

    // Subtle breathing caret glow pulse inside the field's leading edge
    val caretPulse = (0.45f + 0.55f * sin(progress * 3f * PI).toFloat().coerceAtLeast(0f)) * envelope
    val caretX = left + 12f * d
    val caretInsetY = (h * 0.24f).coerceAtLeast(4f * d)
    drawLine(
        color = FxOpticalPalette.IceCyan.copy(alpha = 0.45f * caretPulse),
        start = Offset(caretX, top + caretInsetY),
        end = Offset(caretX, top + h - caretInsetY),
        strokeWidth = 5.0f * d,
        cap = StrokeCap.Round
    )
    drawLine(
        color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.92f * caretPulse),
        start = Offset(caretX, top + caretInsetY),
        end = Offset(caretX, top + h - caretInsetY),
        strokeWidth = 1.8f * d,
        cap = StrokeCap.Round,
        blendMode = BlendMode.Screen
    )
}

/**
 * Frosted directional edge chevron / bottom-bar / top-shade micro-glow (~520ms).
 */
internal fun DrawScope.drawOpticalNavCue(
    kind: NavCueKind,
    progress: Float,
    reducedMotion: Boolean,
    scratch: FxDrawScratch
) {
    val d = density
    val entry = easeOutExpo((progress / 0.35f).coerceIn(0f, 1f))
    val fade = if (progress < 0.24f) easeOutCubic(progress / 0.24f) else organicDecay((progress - 0.24f) / 0.76f)
    val travel = if (reducedMotion) 0f else entry * 14f * d

    when (kind) {
        NavCueKind.BACK -> {
            val centerY = size.height * 0.52f
            val baseX = 16f * d + travel
            val halfH = 12f * d
            val depth = 7.5f * d
            drawCircle(
                color = FxOpticalPalette.IrisIndigo.copy(alpha = 0.22f * fade),
                radius = 28f * d,
                center = Offset(baseX + depth * 0.4f, centerY)
            )
            drawCircle(
                color = FxOpticalPalette.IceCyan.copy(alpha = 0.28f * fade),
                radius = 18f * d,
                center = Offset(baseX + depth * 0.4f, centerY)
            )
            scratch.navPath.reset()
            scratch.navPath.moveTo(baseX + depth, centerY - halfH)
            scratch.navPath.lineTo(baseX, centerY)
            scratch.navPath.lineTo(baseX + depth, centerY + halfH)
            drawPath(
                path = scratch.navPath,
                color = FxOpticalPalette.IceCyan.copy(alpha = 0.60f * fade),
                style = Stroke(width = 6.5f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawPath(
                path = scratch.navPath,
                color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.96f * fade),
                style = Stroke(width = 2.6f * d, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.Screen
            )
        }

        NavCueKind.HOME, NavCueKind.RECENTS -> {
            val barW = if (kind == NavCueKind.HOME) 136f * d else 164f * d
            val barH = 5.2f * d
            val topY = (size.height - 20f * d - travel).coerceAtLeast(0f)
            val leftX = (size.width - barW) * 0.5f
            val accent = if (kind == NavCueKind.HOME) FxOpticalPalette.IceCyan else FxOpticalPalette.WarmApricot
            drawRoundRect(
                color = accent.copy(alpha = 0.24f * fade),
                topLeft = Offset(leftX - 14f * d, topY - 7f * d),
                size = Size(barW + 28f * d, barH + 14f * d),
                cornerRadius = CornerRadius(14f * d, 14f * d)
            )
            drawRoundRect(
                color = accent.copy(alpha = 0.52f * fade),
                topLeft = Offset(leftX - 5f * d, topY - 2.5f * d),
                size = Size(barW + 10f * d, barH + 5f * d),
                cornerRadius = CornerRadius(10f * d, 10f * d)
            )
            drawRoundRect(
                color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.94f * fade),
                topLeft = Offset(leftX, topY),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barH, barH),
                blendMode = BlendMode.Screen
            )
        }

        NavCueKind.NOTIFICATIONS, NavCueKind.QUICK_SETTINGS -> {
            val barW = 128f * d
            val barH = 4.8f * d
            val topY = 14f * d + travel
            val leftX = (size.width - barW) * 0.5f
            drawRoundRect(
                color = FxOpticalPalette.IceCyan.copy(alpha = 0.26f * fade),
                topLeft = Offset(leftX - 12f * d, topY - 6f * d),
                size = Size(barW + 24f * d, barH + 12f * d),
                cornerRadius = CornerRadius(12f * d, 12f * d)
            )
            drawRoundRect(
                color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.92f * fade),
                topLeft = Offset(leftX, topY),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barH, barH),
                blendMode = BlendMode.Screen
            )
        }
    }
}

/**
 * Lightweight bespoke optical micro-pulses for System / Media / Notification tools (~580–640ms).
 */
internal fun DrawScope.drawOpticalSystemMicroPulse(
    fx: ToolActionFx.SystemMicroPulse,
    progress: Float,
    reducedMotion: Boolean
) {
    val d = density
    val entry = easeOutExpo((progress / 0.26f).coerceIn(0f, 1f))
    val fade = if (progress < 0.28f) easeOutCubic(progress / 0.28f) else organicDecay((progress - 0.28f) / 0.72f)

    when (fx.kind) {
        SystemPulseKind.FLASHLIGHT -> {
            // Soft top-edge warm golden-apricot torch bloom radiating from the top bezel
            val cx = size.width * 0.5f
            val r = (90f + (if (reducedMotion) 20f else 110f * entry)) * d * (0.65f + 0.35f * fx.intensity)
            drawCircle(
                color = FxOpticalPalette.WarmApricot.copy(alpha = 0.16f * fade * (0.5f + 0.5f * fx.intensity)),
                radius = r,
                center = Offset(cx, 0f)
            )
            drawCircle(
                color = FxOpticalPalette.WarmTorch.copy(alpha = 0.34f * fade),
                radius = r * 0.52f,
                center = Offset(cx, 0f)
            )
            drawCircle(
                color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.78f * fade),
                radius = r * 0.18f,
                center = Offset(cx, 0f),
                blendMode = BlendMode.Screen
            )
        }

        SystemPulseKind.VOLUME, SystemPulseKind.BRIGHTNESS -> {
            // Slim edge-bar shimmer on the right hardware bezel proportional to level
            val isBrightness = fx.kind == SystemPulseKind.BRIGHTNESS
            val trackH = (size.height * 0.22f).coerceIn(120f * d, 210f * d)
            val trackW = 5.5f * d
            val topY = size.height * 0.30f
            val rightX = size.width - 10f * d - trackW
            val fillH = (trackH * fx.intensity.coerceIn(0.08f, 1f) * entry).coerceAtLeast(8f * d)
            val fillTop = topY + trackH - fillH
            val accent = if (isBrightness) FxOpticalPalette.WarmTorch else FxOpticalPalette.IceCyan

            // Frosted base track
            drawRoundRect(
                color = Color.White.copy(alpha = 0.14f * fade),
                topLeft = Offset(rightX, topY),
                size = Size(trackW, trackH),
                cornerRadius = CornerRadius(trackW, trackW)
            )
            // Ambient glow around active bar
            drawRoundRect(
                color = accent.copy(alpha = 0.30f * fade),
                topLeft = Offset(rightX - 5f * d, fillTop - 4f * d),
                size = Size(trackW + 10f * d, fillH + 8f * d),
                cornerRadius = CornerRadius(trackW * 2f, trackW * 2f)
            )
            // Luminous bar body
            drawRoundRect(
                color = accent.copy(alpha = 0.88f * fade),
                topLeft = Offset(rightX, fillTop),
                size = Size(trackW, fillH),
                cornerRadius = CornerRadius(trackW, trackW)
            )
            // Specular cap glint at level tip
            drawCircle(
                color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.94f * fade),
                radius = 3.5f * d,
                center = Offset(rightX + trackW * 0.5f, fillTop + 2f * d),
                blendMode = BlendMode.Plus
            )
        }

        SystemPulseKind.MEDIA -> {
            // Crisp floating 5-bar harmonic waveform pulse near top-center
            val cx = size.width * 0.5f
            val cy = 96f * d
            val barW = 4.2f * d
            val gap = 5.0f * d
            val maxH = 26f * d
            val totalW = barW * 5f + gap * 4f
            val startX = cx - totalW * 0.5f

            drawRoundRect(
                color = FxOpticalPalette.IrisIndigo.copy(alpha = 0.18f * fade),
                topLeft = Offset(startX - 14f * d, cy - maxH * 0.65f),
                size = Size(totalW + 28f * d, maxH * 1.30f),
                cornerRadius = CornerRadius(18f * d, 18f * d)
            )

            for (i in 0 until 5) {
                val wave = if (reducedMotion) 0.65f
                else (0.35f + 0.65f * ((sin(progress * 4.5f * PI + i * 1.15f) + 1f) * 0.5f)).toFloat()
                val h = (maxH * wave * entry).coerceAtLeast(5f * d)
                val x = startX + i * (barW + gap)
                val y = cy - h * 0.5f
                val col = when (i % 3) {
                    0 -> FxOpticalPalette.IceCyan
                    1 -> FxOpticalPalette.IrisIndigo
                    else -> FxOpticalPalette.OrchidPink
                }
                drawRoundRect(
                    color = col.copy(alpha = 0.86f * fade),
                    topLeft = Offset(x, y),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW, barW)
                )
                drawRoundRect(
                    color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.55f * fade),
                    topLeft = Offset(x + barW * 0.25f, y + 1f * d),
                    size = Size(barW * 0.5f, (h - 2f * d).coerceAtLeast(2f * d)),
                    cornerRadius = CornerRadius(barW, barW),
                    blendMode = BlendMode.Screen
                )
            }
        }

        SystemPulseKind.NOTIFICATION_REPLY -> {
            // Subtle top-edge emerald-cyan confirmation ripple
            val cx = size.width * 0.5f
            val cy = 36f * d
            drawOpticalRing(
                center = Offset(cx, cy),
                radius = (26f + (if (reducedMotion) 18f else 78f * entry)) * d,
                ambientColor = FxOpticalPalette.IceCyan,
                bodyColor = FxOpticalPalette.MintEmerald,
                alpha = fade * 0.85f,
                strokeWidthPx = 2.6f * d
            )
        }
    }
}

private fun DrawScope.drawOpticalRing(
    center: Offset,
    radius: Float,
    ambientColor: Color,
    bodyColor: Color,
    alpha: Float,
    strokeWidthPx: Float
) {
    val safeAlpha = alpha.coerceIn(0f, 1f)
    if (safeAlpha <= 0.005f || radius <= 0.5f) return

    // Layer 1: Wide soft ambient bloom
    drawCircle(
        color = ambientColor.copy(alpha = 0.22f * safeAlpha),
        radius = radius,
        center = center,
        style = Stroke(width = strokeWidthPx * 3.6f)
    )
    // Layer 2: Chromatic optical ring body
    drawCircle(
        color = bodyColor.copy(alpha = 0.86f * safeAlpha),
        radius = radius,
        center = center,
        style = Stroke(width = strokeWidthPx)
    )
    // Layer 3: Crisp thin specular white core (Screen blend)
    drawCircle(
        color = FxOpticalPalette.SpecularWhite.copy(alpha = 0.78f * safeAlpha),
        radius = (radius - strokeWidthPx * 0.35f).coerceAtLeast(0.5f),
        center = center,
        style = Stroke(width = (strokeWidthPx * 0.42f).coerceAtLeast(0.75f)),
        blendMode = BlendMode.Screen
    )
}

private fun DrawScope.drawCornerBrackets(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    arm: Float,
    ambientColor: Color,
    bodyColor: Color,
    alpha: Float,
    strokePx: Float
) {
    val safeAlpha = alpha.coerceIn(0f, 1f)
    if (safeAlpha <= 0.005f) return

    // Pass 1: Soft ambient glow under brackets
    val glowColor = ambientColor.copy(alpha = 0.34f * safeAlpha)
    val glowStroke = strokePx * 2.8f
    drawBracketSegments(left, top, right, bottom, arm, glowColor, glowStroke, BlendMode.SrcOver)

    // Pass 2: Chromatic crisp bracket body
    val mainColor = bodyColor.copy(alpha = 0.92f * safeAlpha)
    drawBracketSegments(left, top, right, bottom, arm, mainColor, strokePx, BlendMode.SrcOver)

    // Pass 3: Razor-sharp specular highlight core
    val specColor = FxOpticalPalette.SpecularWhite.copy(alpha = 0.80f * safeAlpha)
    drawBracketSegments(left, top, right, bottom, arm, specColor, (strokePx * 0.44f).coerceAtLeast(0.8f), BlendMode.Screen)
}

private fun DrawScope.drawBracketSegments(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    arm: Float,
    color: Color,
    strokeWidth: Float,
    blendMode: BlendMode
) {
    // Top-left ┌
    drawLine(color, Offset(left, top), Offset(left + arm, top), strokeWidth, StrokeCap.Round, blendMode = blendMode)
    drawLine(color, Offset(left, top), Offset(left, top + arm), strokeWidth, StrokeCap.Round, blendMode = blendMode)
    // Top-right ┐
    drawLine(color, Offset(right, top), Offset(right - arm, top), strokeWidth, StrokeCap.Round, blendMode = blendMode)
    drawLine(color, Offset(right, top), Offset(right, top + arm), strokeWidth, StrokeCap.Round, blendMode = blendMode)
    // Bottom-left └
    drawLine(color, Offset(left, bottom), Offset(left + arm, bottom), strokeWidth, StrokeCap.Round, blendMode = blendMode)
    drawLine(color, Offset(left, bottom), Offset(left, bottom - arm), strokeWidth, StrokeCap.Round, blendMode = blendMode)
    // Bottom-right ┘
    drawLine(color, Offset(right, bottom), Offset(right - arm, bottom), strokeWidth, StrokeCap.Round, blendMode = blendMode)
    drawLine(color, Offset(right, bottom), Offset(right, bottom - arm), strokeWidth, StrokeCap.Round, blendMode = blendMode)
}

internal fun easeOutExpo(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return if (c >= 1f) 1f else 1f - 2f.pow(-10f * c)
}

internal fun easeOutCubic(t: Float): Float {
    val inv = 1f - t.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

internal fun easeInQuad(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return c * c
}

internal fun easeInOutSine(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return (-(cos(PI * c) - 1.0) / 2.0).toFloat()
}

internal fun easeOutBack(t: Float, overshoot: Float = 1.45f): Float {
    val c = t.coerceIn(0f, 1f)
    val c3 = overshoot + 1f
    val shifted = c - 1f
    return (1f + c3 * shifted * shifted * shifted + overshoot * shifted * shifted)
}

internal fun organicDecay(t: Float): Float {
    val inv = (1f - t.coerceIn(0f, 1f))
    return inv.pow(2.05f)
}
