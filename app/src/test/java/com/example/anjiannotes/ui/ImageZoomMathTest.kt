package com.example.anjiannotes.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 全屏图片查看缩放几何契约（v2.28.0）：
 * Fit 基准下的可平移范围、边界钳制、焦点缩放（双击 / 锚点）与 transformable 的增量近似。
 */
class ImageZoomMathTest {

    private val eps = 0.001f

    @Test
    fun panLimit_isZeroWhenImageFitsContainer() {
        // 1000×500 的图放进 400×400：Fit 后为 400×200，1× 时横向撑满、纵向留白 → 两方向都不能拖
        val limit = zoomPanLimit(containerWidth = 400f, containerHeight = 400f, imageWidth = 1000f, imageHeight = 500f, scale = 1f)
        assertEquals(0f, limit.x, eps)
        assertEquals(0f, limit.y, eps)
    }

    @Test
    fun panLimit_growsWithScaleAndCoversOnlyOverflowingAxis() {
        // 2× 时图片为 800×400：横向溢出 400 → 单侧可拖 200；纵向刚好撑满 → 0
        val limit = zoomPanLimit(400f, 400f, 1000f, 500f, scale = 2f)
        assertEquals(200f, limit.x, eps)
        assertEquals(0f, limit.y, eps)
        // 4×：图片 1600×800 → 横向 600、纵向 200
        val limit4 = zoomPanLimit(400f, 400f, 1000f, 500f, scale = 4f)
        assertEquals(600f, limit4.x, eps)
        assertEquals(200f, limit4.y, eps)
    }

    @Test
    fun panLimit_handlesPortraitAndInvalidSizes() {
        // 竖图 500×1000 放进 400×400：Fit 后 200×400；2× 时 400×800 → 纵向单侧 200
        val portrait = zoomPanLimit(400f, 400f, 500f, 1000f, scale = 2f)
        assertEquals(0f, portrait.x, eps)
        assertEquals(200f, portrait.y, eps)
        assertEquals(ZoomOffset.Zero, zoomPanLimit(0f, 400f, 500f, 500f, 2f))
        assertEquals(ZoomOffset.Zero, zoomPanLimit(400f, 400f, 0f, 500f, 2f))
        assertEquals(ZoomOffset.Zero, zoomPanLimit(400f, 400f, 500f, 500f, 0f))
    }

    @Test
    fun clamp_keepsOffsetInsideBounds() {
        val limit = ZoomOffset(200f, 50f)
        assertEquals(ZoomOffset(150f, -50f), clampZoomOffset(150f, -80f, limit))
        assertEquals(ZoomOffset(-200f, 50f), clampZoomOffset(-999f, 999f, limit))
        assertEquals(ZoomOffset(0f, 0f), clampZoomOffset(10f, 10f, ZoomOffset.Zero))
    }

    @Test
    fun focalZoom_keepsContentUnderPivotFixed() {
        // 1× → 2×，锚点在中心右侧 100px：原内容位置 = pivot + offset = 100；
        // 缩放后屏幕位置 = pivot × newScale + offset' 应保持 100 → offset' = -100
        val result = focalZoomOffset(x = 0f, y = 0f, pivotX = 100f, pivotY = 0f, oldScale = 1f, newScale = 2f)
        assertEquals(-100f, result.x, eps)
        assertEquals(0f, result.y, 0f)

        // 一般公式校验：锚点下方的内容点在缩放前后都停在 pivot 处 —— 内容点 u = (pivot - offset) / scale 不变
        val oldOffset = 30f
        val oldScale = 2f
        val newScale = 3f
        val pivot = 40f
        val next = focalZoomOffset(oldOffset, 0f, pivot, 0f, oldScale, newScale)
        assertEquals(25f, next.x, eps)
        val contentPoint = (pivot - oldOffset) / oldScale
        assertEquals(pivot, contentPoint * oldScale + oldOffset, eps)
        assertEquals(pivot, contentPoint * newScale + next.x, eps)

        // oldScale 非法时不改动
        assertEquals(ZoomOffset(5f, 6f), focalZoomOffset(5f, 6f, 1f, 1f, 0f, 2f))
    }

    @Test
    fun panZoom_appliesPanBeforeScalingAroundCenter() {
        // 2× → 4×，同时向右拖 100：偏移先变成 0+100，再乘 2 → 200
        val result = panZoomOffset(x = 0f, y = 0f, panX = 100f, panY = -20f, oldScale = 2f, newScale = 4f)
        assertEquals(200f, result.x, eps)
        assertEquals(-40f, result.y, eps)

        val fromExisting = panZoomOffset(x = 50f, y = 0f, panX = 10f, panY = 0f, oldScale = 1f, newScale = 1f)
        assertEquals(60f, fromExisting.x, eps)
        assertEquals(ZoomOffset(15f, 2f), panZoomOffset(5f, 2f, 10f, 0f, 0f, 2f))
    }
}
