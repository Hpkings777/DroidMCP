package com.droidmcp.agent.ui.fx

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

private object FxPalette {
    val SpecularWhite = Color(0xFFFFFFFF)
    val IceBlue = Color(0xFF5AC8FA)
    val IrisIndigo = Color(0xFF7B74FF)
    val OrchidPink = Color(0xFFE668FF)
    val WarmApricot = Color(0xFFFF9F68)
    val MintEmerald = Color(0xFF34D399)
}

/**
 * Permanently non-touchable, full-screen GPU-accelerated Action Visual FX overlay controller.
 *
 * Key architectural guarantees:
 * 1. **100% pass-through**: Permanently carries [WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE]
 *    and [WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE]. It can NEVER intercept or block user taps.
 * 2. **Zero per-action window churn**: Attached once when the MCP service starts and detached when
 *    it stops. No `addView`, `removeView`, or `updateViewLayout` calls occur during tool execution.
 * 3. **0% idle CPU**: [ToolActionFxCanvas] runs its `withFrameNanos` clock loop ONLY while at least
 *    one [ToolActionFx] token is active, suspending completely as soon as effects expire.
 */
@Singleton
class ToolActionFxOverlayController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val fxBus: ToolActionFxBus
) {
    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: FxOverlayLifecycleOwner? = null

    private val _isAttached = MutableStateFlow(false)
    val isAttached: StateFlow<Boolean> = _isAttached.asStateFlow()

    suspend fun attachIfPermitted() = withContext(Dispatchers.Main) {
        if (composeView != null) return@withContext
        if (!Settings.canDrawOverlays(context)) {
            _isAttached.value = false
            return@withContext
        }
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val owner = FxOverlayLifecycleOwner().apply { onCreate(); onResume() }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                OVERLAY_FLAGS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }

            val view = ComposeView(context).apply {
                isClickable = false
                isFocusable = false
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setViewTreeLifecycleOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    ToolActionFxCanvas(fxBus = fxBus)
                }
            }

            wm.addView(view, params)
            windowManager = wm
            composeView = view
            lifecycleOwner = owner
            _isAttached.value = true
        }.onFailure { err ->
            _isAttached.value = false
            Log.w(TAG, "Unable to attach Action Visual FX overlay: ${err.message}")
        }
    }

    fun detach() {
        fxBus.clear()
        val view = composeView ?: run {
            _isAttached.value = false
            return
        }
        val wm = windowManager
        val owner = lifecycleOwner
        composeView = null
        windowManager = null
        lifecycleOwner = null
        _isAttached.value = false
        runCatching {
            view.post {
                runCatching { wm?.removeViewImmediate(view) }
                runCatching { owner?.onDestroy() }
            }
        }
    }

    private class FxOverlayLifecycleOwner :
        LifecycleOwner,
        SavedStateRegistryOwner,
        ViewModelStoreOwner {
        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateController = SavedStateRegistryController.create(this)
        private val store = ViewModelStore()

        override val lifecycle: Lifecycle get() = lifecycleRegistry
        override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
        override val viewModelStore: ViewModelStore get() = store

        fun onCreate() {
            savedStateController.performRestore(null)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        }

        fun onResume() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun onDestroy() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            store.clear()
        }
    }

    companion object {
        private const val TAG = "ToolActionFxOverlay"

        /**
         * Permanently non-touchable and non-focusable full-screen overlay flags so user touches
         * ALWAYS pass directly through to underlying apps.
         */
        const val OVERLAY_FLAGS: Int =
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
    }
}

/**
 * Pure draw-phase Compose canvas rendering Apple-style luminous visual cues for live MCP actions.
 *
 * Uses zero per-frame allocations (reusable [Path] / [PathMeasure]) and halts its Choreographer
 * clock whenever [ToolActionFxBus.activeEffects] is empty.
 */
@Composable
fun ToolActionFxCanvas(
    fxBus: ToolActionFxBus,
    modifier: Modifier = Modifier,
    reducedMotionOverride: Boolean? = null,
    nanoClock: () -> Long = { System.nanoTime() },
    animateFrames: Boolean = true
) {
    val context = LocalContext.current
    val reducedMotion = reducedMotionOverride ?: remember(context) { isReducedMotion(context) }
    val effects by fxBus.activeEffects.collectAsState()
    val hasActiveEffects = effects.isNotEmpty()
    var frameNowNanos by remember { mutableLongStateOf(nanoClock()) }

    // Reusable geometry objects so onDraw makes zero heap allocations per frame
    val swipeFullPath = remember { Path() }
    val swipeTailPath = remember { Path() }
    val swipeCorePath = remember { Path() }
    val swipeMeasure = remember { PathMeasure() }
    val navPath = remember { Path() }

    LaunchedEffect(hasActiveEffects, animateFrames) {
        if (!hasActiveEffects || !animateFrames) return@LaunchedEffect
        while (true) {
            withFrameNanos { it }
            val now = nanoClock()
            frameNowNanos = now
            fxBus.pruneExpired(now)
            if (fxBus.activeEffects.value.isEmpty()) break
        }
    }

    if (!hasActiveEffects) return

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("tool_action_fx_canvas")
    ) {
        val now = if (animateFrames) frameNowNanos else nanoClock()
        for (i in effects.indices) {
            val fx = effects[i]
            val elapsedMs = ((now - fx.startedAtNanos).coerceAtLeast(0L)) / 1_000_000f
            val progress = (elapsedMs / fx.durationMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            if (progress >= 1f) continue

            when (fx) {
                is ToolActionFx.TapRipple -> drawTapRipple(
                    center = Offset(fx.x, fx.y),
                    progress = progress,
                    reducedMotion = reducedMotion
                )

                is ToolActionFx.DoubleTapRipple -> {
                    val primaryProgress = (elapsedMs / 360f).coerceIn(0f, 1f)
                    if (primaryProgress < 1f) {
                        drawTapRipple(
                            center = Offset(fx.x, fx.y),
                            progress = primaryProgress,
                            reducedMotion = reducedMotion,
                            accent = FxPalette.IceBlue
                        )
                    }
                    val secondElapsed = elapsedMs - fx.secondRippleDelayMs
                    if (secondElapsed > 0f) {
                        val secondaryProgress = (secondElapsed / 360f).coerceIn(0f, 1f)
                        if (secondaryProgress < 1f) {
                            drawTapRipple(
                                center = Offset(fx.x, fx.y),
                                progress = secondaryProgress,
                                reducedMotion = reducedMotion,
                                accent = FxPalette.IrisIndigo
                            )
                        }
                    }
                }

                is ToolActionFx.LongPressCharge -> drawLongPressCharge(
                    fx = fx,
                    elapsedMs = elapsedMs,
                    reducedMotion = reducedMotion
                )

                is ToolActionFx.SwipeComet -> drawSwipeComet(
                    fx = fx,
                    progress = progress,
                    reducedMotion = reducedMotion,
                    fullPath = swipeFullPath,
                    tailPath = swipeTailPath,
                    corePath = swipeCorePath,
                    measure = swipeMeasure
                )

                is ToolActionFx.PerceptionAura -> drawPerceptionAura(
                    fx = fx,
                    progress = progress,
                    reducedMotion = reducedMotion
                )

                is ToolActionFx.ScreenshotShutter -> drawScreenshotShutter(
                    fx = fx,
                    progress = progress,
                    reducedMotion = reducedMotion
                )

                is ToolActionFx.InputFieldShimmer -> drawInputShimmer(
                    fx = fx,
                    progress = progress,
                    reducedMotion = reducedMotion
                )

                is ToolActionFx.NavGestureCue -> drawNavCue(
                    kind = fx.kind,
                    progress = progress,
                    reducedMotion = reducedMotion,
                    chevronPath = navPath
                )
            }
        }
    }
}

private fun DrawScope.drawTapRipple(
    center: Offset,
    progress: Float,
    reducedMotion: Boolean,
    accent: Color = FxPalette.IceBlue
) {
    val d = density
    val eased = easeOutCubic(progress)
    val fade = (1f - progress).pow(1.35f)

    if (reducedMotion) {
        val alpha = sin(progress * PI).toFloat().coerceIn(0f, 1f)
        drawCircle(
            color = accent.copy(alpha = 0.22f * alpha),
            radius = 22f * d,
            center = center
        )
        drawCircle(
            color = FxPalette.SpecularWhite.copy(alpha = 0.85f * alpha),
            radius = 5f * d,
            center = center
        )
        return
    }

    // Soft translucent halo
    val haloRadius = (10f + 34f * eased) * d
    drawCircle(
        color = accent.copy(alpha = 0.16f * fade),
        radius = haloRadius,
        center = center
    )

    // Primary crisp expanding ring
    val outerRadius = (8f + 30f * eased) * d
    drawCircle(
        color = accent.copy(alpha = 0.78f * fade),
        radius = outerRadius,
        center = center,
        style = Stroke(width = (2.4f - 1.2f * eased).coerceAtLeast(0.8f) * d)
    )

    // Secondary specular inner ring
    val innerRadius = (4f + 19f * easeOutQuad(progress)) * d
    drawCircle(
        color = FxPalette.SpecularWhite.copy(alpha = 0.65f * fade),
        radius = innerRadius,
        center = center,
        style = Stroke(width = 1.2f * d)
    )

    // Precision specular dot
    val dotFade = (1f - (progress * 1.45f).coerceIn(0f, 1f))
    if (dotFade > 0.01f) {
        drawCircle(
            color = FxPalette.SpecularWhite.copy(alpha = 0.95f * dotFade),
            radius = (4.5f - 1.8f * progress) * d,
            center = center
        )
    }
}

private fun DrawScope.drawLongPressCharge(
    fx: ToolActionFx.LongPressCharge,
    elapsedMs: Float,
    reducedMotion: Boolean
) {
    val d = density
    val center = Offset(fx.x, fx.y)
    val holdMs = fx.holdDurationMs.coerceAtLeast(100L).toFloat()

    if (elapsedMs <= holdMs) {
        val charge = (elapsedMs / holdMs).coerceIn(0f, 1f)
        val radius = (22f + if (reducedMotion) 0f else 4f * charge) * d
        // Subtle luminous fill
        drawCircle(
            color = FxPalette.IrisIndigo.copy(alpha = 0.12f + 0.12f * charge),
            radius = radius,
            center = center
        )
        // Base faint track
        drawCircle(
            color = FxPalette.SpecularWhite.copy(alpha = 0.22f),
            radius = radius,
            center = center,
            style = Stroke(width = 2.4f * d)
        )
        // Radial charging arc
        val topLeft = Offset(center.x - radius, center.y - radius)
        val arcSize = Size(radius * 2f, radius * 2f)
        drawArc(
            color = FxPalette.IceBlue.copy(alpha = 0.92f),
            startAngle = -90f,
            sweepAngle = 360f * charge,
            useCenter = false,
            topLeft = topLeft,
            size = arcSize,
            style = Stroke(width = 3.0f * d, cap = StrokeCap.Round)
        )
        drawCircle(
            color = FxPalette.SpecularWhite.copy(alpha = 0.9f),
            radius = 4.2f * d,
            center = center
        )
    } else {
        // Release bloom
        val releaseDuration = (fx.durationMs - fx.holdDurationMs).coerceAtLeast(100L).toFloat()
        val p = ((elapsedMs - holdMs) / releaseDuration).coerceIn(0f, 1f)
        val eased = easeOutCubic(p)
        val fade = 1f - p
        val radius = (26f + if (reducedMotion) 0f else 22f * eased) * d
        drawCircle(
            color = FxPalette.MintEmerald.copy(alpha = 0.20f * fade),
            radius = radius,
            center = center
        )
        drawCircle(
            color = FxPalette.MintEmerald.copy(alpha = 0.85f * fade),
            radius = radius,
            center = center,
            style = Stroke(width = (2.6f * fade).coerceAtLeast(0.8f) * d)
        )
    }
}

private fun DrawScope.drawSwipeComet(
    fx: ToolActionFx.SwipeComet,
    progress: Float,
    reducedMotion: Boolean,
    fullPath: Path,
    tailPath: Path,
    corePath: Path,
    measure: PathMeasure
) {
    val d = density
    fullPath.reset()
    fullPath.moveTo(fx.startX, fx.startY)
    fullPath.quadraticTo(fx.controlX, fx.controlY, fx.endX, fx.endY)

    if (reducedMotion) {
        val alpha = sin(progress * PI).toFloat().coerceIn(0f, 1f)
        drawPath(
            path = fullPath,
            color = FxPalette.IceBlue.copy(alpha = 0.45f * alpha),
            style = Stroke(width = 4f * d, cap = StrokeCap.Round)
        )
        return
    }

    measure.setPath(fullPath, forceClosed = false)
    val totalLen = measure.length
    if (totalLen <= 1f) return

    val headT = easeOutCubic((progress * 1.12f).coerceIn(0f, 1f))
    val tailT = easeInQuad(((progress - 0.14f) / 0.86f).coerceIn(0f, 1f))
    val headDist = (totalLen * headT).coerceIn(0f, totalLen)
    val tailDist = (totalLen * tailT).coerceIn(0f, headDist)
    val fade = (1f - ((progress - 0.70f) / 0.30f).coerceIn(0f, 1f))

    if (headDist - tailDist > 1f) {
        tailPath.reset()
        measure.getSegment(tailDist, headDist, tailPath, startWithMoveTo = true)

        // Outer luminous halo
        drawPath(
            path = tailPath,
            color = FxPalette.IrisIndigo.copy(alpha = 0.22f * fade),
            style = Stroke(width = 14f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        // Mid accent ribbon
        drawPath(
            path = tailPath,
            color = FxPalette.IceBlue.copy(alpha = 0.68f * fade),
            style = Stroke(width = 5.5f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Bright white comet core near the leading edge
        val coreStart = (headDist - (headDist - tailDist) * 0.48f).coerceAtLeast(tailDist)
        corePath.reset()
        measure.getSegment(coreStart, headDist, corePath, startWithMoveTo = true)
        drawPath(
            path = corePath,
            color = FxPalette.SpecularWhite.copy(alpha = 0.92f * fade),
            style = Stroke(width = 2.4f * d, cap = StrokeCap.Round)
        )
    }

    val headPos = measure.getPosition(headDist)
    if (headPos != Offset.Unspecified) {
        drawCircle(
            color = FxPalette.IceBlue.copy(alpha = 0.34f * fade),
            radius = 12f * d,
            center = headPos
        )
        drawCircle(
            color = FxPalette.SpecularWhite.copy(alpha = 0.95f * fade),
            radius = 4.2f * d,
            center = headPos
        )
    }
}

private fun DrawScope.drawPerceptionAura(
    fx: ToolActionFx.PerceptionAura,
    progress: Float,
    reducedMotion: Boolean
) {
    val d = density
    val envelope = sin(progress * PI).toFloat().coerceIn(0f, 1f)
    val cornerRadius = 32f * d

    // Subtle Apple Intelligence-inspired luminous edge aura (ultra-low opacity so content stays readable)
    val outerWidth = 10f * d
    val innerWidth = 3.2f * d
    val phaseColor = when {
        reducedMotion -> FxPalette.IceBlue
        progress < 0.33f -> FxPalette.IceBlue
        progress < 0.66f -> FxPalette.IrisIndigo
        else -> FxPalette.OrchidPink
    }

    drawRoundRect(
        color = phaseColor.copy(alpha = 0.14f * envelope),
        topLeft = Offset(outerWidth * 0.5f, outerWidth * 0.5f),
        size = Size(
            (size.width - outerWidth).coerceAtLeast(1f),
            (size.height - outerWidth).coerceAtLeast(1f)
        ),
        cornerRadius = CornerRadius(cornerRadius, cornerRadius),
        style = Stroke(width = outerWidth)
    )
    drawRoundRect(
        color = FxPalette.SpecularWhite.copy(alpha = 0.24f * envelope),
        topLeft = Offset(innerWidth, innerWidth),
        size = Size(
            (size.width - innerWidth * 2f).coerceAtLeast(1f),
            (size.height - innerWidth * 2f).coerceAtLeast(1f)
        ),
        cornerRadius = CornerRadius(cornerRadius, cornerRadius),
        style = Stroke(width = innerWidth)
    )

    // Soft highlight boxes around matched nodes (capped at 6 by ToolActionFxBus)
    val boxRadius = 10f * d
    for (i in fx.highlightBounds.indices) {
        val rect = fx.highlightBounds[i]
        if (rect.width <= 0f || rect.height <= 0f) continue
        val pad = 3f * d
        val topLeft = Offset((rect.left - pad).coerceAtLeast(0f), (rect.top - pad).coerceAtLeast(0f))
        val boxSize = Size(rect.width + pad * 2f, rect.height + pad * 2f)
        drawRoundRect(
            color = FxPalette.IceBlue.copy(alpha = 0.10f * envelope),
            topLeft = topLeft,
            size = boxSize,
            cornerRadius = CornerRadius(boxRadius, boxRadius)
        )
        drawRoundRect(
            color = FxPalette.IceBlue.copy(alpha = 0.72f * envelope),
            topLeft = topLeft,
            size = boxSize,
            cornerRadius = CornerRadius(boxRadius, boxRadius),
            style = Stroke(width = 1.8f * d)
        )
    }
}

private fun DrawScope.drawScreenshotShutter(
    fx: ToolActionFx.ScreenshotShutter,
    progress: Float,
    reducedMotion: Boolean
) {
    val d = density
    val envelope = sin(progress * PI).toFloat().coerceIn(0f, 1f)
    val inset = if (reducedMotion) 18f * d else (24f - 6f * easeOutCubic(progress)) * d

    val left: Float
    val top: Float
    val right: Float
    val bottom: Float
    if (fx.cropRect != null && fx.cropRect.width > 10f && fx.cropRect.height > 10f) {
        left = fx.cropRect.left.coerceIn(0f, size.width)
        top = fx.cropRect.top.coerceIn(0f, size.height)
        right = fx.cropRect.right.coerceIn(left + 1f, size.width)
        bottom = fx.cropRect.bottom.coerceIn(top + 1f, size.height)
    } else {
        left = inset
        top = inset
        right = (size.width - inset).coerceAtLeast(left + 1f)
        bottom = (size.height - inset).coerceAtLeast(top + 1f)
    }

    // Subtle glass flash tint (never opaque)
    drawRect(
        color = FxPalette.SpecularWhite.copy(alpha = 0.09f * envelope),
        topLeft = Offset(left, top),
        size = Size(right - left, bottom - top)
    )

    // Crisp camera viewfinder corner brackets
    val arm = (minOf(right - left, bottom - top) * 0.12f).coerceIn(18f * d, 38f * d)
    val strokePx = 2.8f * d
    val bracketColor = FxPalette.SpecularWhite.copy(alpha = 0.92f * envelope)

    // Top-left
    drawLine(bracketColor, Offset(left, top), Offset(left + arm, top), strokePx, StrokeCap.Round)
    drawLine(bracketColor, Offset(left, top), Offset(left, top + arm), strokePx, StrokeCap.Round)
    // Top-right
    drawLine(bracketColor, Offset(right, top), Offset(right - arm, top), strokePx, StrokeCap.Round)
    drawLine(bracketColor, Offset(right, top), Offset(right, top + arm), strokePx, StrokeCap.Round)
    // Bottom-left
    drawLine(bracketColor, Offset(left, bottom), Offset(left + arm, bottom), strokePx, StrokeCap.Round)
    drawLine(bracketColor, Offset(left, bottom), Offset(left, bottom - arm), strokePx, StrokeCap.Round)
    // Bottom-right
    drawLine(bracketColor, Offset(right, bottom), Offset(right - arm, bottom), strokePx, StrokeCap.Round)
    drawLine(bracketColor, Offset(right, bottom), Offset(right, bottom - arm), strokePx, StrokeCap.Round)
}

private fun DrawScope.drawInputShimmer(
    fx: ToolActionFx.InputFieldShimmer,
    progress: Float,
    reducedMotion: Boolean
) {
    val d = density
    val rect = fx.bounds
    val envelope = sin(progress * PI).toFloat().coerceIn(0f, 1f)
    val pad = 3f * d
    val left = (rect.left - pad).coerceAtLeast(0f)
    val top = (rect.top - pad).coerceAtLeast(0f)
    val w = (rect.width + pad * 2f).coerceAtLeast(4f)
    val h = (rect.height + pad * 2f).coerceAtLeast(4f)
    val radius = CornerRadius(12f * d, 12f * d)

    drawRoundRect(
        color = FxPalette.IceBlue.copy(alpha = 0.12f * envelope),
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = radius
    )
    drawRoundRect(
        color = FxPalette.IceBlue.copy(alpha = 0.78f * envelope),
        topLeft = Offset(left, top),
        size = Size(w, h),
        cornerRadius = radius,
        style = Stroke(width = 2.0f * d)
    )

    if (!reducedMotion) {
        // Travelling specular glint along the top edge of the input field
        val glintX = left + w * easeOutCubic(progress)
        drawCircle(
            color = FxPalette.SpecularWhite.copy(alpha = 0.90f * envelope),
            radius = 4.5f * d,
            center = Offset(glintX, top)
        )
    }
}

private fun DrawScope.drawNavCue(
    kind: NavCueKind,
    progress: Float,
    reducedMotion: Boolean,
    chevronPath: Path
) {
    val d = density
    val envelope = sin(progress * PI).toFloat().coerceIn(0f, 1f)
    val slide = if (reducedMotion) 0f else easeOutCubic(progress) * 10f * d

    when (kind) {
        NavCueKind.BACK -> {
            val centerY = size.height * 0.52f
            val baseX = 18f * d + slide
            val halfH = 11f * d
            val depth = 7f * d
            drawCircle(
                color = FxPalette.IceBlue.copy(alpha = 0.18f * envelope),
                radius = 20f * d,
                center = Offset(baseX + depth * 0.4f, centerY)
            )
            chevronPath.reset()
            chevronPath.moveTo(baseX + depth, centerY - halfH)
            chevronPath.lineTo(baseX, centerY)
            chevronPath.lineTo(baseX + depth, centerY + halfH)
            drawPath(
                path = chevronPath,
                color = FxPalette.SpecularWhite.copy(alpha = 0.92f * envelope),
                style = Stroke(width = 2.8f * d, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        NavCueKind.HOME, NavCueKind.RECENTS -> {
            val barW = if (kind == NavCueKind.HOME) 128f * d else 156f * d
            val barH = 5f * d
            val lift = if (reducedMotion) 0f else easeOutCubic(progress) * 14f * d
            val topY = (size.height - 20f * d - lift).coerceAtLeast(0f)
            val leftX = (size.width - barW) * 0.5f
            val accent = if (kind == NavCueKind.HOME) FxPalette.IceBlue else FxPalette.WarmApricot
            drawRoundRect(
                color = accent.copy(alpha = 0.28f * envelope),
                topLeft = Offset(leftX - 8f * d, topY - 4f * d),
                size = Size(barW + 16f * d, barH + 8f * d),
                cornerRadius = CornerRadius(10f * d, 10f * d)
            )
            drawRoundRect(
                color = FxPalette.SpecularWhite.copy(alpha = 0.92f * envelope),
                topLeft = Offset(leftX, topY),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barH, barH)
            )
        }

        NavCueKind.NOTIFICATIONS, NavCueKind.QUICK_SETTINGS -> {
            val barW = 120f * d
            val barH = 4.5f * d
            val drop = if (reducedMotion) 0f else easeOutCubic(progress) * 12f * d
            val topY = 14f * d + drop
            val leftX = (size.width - barW) * 0.5f
            drawRoundRect(
                color = FxPalette.IceBlue.copy(alpha = 0.28f * envelope),
                topLeft = Offset(leftX - 8f * d, topY - 3f * d),
                size = Size(barW + 16f * d, barH + 6f * d),
                cornerRadius = CornerRadius(10f * d, 10f * d)
            )
            drawRoundRect(
                color = FxPalette.SpecularWhite.copy(alpha = 0.88f * envelope),
                topLeft = Offset(leftX, topY),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barH, barH)
            )
        }
    }
}

private fun easeOutCubic(t: Float): Float {
    val inv = 1f - t.coerceIn(0f, 1f)
    return 1f - inv * inv * inv
}

private fun easeOutQuad(t: Float): Float {
    val inv = 1f - t.coerceIn(0f, 1f)
    return 1f - inv * inv
}

private fun easeInQuad(t: Float): Float {
    val c = t.coerceIn(0f, 1f)
    return c * c
}

private fun isReducedMotion(context: Context): Boolean {
    return runCatching {
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1.0f
        )
        scale <= 0.05f
    }.getOrDefault(false)
}
