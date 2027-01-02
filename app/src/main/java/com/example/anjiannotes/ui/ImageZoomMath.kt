package com.example.anjiannotes.ui

/**
 * 全屏图片查看的缩放 / 平移几何（纯函数，可 JVM 单测）。
 *
 * 坐标系约定（与 [androidx.compose.ui.graphics.graphicsLayer] 的默认变换原点一致）：
 * 以内容容器**中心**为原点，向右 / 向下为正；`scale` 以 ContentScale.Fit 的显示结果为 1 倍。
 *
 * 参考（见 v2.28.0 更新日志「调研与参考」）：
 * - 焦点不变原理：缩放前后手指 / 双击点下方的图片内容保持不动，`t' = (t − p) × (newScale / oldScale) + p`；
 * - 边界约束：`maxOffset = max(0, (fitSize × scale − containerSize) / 2)`，每一帧写回前都钳制；
 * - transformable 不提供 centroid，只能用「以容器中心为原点、先平移再缩放」的近似 `t' = (t + pan) × r`。
 */
internal data class ZoomOffset(val x: Float, val y: Float) {
    companion object {
        val Zero = ZoomOffset(0f, 0f)
    }
}

/**
 * 当前缩放倍数下允许的最大平移量（x / y 方向对称，内容仍小于容器的方向锁定为 0）。
 * 容器或图片尺寸非法（≤ 0）时返回 [ZoomOffset.Zero]。
 */
internal fun zoomPanLimit(
    containerWidth: Float,
    containerHeight: Float,
    imageWidth: Float,
    imageHeight: Float,
    scale: Float
): ZoomOffset {
    if (containerWidth <= 0f || containerHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f || scale <= 0f) {
        return ZoomOffset.Zero
    }
    val fit = minOf(containerWidth / imageWidth, containerHeight / imageHeight)
    val maxX = ((imageWidth * fit * scale - containerWidth) / 2f).coerceAtLeast(0f)
    val maxY = ((imageHeight * fit * scale - containerHeight) / 2f).coerceAtLeast(0f)
    return ZoomOffset(maxX, maxY)
}

/** 把平移量钳制在 [-limit, limit] 内。 */
internal fun clampZoomOffset(x: Float, y: Float, limit: ZoomOffset): ZoomOffset =
    ZoomOffset(x.coerceIn(-limit.x, limit.x), y.coerceIn(-limit.y, limit.y))

/**
 * 焦点缩放：以相对容器中心的 [pivotX]/[pivotY] 为锚点，把 [oldScale] 变到 [newScale] 后，
 * 让锚点下方的图片内容仍停在原处（双击放大到点击位置、双指捏合的中心不漂移）。
 */
internal fun focalZoomOffset(
    x: Float,
    y: Float,
    pivotX: Float,
    pivotY: Float,
    oldScale: Float,
    newScale: Float
): ZoomOffset {
    if (oldScale <= 0f) return ZoomOffset(x, y)
    val ratio = newScale / oldScale
    return ZoomOffset((x - pivotX) * ratio + pivotX, (y - pivotY) * ratio + pivotY)
}

/**
 * transformable 的增量近似：以容器中心为缩放原点，先加上本次平移量，再按缩放比例放大平移量：
 * `t' = (t + pan) × (newScale / oldScale)`。
 */
internal fun panZoomOffset(
    x: Float,
    y: Float,
    panX: Float,
    panY: Float,
    oldScale: Float,
    newScale: Float
): ZoomOffset {
    if (oldScale <= 0f) return ZoomOffset(x + panX, y + panY)
    val ratio = newScale / oldScale
    return ZoomOffset((x + panX) * ratio, (y + panY) * ratio)
}
