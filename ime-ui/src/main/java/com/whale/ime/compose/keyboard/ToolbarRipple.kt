package com.whale.ime.compose.keyboard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 候选栏工具栏按钮的涟漪层。
 *
 * 为什么不能直接依赖 Material ripple：涟漪节点长在被点的按钮上，抬手触发动作后
 * 候选栏立刻换分支（工具行 → 符号 / 剪贴板面板行），按钮节点当场被销毁，
 * 挂在节点上的涟漪跟着消失——表现就是「点了剪贴板 / 表情，完全没有动画」。
 *
 * 这里把涟漪画在候选栏根节点上一个**常驻**的覆盖层里：按下时在按钮的矩形范围内
 * 发一圈（扩散 → 驻留 → 淡出），按钮被销毁也不影响动画走完。按钮本身改用
 * `imeClickable(indication = null)`，避免两套涟漪叠在一起变深。
 *
 * 坐标系：按下点用 [LayoutCoordinates.localPositionOf] 换算到覆盖层自己的坐标系，
 * 因此单手 / 悬浮 / 横屏这些会平移整个键盘的模式下依然对得准。
 */
@Stable
class ToolbarRippleState {

    /** 覆盖层节点坐标（在覆盖层 onGloballyPositioned 时写入，供按下时换算） */
    private var hostCoordinates: LayoutCoordinates? = null

    private var nextId = 0L

    internal var blooms: List<ToolbarRippleBloom> by mutableStateOf(emptyList())
        private set

    internal fun attachHost(coordinates: LayoutCoordinates) {
        hostCoordinates = coordinates
    }

    /**
     * 在 [item] 按钮内 [position]（按钮本地坐标）处发一圈涟漪。
     *
     * @param color 涟漪颜色，alpha 已按主题给定（通常 10%~12%），动画再乘淡入淡出系数
     * @param cornerRadiusPx 按钮圆角（涟漪会被裁在这个圆角矩形里，与按钮的 clip 一致）
     */
    fun press(
        item: LayoutCoordinates?,
        position: Offset,
        color: Color,
        cornerRadiusPx: Float,
    ) {
        val host = hostCoordinates ?: return
        if (item == null || !host.isAttached || !item.isAttached) return
        val size = Size(item.size.width.toFloat(), item.size.height.toFloat())
        if (size.width <= 0f || size.height <= 0f) return

        val topLeft = host.localPositionOf(item, Offset.Zero)
        val bounds = Rect(topLeft, size)
        val center = topLeft + position
        // Material ripple 的终态是「刚好盖住整个按钮」：半径取按下点到四角的最远距离
        val radius = maxOf(
            (Offset(bounds.left, bounds.top) - center).getDistance(),
            (Offset(bounds.right, bounds.top) - center).getDistance(),
            (Offset(bounds.left, bounds.bottom) - center).getDistance(),
            (Offset(bounds.right, bounds.bottom) - center).getDistance(),
        )

        nextId += 1
        blooms = (blooms + ToolbarRippleBloom(
            id = nextId,
            center = center,
            bounds = bounds,
            radius = radius,
            cornerRadius = cornerRadiusPx.coerceIn(0f, minOf(size.width, size.height) / 2f),
            color = color,
        )).takeLast(MAX_CONCURRENT_BLOOMS)
    }

    internal fun dismiss(id: Long) {
        blooms = blooms.filterNot { it.id == id }
    }
}

/** 一圈涟漪的几何快照（坐标都在覆盖层坐标系里） */
internal data class ToolbarRippleBloom(
    val id: Long,
    val center: Offset,
    val bounds: Rect,
    val radius: Float,
    val cornerRadius: Float,
    val color: Color,
)

/** 覆盖层：铺满候选栏，涟漪画在所有控件之上（与 Material ripple 压在图标的层级一致） */
@Composable
fun ToolbarRippleOverlay(
    state: ToolbarRippleState,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.onGloballyPositioned { state.attachHost(it) }) {
        state.blooms.forEach { bloom ->
            key(bloom.id) {
                RippleBloom(bloom) { state.dismiss(bloom.id) }
            }
        }
    }
}

@Composable
private fun RippleBloom(bloom: ToolbarRippleBloom, onFinished: () -> Unit) {
    val expansion = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    val clipPath = remember(bloom.bounds, bloom.cornerRadius) {
        Path().apply {
            addRoundRect(RoundRect(bloom.bounds, CornerRadius(bloom.cornerRadius)))
        }
    }
    LaunchedEffect(bloom.id) {
        // 扩散与淡入同时开始：淡入只是把透明度拉到位，视觉重心仍是半径扩张
        coroutineScope {
            launch { alpha.animateTo(1f, tween(RIPPLE_FADE_IN_MS, easing = LinearEasing)) }
            expansion.animateTo(1f, tween(RIPPLE_EXPAND_MS, easing = FastOutSlowInEasing))
            delay(RIPPLE_HOLD_MS)
        }
        alpha.animateTo(0f, tween(RIPPLE_FADE_OUT_MS, easing = LinearEasing))
        onFinished()
    }
    Canvas(Modifier.fillMaxSize()) {
        val radius = bloom.radius * expansion.value
        val faded = alpha.value
        if (radius <= 0f || faded <= 0f) return@Canvas
        clipPath(clipPath) {
            drawCircle(
                color = bloom.color.copy(alpha = bloom.color.alpha * faded),
                radius = radius,
                center = bloom.center,
            )
        }
    }
}

/** 单圈最多同时存在几圈涟漪（连点时只留最新的几圈，防止列表无限增长） */
private const val MAX_CONCURRENT_BLOOMS = 6

// 节奏对齐 Material ripple：扩散 225ms、抬手后再短暂驻留，淡出 150ms
private const val RIPPLE_EXPAND_MS = 225
private const val RIPPLE_FADE_IN_MS = 75
private const val RIPPLE_HOLD_MS = 90L
private const val RIPPLE_FADE_OUT_MS = 150
