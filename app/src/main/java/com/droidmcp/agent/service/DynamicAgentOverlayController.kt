package com.droidmcp.agent.service

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import com.droidmcp.agent.domain.AgentPillState
import com.droidmcp.agent.domain.HitlDecision
import com.droidmcp.agent.domain.HitlRequest
import com.droidmcp.agent.security.AgentActivityBus
import com.droidmcp.agent.security.HitlPrompter
import com.example.ui.theme.DroidMcpTheme
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LiquidAmber
import com.example.ui.theme.LiquidCoral
import com.example.ui.theme.LiquidCyan
import com.example.ui.theme.LiquidEmerald
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DynamicAgentOverlayController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val activityBus: AgentActivityBus
) : HitlPrompter {

    private var windowManager: WindowManager? = null
    private var composeView: ComposeView? = null
    private var lifecycleOwner: OverlayLifecycleOwner? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    suspend fun attachIfPermitted() = withContext(Dispatchers.Main) {
        if (composeView != null) return@withContext
        if (!Settings.canDrawOverlays(context)) return@withContext
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val owner = OverlayLifecycleOwner().apply { onCreate(); onResume() }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = 36
            }

            val view = ComposeView(context).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
                setViewTreeLifecycleOwner(owner)
                setViewTreeViewModelStoreOwner(owner)
                setViewTreeSavedStateRegistryOwner(owner)
                setContent {
                    DroidMcpTheme(darkTheme = true) {
                        val state by activityBus.pillState.collectAsState()
                        DynamicAgentPill(state = state)
                    }
                }
            }

            wm.addView(view, params)
            windowManager = wm
            composeView = view
            lifecycleOwner = owner
            layoutParams = params
        }.onFailure { err ->
            Log.w(TAG, "Unable to attach DynamicAgentPill overlay: ${err.message}")
        }
    }

    fun detach() {
        val view = composeView ?: return
        val wm = windowManager
        val owner = lifecycleOwner
        composeView = null
        windowManager = null
        lifecycleOwner = null
        layoutParams = null
        runCatching {
            view.post {
                runCatching { wm?.removeViewImmediate(view) }
                runCatching { owner?.onDestroy() }
            }
        }
    }

    override suspend fun requestApproval(request: HitlRequest): HitlDecision {
        attachIfPermitted()
        val deferred = CompletableDeferred<HitlDecision>()
        activityBus.setAwaitingHitl(request) { decision ->
            if (!deferred.isCompleted) {
                deferred.complete(decision)
            }
        }
        return try {
            deferred.await()
        } finally {
            activityBus.setIdle()
        }
    }

    private class OverlayLifecycleOwner :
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
        private const val TAG = "DynamicAgentOverlay"
    }
}

@Composable
fun DynamicAgentPill(
    state: AgentPillState,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(28.dp)
    val rimColor = when (state) {
        AgentPillState.Idle -> LiquidEmerald.copy(alpha = 0.45f)
        is AgentPillState.Executing -> LiquidCyan.copy(alpha = 0.75f)
        is AgentPillState.AwaitingHitl -> LiquidAmber.copy(alpha = 0.85f)
    }

    Box(
        modifier = modifier
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .widthIn(min = 128.dp, max = 340.dp)
            .shadow(16.dp, shape)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xF20F172A), Color(0xF7060A13))
                )
            )
            .border(1.dp, rimColor, shape)
            .animateContentSize(animationSpec = spring(dampingRatio = 0.75f, stiffness = 350f))
    ) {
        AnimatedContent(targetState = state, label = "dynamicPillContent") { pill ->
            when (pill) {
                AgentPillState.Idle -> {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(LiquidEmerald)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "MCP Live",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }

                is AgentPillState.Executing -> {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.SmartToy,
                            contentDescription = "Agent Executing",
                            tint = LiquidCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = pill.summary,
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                is AgentPillState.AwaitingHitl -> {
                    HitlApprovalPillCard(
                        request = pill.request,
                        onDecision = pill.onDecision
                    )
                }
            }
        }
    }
}

@Composable
private fun HitlApprovalPillCard(
    request: HitlRequest,
    onDecision: (HitlDecision) -> Unit
) {
    var remainingFraction by remember(request.requestId) { mutableFloatStateOf(1f) }
    LaunchedEffect(request.requestId) {
        val totalMs = (request.timeoutSec * 1_000L).coerceAtLeast(1_000L)
        val started = System.currentTimeMillis()
        while (remainingFraction > 0f) {
            val elapsed = System.currentTimeMillis() - started
            remainingFraction = (1f - elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
            delay(80L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Security,
                contentDescription = "Approval Required",
                tint = LiquidAmber,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Approve MCP Action",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = Color.White
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${(remainingFraction * request.timeoutSec).toInt()}s",
                style = MaterialTheme.typography.labelMedium,
                color = LiquidAmber
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = request.summary,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.92f)
        )
        if (request.argsPreview != "{}") {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = request.argsPreview,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                color = LiquidCyan.copy(alpha = 0.9f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { remainingFraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(50)),
            color = LiquidAmber,
            trackColor = Color.White.copy(alpha = 0.14f)
        )
        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { onDecision(HitlDecision.DENY) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = LiquidCoral)
            ) {
                Icon(Icons.Default.Close, contentDescription = "Deny", modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Deny", maxLines = 1)
            }
            Button(
                onClick = { onDecision(HitlDecision.ALLOW_ONCE) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = LiquidCyan, contentColor = Color.Black)
            ) {
                Icon(Icons.Default.Check, contentDescription = "Allow Once", modifier = Modifier.size(14.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Once", maxLines = 1)
            }
            Button(
                onClick = { onDecision(HitlDecision.ALLOW_5_MIN) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = LiquidEmerald, contentColor = Color.Black)
            ) {
                Text("5 Min", maxLines = 1)
            }
        }
    }
}
