package com.alfred.wearbridge.ui.remote

import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alfred.wearbridge.WearBridgeApp
import com.alfred.wearbridge.core.config.ThemeMode
import com.alfred.wearbridge.core.watchlink.WatchRemoteControlProtocol
import com.alfred.wearbridge.data.watchlink.WatchRemoteControlManager
import com.alfred.wearbridge.data.watchlink.WatchRemoteSessionPhase
import com.alfred.wearbridge.data.watchlink.WatchRemoteSessionState
import com.alfred.wearbridge.ui.components.StatusPill
import com.alfred.wearbridge.ui.theme.WearBridgeTheme
import com.alfred.wearbridge.ui.theme.WearBridgeTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * Full-screen watch remote mirroring and touch/key/bezel/text control console.
 *
 * Uses a dark OLED cockpit canvas with a hardware-accelerated `TextureView` clipped cleanly to
 * the watch's circular (or square) outline, surrounded by an interactive virtual rotary bezel ring.
 */
class WatchRemoteControlActivity : ComponentActivity() {

    private lateinit var manager: WatchRemoteControlManager
    private val textureViewRef = AtomicReference<TextureView?>(null)
    private var pausedForBackground = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        manager = WearBridgeApp.from(this).watchRemoteControlManager
        if (!manager.state.value.isActive) {
            manager.startSession()
        }

        setContent {
            val state by manager.state.collectAsStateWithLifecycle()
            WearBridgeTheme(themeMode = ThemeMode.DARK) {
                WatchRemoteControlScreen(
                    state = state,
                    manager = manager,
                    textureViewRef = textureViewRef,
                    onExit = {
                        manager.stopSession("用户退出远程控屏")
                        finish()
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (pausedForBackground) {
            pausedForBackground = false
            if (!manager.state.value.isActive) {
                manager.startSession(manager.state.value.qualityPreset)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !isFinishing && manager.state.value.isActive) {
            pausedForBackground = true
            manager.stopSession("控屏已退至后台，自动暂停串流以节省手表电量")
        }
    }

    override fun onDestroy() {
        if (isFinishing) {
            manager.stopSession("用户关闭控屏页面")
        }
        super.onDestroy()
    }

    companion object {
        fun createIntent(context: Context): Intent {
            return Intent(context, WatchRemoteControlActivity::class.java)
        }
    }
}

@Composable
private fun WatchRemoteControlScreen(
    state: WatchRemoteSessionState,
    manager: WatchRemoteControlManager,
    textureViewRef: AtomicReference<TextureView?>,
    onExit: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    var textDraft by remember { mutableStateOf("") }

    val showToast: (String) -> Unit = { msg ->
        scope.launch {
            snackbarHostState.showSnackbar(msg)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Top HUD Header
            RemoteHudHeader(
                state = state,
                onBack = onExit,
                onSelectPreset = { preset ->
                    manager.setQualityPreset(preset)
                    showToast("已切换画质：${preset.label}")
                },
            )

            // Centerpiece: Watch Mirror Viewport + Virtual Rotary Bezel
            WatchMirrorBezelStage(
                state = state,
                manager = manager,
                textureViewRef = textureViewRef,
                onBezelTick = { delta ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    manager.sendRotary(delta)
                },
                onReconnect = {
                    manager.startSession(state.qualityPreset)
                },
            )

            // Primary Hardware Key Dock
            RemoteHardwareKeyDock(
                enabled = state.phase == WatchRemoteSessionPhase.CONNECTED,
                onBack = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    manager.sendKey(WatchRemoteControlProtocol.KEYCODE_BACK)
                },
                onHome = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    manager.sendKey(WatchRemoteControlProtocol.KEYCODE_HOME)
                },
                onPowerClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    manager.sendKey(WatchRemoteControlProtocol.KEYCODE_POWER)
                },
                onPowerLongPress = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    manager.sendKey(
                        WatchRemoteControlProtocol.KEYCODE_POWER,
                        WatchRemoteControlProtocol.KEY_ACTION_LONG_PRESS,
                    )
                    showToast("已发送长按电源键")
                },
                onScrollUp = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    manager.sendRotary(1.5f)
                },
                onScrollDown = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    manager.sendRotary(-1.5f)
                },
            )

            // Utility Strip (Screenshot, IDR Refresh, Clipboard Paste, Volume)
            RemoteUtilityStrip(
                connected = state.phase == WatchRemoteSessionPhase.CONNECTED,
                hasFrame = state.hasVideoFrame,
                onScreenshot = {
                    val view = textureViewRef.get()
                    val bmp = view?.bitmap
                    if (bmp == null) {
                        showToast("当前尚无画面可截图")
                    } else {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                saveWatchScreenshot(context, bmp, isRound = state.isRound)
                            }
                            if (saved != null) {
                                showToast("已保存手表截图：$saved")
                            } else {
                                showToast("保存截图失败")
                            }
                        }
                    }
                },
                onRefreshIdr = {
                    manager.requestIdr()
                    showToast("已请求刷新关键帧")
                },
                onPasteClipboard = {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                    if (clipText.isEmpty()) {
                        showToast("手机剪贴板为空")
                    } else if (manager.sendText(clipText, submitEnter = false)) {
                        showToast("已发送剪贴板内容到手表")
                    }
                },
                onVolumeDown = {
                    manager.sendKey(WatchRemoteControlProtocol.KEYCODE_VOLUME_DOWN)
                },
                onVolumeUp = {
                    manager.sendKey(WatchRemoteControlProtocol.KEYCODE_VOLUME_UP)
                },
            )

            // Phone Keyboard -> Watch UTF-8 Text Input Bar
            RemoteTextInputBar(
                enabled = state.phase == WatchRemoteSessionPhase.CONNECTED,
                value = textDraft,
                onValueChange = { textDraft = it },
                onSend = { submitEnter ->
                    val payload = textDraft
                    if (payload.isNotEmpty() && manager.sendText(payload, submitEnter = submitEnter)) {
                        textDraft = ""
                        showToast(if (submitEnter) "已发送并回车" else "已发送到手表输入框")
                    }
                },
            )

            Spacer(Modifier.height(8.dp))
        }

        SnackbarHost(
            state = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 12.dp),
        )
    }
}

@Composable
private fun RemoteHudHeader(
    state: WatchRemoteSessionState,
    onBack: () -> Unit,
    onSelectPreset: (WatchRemoteControlProtocol.QualityPreset) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    val (pillText, pillFg, pillBg, pillDot) = when (state.phase) {
        WatchRemoteSessionPhase.CONNECTED -> {
            Quad(state.transportLabel, colors.onSuccessContainer, colors.successContainer, colors.success)
        }
        WatchRemoteSessionPhase.CONNECTING -> {
            Quad("连接中", colors.onPrimaryContainer, colors.primaryContainer, colors.primary)
        }
        WatchRemoteSessionPhase.ERROR -> {
            Quad("连接异常", colors.onDangerContainer, colors.dangerContainer, colors.danger)
        }
        WatchRemoteSessionPhase.ENDED -> {
            Quad("已断开", colors.inkSecondary, colors.well, null)
        }
        WatchRemoteSessionPhase.IDLE -> {
            Quad("准备中", colors.inkSecondary, colors.well, null)
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = MiuixIcons.Back,
                    contentDescription = "关闭控屏",
                    modifier = Modifier.size(22.dp),
                    tint = colors.inkPrimary,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.watchModel.ifBlank { "Galaxy Watch" },
                    style = type.rowTitle,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val telemetryLine = buildString {
                    if (state.phase == WatchRemoteSessionPhase.CONNECTED) {
                        val fps = if (state.decodedFps > 0) state.decodedFps else state.encodedFps
                        append("$fps fps")
                        state.rttMs?.let { rtt ->
                            append(" · ${rtt}ms")
                        }
                        if (state.videoWidth > 0 && state.videoHeight > 0) {
                            append(" · ${state.videoWidth}×${state.videoHeight}")
                        }
                    } else {
                        append(state.statusText)
                    }
                }
                Text(
                    text = telemetryLine,
                    style = type.monoMeta,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            StatusPill(
                text = pillText,
                contentColor = pillFg,
                containerColor = pillBg,
                dotColor = pillDot,
            )
        }

        // Quality preset selector strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(WearBridgeTokens.SegmentOuterShape)
                .background(colors.card)
                .border(WearBridgeTokens.HairlineBorder, colors.cardBorder, WearBridgeTokens.SegmentOuterShape)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "画质",
                style = type.caption,
                color = colors.inkTertiary,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
            for (preset in WatchRemoteControlProtocol.QualityPreset.entries) {
                val selected = state.qualityPreset == preset
                val btClamped = state.transport == WatchRemoteControlProtocol.TRANSPORT_BT_RFCOMM &&
                    preset == WatchRemoteControlProtocol.QualityPreset.HIGH
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 34.dp)
                        .clip(WearBridgeTokens.SegmentInnerShape)
                        .background(if (selected) colors.primaryContainer else Color.Transparent)
                        .clickable(
                            enabled = !btClamped,
                            role = Role.RadioButton,
                            onClick = { onSelectPreset(preset) },
                        )
                        .alpha(if (btClamped) 0.4f else 1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (btClamped) "${preset.label}(Wi-Fi)" else preset.label,
                        style = type.chip.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (selected) colors.onPrimaryContainer else colors.inkSecondary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun WatchMirrorBezelStage(
    state: WatchRemoteSessionState,
    manager: WatchRemoteControlManager,
    textureViewRef: AtomicReference<TextureView?>,
    onBezelTick: (Float) -> Unit,
    onReconnect: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    val isRound = state.isRound

    // Outer interactive watch case + virtual rotary bezel ring
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 352.dp)
            .aspectRatio(1f)
            .clip(if (isRound) CircleShape else RoundedCornerShape(40.dp))
            .background(Color(0xFF11141B))
            .border(
                width = 1.5.dp,
                color = if (state.phase == WatchRemoteSessionPhase.CONNECTED) {
                    colors.primary.copy(alpha = 0.45f)
                } else {
                    colors.controlBorder
                },
                shape = if (isRound) CircleShape else RoundedCornerShape(40.dp),
            )
            .pointerInput(state.phase == WatchRemoteSessionPhase.CONNECTED, isRound) {
                if (state.phase != WatchRemoteSessionPhase.CONNECTED || !isRound) {
                    return@pointerInput
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val outerRadius = min(cx, cy)
                    val innerRadius = outerRadius * 0.80f
                    val startDist = hypot(down.position.x - cx, down.position.y - cy)
                    if (startDist < innerRadius) {
                        return@awaitEachGesture
                    }
                    down.consume()
                    var prevAngle = atan2(down.position.y - cy, down.position.x - cx)
                    var accumRad = 0f
                    val stepRad = (PI / 15.0).toFloat() // 12 degrees per bezel detent

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            break
                        }
                        change.consume()
                        val curAngle = atan2(change.position.y - cy, change.position.x - cx)
                        var delta = curAngle - prevAngle
                        if (delta > PI.toFloat()) {
                            delta -= (2.0 * PI).toFloat()
                        } else if (delta < -PI.toFloat()) {
                            delta += (2.0 * PI).toFloat()
                        }
                        prevAngle = curAngle
                        accumRad += delta
                        while (accumRad >= stepRad) {
                            accumRad -= stepRad
                            // Clockwise -> scroll down (negative AXIS_SCROLL)
                            onBezelTick(-1.0f)
                        }
                        while (accumRad <= -stepRad) {
                            accumRad += stepRad
                            // Counter-clockwise -> scroll up (positive AXIS_SCROLL)
                            onBezelTick(1.0f)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // Subtle 24-tick bezel markers around the watch dial
        if (isRound) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val rOuter = min(cx, cy) - 7.dp.toPx()
                val rInnerMajor = rOuter - 7.dp.toPx()
                val rInnerMinor = rOuter - 4.dp.toPx()
                for (i in 0 until 24) {
                    val angle = (i * 15.0) * PI / 180.0
                    val isMajor = i % 6 == 0
                    val rStart = if (isMajor) rInnerMajor else rInnerMinor
                    val cosA = cos(angle).toFloat()
                    val sinA = sin(angle).toFloat()
                    drawLine(
                        color = if (isMajor) Color(0x66A8B2C2) else Color(0x33A8B2C2),
                        start = Offset(cx + cosA * rStart, cy + sinA * rStart),
                        end = Offset(cx + cosA * rOuter, cy + sinA * rOuter),
                        strokeWidth = if (isMajor) 2.dp.toPx() else 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }

        // Inner actual watch screen viewport
        val screenShape = if (isRound) CircleShape else RoundedCornerShape(28.dp)
        Box(
            modifier = Modifier
                .fillMaxSize(0.84f)
                .clip(screenShape)
                .background(Color.Black)
                .border(1.dp, Color(0x33FFFFFF), screenShape)
                .pointerInput(state.phase == WatchRemoteSessionPhase.CONNECTED) {
                    if (state.phase != WatchRemoteSessionPhase.CONNECTED) {
                        return@pointerInput
                    }
                    awaitPointerEventScope {
                        val pointerIds = LinkedHashMap<Long, Int>()
                        while (true) {
                            val event = awaitPointerEvent()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)

                            when (event.type) {
                                PointerEventType.Press -> {
                                    for (change in event.changes) {
                                        if (change.pressed && !pointerIds.containsKey(change.id.value)) {
                                            val slot = allocatePointerSlot(pointerIds)
                                            pointerIds[change.id.value] = slot
                                            val action = if (pointerIds.size == 1) {
                                                WatchRemoteControlProtocol.TOUCH_ACTION_DOWN
                                            } else {
                                                WatchRemoteControlProtocol.TOUCH_ACTION_POINTER_DOWN
                                            }
                                            manager.sendTouch(
                                                action = action,
                                                pointerId = slot,
                                                xFraction = (change.position.x / w).coerceIn(0f, 1f),
                                                yFraction = (change.position.y / h).coerceIn(0f, 1f),
                                            )
                                            change.consume()
                                        }
                                    }
                                }

                                PointerEventType.Move -> {
                                    for (change in event.changes) {
                                        val slot = pointerIds[change.id.value] ?: continue
                                        if (change.pressed) {
                                            manager.sendTouch(
                                                action = WatchRemoteControlProtocol.TOUCH_ACTION_MOVE,
                                                pointerId = slot,
                                                xFraction = (change.position.x / w).coerceIn(0f, 1f),
                                                yFraction = (change.position.y / h).coerceIn(0f, 1f),
                                            )
                                            change.consume()
                                        }
                                    }
                                }

                                PointerEventType.Release -> {
                                    for (change in event.changes) {
                                        if (!change.pressed) {
                                            val slot = pointerIds.remove(change.id.value) ?: continue
                                            val action = if (pointerIds.isEmpty()) {
                                                WatchRemoteControlProtocol.TOUCH_ACTION_UP
                                            } else {
                                                WatchRemoteControlProtocol.TOUCH_ACTION_POINTER_UP
                                            }
                                            manager.sendTouch(
                                                action = action,
                                                pointerId = slot,
                                                xFraction = (change.position.x / w).coerceIn(0f, 1f),
                                                yFraction = (change.position.y / h).coerceIn(0f, 1f),
                                            )
                                            change.consume()
                                        }
                                    }
                                }

                                else -> {
                                    val anyPressed = event.changes.any { it.pressed }
                                    if (!anyPressed && pointerIds.isNotEmpty()) {
                                        val firstSlot = pointerIds.values.first()
                                        pointerIds.clear()
                                        manager.sendTouch(
                                            action = WatchRemoteControlProtocol.TOUCH_ACTION_CANCEL,
                                            pointerId = firstSlot,
                                            xFraction = 0.5f,
                                            yFraction = 0.5f,
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            var activeSurface by remember { mutableStateOf<Surface?>(null) }

            DisposableEffect(Unit) {
                onDispose {
                    val s = activeSurface
                    activeSurface = null
                    manager.detachSurface(s)
                    try {
                        s?.release()
                    } catch (_: Throwable) {
                    }
                    textureViewRef.set(null)
                }
            }

            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).apply {
                        isOpaque = false
                        clipToOutline = true
                        outlineProvider = WatchScreenOutlineProvider(isRound = isRound)
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(
                                surfaceTexture: SurfaceTexture,
                                width: Int,
                                height: Int,
                            ) {
                                val created = Surface(surfaceTexture)
                                activeSurface = created
                                manager.attachSurface(created)
                            }

                            override fun onSurfaceTextureSizeChanged(
                                surfaceTexture: SurfaceTexture,
                                width: Int,
                                height: Int,
                            ) {
                            }

                            override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                                val prev = activeSurface
                                activeSurface = null
                                manager.detachSurface(prev)
                                try {
                                    prev?.release()
                                } catch (_: Throwable) {
                                }
                                return true
                            }

                            override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {
                            }
                        }
                        textureViewRef.set(this)
                    }
                },
                update = { view ->
                    view.outlineProvider = WatchScreenOutlineProvider(isRound = isRound)
                    view.invalidateOutline()
                },
                modifier = Modifier.fillMaxSize(),
            )

            // Overlay states: Connecting / Waiting First Frame / Screen Off / Error
            when {
                state.phase == WatchRemoteSessionPhase.CONNECTING ||
                    (state.phase == WatchRemoteSessionPhase.CONNECTED && !state.hasVideoFrame) -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xC8000000))
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        InfiniteProgressIndicator(modifier = Modifier.size(32.dp))
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = state.statusText,
                            style = type.caption,
                            color = colors.inkPrimary,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                state.phase == WatchRemoteSessionPhase.CONNECTED && !state.screenAwake -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xB8000000))
                            .clickable(onClick = { manager.wakeWatch() })
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = "手表当前已息屏",
                            style = type.rowTitle,
                            color = colors.inkPrimary,
                        )
                        Spacer(Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .clip(WearBridgeTokens.PillShape)
                                .background(colors.primarySolid)
                                .padding(horizontal = 18.dp, vertical = 9.dp),
                        ) {
                            Text(
                                text = "轻触唤醒手表",
                                style = type.label.copy(fontWeight = FontWeight.SemiBold),
                                color = colors.onPrimary,
                            )
                        }
                    }
                }

                state.phase == WatchRemoteSessionPhase.ERROR ||
                    state.phase == WatchRemoteSessionPhase.ENDED -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xD80A0D12))
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = if (state.phase == WatchRemoteSessionPhase.ERROR) "连接未建立" else "控屏已断开",
                            style = type.rowTitle,
                            color = if (state.phase == WatchRemoteSessionPhase.ERROR) colors.danger else colors.inkPrimary,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = state.errorMessage ?: state.statusText,
                            style = type.caption,
                            color = colors.inkSecondary,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(14.dp))
                        TextButton(
                            text = "重新连接",
                            onClick = onReconnect,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                        )
                    }
                }
            }
        }
    }

    if (isRound && state.phase == WatchRemoteSessionPhase.CONNECTED) {
        Text(
            text = "直接点击/滑动表盘操控 · 沿外圈滑动模拟旋转表圈",
            style = type.caption,
            color = colors.inkTertiary,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteHardwareKeyDock(
    enabled: Boolean,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onPowerClick: () -> Unit,
    onPowerLongPress: () -> Unit,
    onScrollUp: () -> Unit,
    onScrollDown: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RemoteDockButton(
            label = "返回",
            enabled = enabled,
            modifier = Modifier.weight(1f),
            onClick = onBack,
        )
        RemoteDockButton(
            label = "主页",
            enabled = enabled,
            highlighted = true,
            modifier = Modifier.weight(1f),
            onClick = onHome,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(WearBridgeTokens.WellShape)
                .background(colors.card)
                .border(WearBridgeTokens.HairlineBorder, colors.controlBorder, WearBridgeTokens.WellShape)
                .combinedClickable(
                    enabled = enabled,
                    onClick = onPowerClick,
                    onLongClick = onPowerLongPress,
                )
                .padding(horizontal = 8.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "电源",
                    style = type.label.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.inkPrimary,
                    maxLines = 1,
                )
                Text(
                    text = "长按菜单",
                    style = type.caption,
                    color = colors.inkTertiary,
                    maxLines = 1,
                )
            }
        }
        RemoteDockButton(
            label = "表圈 ↑",
            enabled = enabled,
            modifier = Modifier.weight(0.85f),
            onClick = onScrollUp,
        )
        RemoteDockButton(
            label = "表圈 ↓",
            enabled = enabled,
            modifier = Modifier.weight(0.85f),
            onClick = onScrollDown,
        )
    }
}

@Composable
private fun RemoteUtilityStrip(
    connected: Boolean,
    hasFrame: Boolean,
    onScreenshot: () -> Unit,
    onRefreshIdr: () -> Unit,
    onPasteClipboard: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RemoteMiniPill(
            text = "截图保存",
            enabled = connected && hasFrame,
            onClick = onScreenshot,
        )
        RemoteMiniPill(
            text = "粘贴剪贴板",
            enabled = connected,
            onClick = onPasteClipboard,
        )
        RemoteMiniPill(
            text = "刷新画面",
            enabled = connected,
            onClick = onRefreshIdr,
        )
        RemoteMiniPill(
            text = "音量 -",
            enabled = connected,
            onClick = onVolumeDown,
        )
        RemoteMiniPill(
            text = "音量 +",
            enabled = connected,
            onClick = onVolumeUp,
        )
    }
}

@Composable
private fun RemoteTextInputBar(
    enabled: Boolean,
    value: String,
    onValueChange: (String) -> Unit,
    onSend: (submitEnter: Boolean) -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clip(WearBridgeTokens.CardShape)
            .background(colors.card)
            .border(WearBridgeTokens.HairlineBorder, colors.controlBorder, WearBridgeTokens.CardShape)
            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = "输入中文或英文，直接发到手表输入框…",
                    style = type.cardSummary,
                    color = colors.inkTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                textStyle = type.cardSummary.copy(color = colors.inkPrimary),
                cursorBrush = SolidColor(colors.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend(true) }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        RemoteMiniPill(
            text = "发送",
            enabled = enabled && value.isNotEmpty(),
            highlighted = false,
            onClick = { onSend(false) },
        )
        RemoteMiniPill(
            text = "发送↵",
            enabled = enabled && value.isNotEmpty(),
            highlighted = true,
            onClick = { onSend(true) },
        )
    }
}

@Composable
private fun RemoteDockButton(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(WearBridgeTokens.WellShape)
            .background(if (highlighted) colors.primaryContainer else colors.card)
            .border(
                width = WearBridgeTokens.HairlineBorder,
                color = if (highlighted) colors.primary.copy(alpha = 0.45f) else colors.controlBorder,
                shape = WearBridgeTokens.WellShape,
            )
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = type.label.copy(fontWeight = FontWeight.SemiBold),
            color = if (highlighted) colors.onPrimaryContainer else colors.inkPrimary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun RemoteMiniPill(
    text: String,
    enabled: Boolean,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = WearBridgeTheme.colors
    val type = WearBridgeTheme.typography
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .clip(WearBridgeTokens.ChipShape)
            .alpha(if (enabled) 1f else 0.42f)
            .background(if (highlighted) colors.primarySolid else colors.well)
            .border(
                width = WearBridgeTokens.HairlineBorder,
                color = if (highlighted) Color.Transparent else colors.controlBorder,
                shape = WearBridgeTokens.ChipShape,
            )
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = type.chip.copy(fontWeight = FontWeight.SemiBold),
            color = if (highlighted) colors.onPrimary else colors.inkPrimary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private class WatchScreenOutlineProvider(
    private val isRound: Boolean,
) : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) {
            return
        }
        if (isRound) {
            outline.setOval(0, 0, w, h)
        } else {
            val radius = (min(w, h) * 0.12f).coerceAtLeast(16f)
            outline.setRoundRect(0, 0, w, h, radius)
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)

private fun allocatePointerSlot(existing: Map<Long, Int>): Int {
    var slot = 0
    val used = existing.values
    while (slot in used && slot < 10) {
        slot++
    }
    return slot
}

private fun saveWatchScreenshot(context: Context, source: Bitmap, isRound: Boolean): String? {
    val outputBitmap = if (isRound) {
        maskCircleBitmap(source)
    } else {
        source
    }
    return try {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "WearBridge_Watch_$stamp.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/WearBridge",
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null
        var savedOk = false
        try {
            val stream = resolver.openOutputStream(uri)
            if (stream == null) {
                return null
            }
            stream.use { out ->
                if (!outputBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    return null
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, done, null, null)
            }
            savedOk = true
            fileName
        } finally {
            if (!savedOk) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Throwable) {
                }
            }
        }
    } catch (_: Throwable) {
        null
    } finally {
        if (outputBitmap !== source) {
            outputBitmap.recycle()
        }
        source.recycle()
    }
}

private fun maskCircleBitmap(src: Bitmap): Bitmap {
    val size = min(src.width, src.height)
    val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val radius = size / 2f
    canvas.drawCircle(radius, radius, radius, paint)
    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    val left = (size - src.width) / 2f
    val top = (size - src.height) / 2f
    canvas.drawBitmap(src, left, top, paint)
    return out
}
