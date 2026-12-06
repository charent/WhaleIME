package com.whale.ime.compose.crop

import android.graphics.Rect
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 自由裁剪的坐标几何。
 *
 * 核心不变量：取景框任意时刻都被图像完全覆盖（输出永远是满框像素）。
 * 这里对每条公式单独断言，并对「回填 -> 正向映射」做往返校验——
 * 这条往返一旦偏移，用户重进裁剪页会看到上次裁的区域整体错位。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class CropGeometryTest {

    @Test
    fun `取景框按长宽比在区域内居中取最大尺寸`() {
        // 2:1 时宽度吃满
        assertThat(CropGeometry.frameSize(1600f, 1000f, 2, 1).asList())
            .isEqualTo(listOf(1600f, 800f))
        // 1:2 时高度吃满
        assertThat(CropGeometry.frameSize(1600f, 1000f, 1, 2).asList())
            .isEqualTo(listOf(500f, 1000f))
        // 非法参数不抛异常，返回零尺寸
        assertThat(CropGeometry.frameSize(0f, 1000f, 2, 1).asList()).isEqualTo(listOf(0f, 0f))
        assertThat(CropGeometry.frameSize(1600f, 1000f, 0, 1).asList()).isEqualTo(listOf(0f, 0f))
    }

    @Test
    fun `基准尺寸按 cover 比例刚好盖住取景框`() {
        // 方图铺 2:1 框：高度方向放大 2 倍，宽度跟着放大
        assertThat(CropGeometry.baseSize(1000f, 500f, 200, 200).asList())
            .isEqualTo(listOf(1000f, 1000f))
        // 宽图铺方框：按较大的那个比值缩小，保证两侧都盖住
        assertThat(CropGeometry.baseSize(500f, 500f, 2000, 1000).asList())
            .isEqualTo(listOf(1000f, 500f))
        assertThat(CropGeometry.baseSize(0f, 500f, 200, 200).asList()).isEqualTo(listOf(1f, 1f))
    }

    @Test
    fun `旋转 90 度交换包围盒宽高`() {
        assertThat(CropGeometry.rotatedBounds(200f, 100f, 0).asList()).isEqualTo(listOf(200f, 100f))
        assertThat(CropGeometry.rotatedBounds(200f, 100f, 180).asList()).isEqualTo(listOf(200f, 100f))
        assertThat(CropGeometry.rotatedBounds(200f, 100f, 90).asList()).isEqualTo(listOf(100f, 200f))
        assertThat(CropGeometry.rotatedBounds(200f, 100f, 270).asList()).isEqualTo(listOf(100f, 200f))
        // 负数角度规范化到 0..359
        assertThat(CropGeometry.rotatedBounds(200f, 100f, -90).asList()).isEqualTo(listOf(100f, 200f))
        assertThat(CropGeometry.rotatedBounds(200f, 100f, 450).asList()).isEqualTo(listOf(100f, 200f))
    }

    @Test
    fun `最小缩放保证覆盖取景框`() {
        // 基准 2000x1000 铺 1000x1000 框：横向 0.5 倍、纵向 1 倍 -> 取较大者 1
        assertThat(CropGeometry.minScale(1000f, 1000f, 2000f, 1000f, 0)).isEqualTo(1f)
        // 旋转 90 度后包围盒变成 1000x2000：横向 1 倍、纵向 0.5 倍 -> 仍是 1
        assertThat(CropGeometry.minScale(1000f, 1000f, 2000f, 1000f, 90)).isEqualTo(1f)
        // 基准比框大时允许缩到 1 以下
        assertThat(CropGeometry.minScale(1000f, 500f, 2000f, 2000f, 0)).isEqualTo(0.5f)
        // 退化输入回落到 1，避免除零
        assertThat(CropGeometry.minScale(1000f, 1000f, 0f, 1000f, 0)).isEqualTo(1f)
    }

    @Test
    fun `允许的平移幅度随缩放与旋转变化`() {
        val offset = CropGeometry.maxOffset(1000f, 800f, 2000f, 2000f, 1f, 0)
        assertThat(offset.asList()).isEqualTo(listOf(500f, 600f))
        // 旋转后宽高互换
        val rotated = CropGeometry.maxOffset(1000f, 800f, 2000f, 2000f, 1f, 90)
        assertThat(rotated.asList()).isEqualTo(listOf(500f, 600f))
        // 图像比框小时不出现负幅度
        val none = CropGeometry.maxOffset(1000f, 800f, 400f, 400f, 1f, 0)
        assertThat(none.asList()).isEqualTo(listOf(0f, 0f))
    }

    @Test
    fun `clamp 收敛到合法范围且幂等`() {
        val clamped = CropGeometry.clamp(
            frameW = 1000f, frameH = 500f,
            baseW = 1000f, baseH = 1000f,
            transform = CropGeometry.Transform(scale = 0.1f, offsetX = 9999f, offsetY = -9999f, rotation = 0),
        )
        assertThat(clamped.scale).isAtLeast(1f)
        assertThat(clamped.offsetX).isAtMost(500f)
        assertThat(clamped.offsetY).isAtLeast(-250f)
        // 再收敛一次结果不变（手势回调里会被反复调用）
        assertThat(CropGeometry.clamp(1000f, 500f, 1000f, 1000f, clamped)).isEqualTo(clamped)
    }

    @Test
    fun `缩放上限为最小缩放的八倍`() {
        val clamped = CropGeometry.clamp(
            frameW = 1000f, frameH = 500f,
            baseW = 1000f, baseH = 1000f,
            transform = CropGeometry.Transform(scale = 999f, offsetX = 0f, offsetY = 0f, rotation = 0),
        )
        assertThat(clamped.scale).isEqualTo(CropGeometry.MAX_ZOOM)
    }

    @Test
    fun `无变换时正向映射覆盖整张图`() {
        // base == frame：scale=1 时图像正好铺满取景框，映射结果就是整张图
        val rect = CropGeometry.sourceRect(
            frameW = 1000f, frameH = 1000f,
            imageW = 1000, imageH = 1000,
            baseW = 1000f, baseH = 1000f,
            transform = CropGeometry.Transform(1f, 0f, 0f, 0),
        )
        assertThat(rect).isEqualTo(Rect(0, 0, 1000, 1000))
    }

    @Test
    fun `铺满基准下取景框只占图像中间区域`() {
        // base 是图的 2 倍：scale=1 时框只看到中间四分之一
        val rect = CropGeometry.sourceRect(
            frameW = 1000f, frameH = 1000f,
            imageW = 1000, imageH = 1000,
            baseW = 2000f, baseH = 2000f,
            transform = CropGeometry.Transform(1f, 0f, 0f, 0),
        )
        assertThat(rect).isEqualTo(Rect(250, 250, 750, 750))
    }

    @Test
    fun `正向映射结果永远落在图像范围内`() {
        val transforms = listOf(
            CropGeometry.Transform(1f, 0f, 0f, 0),
            CropGeometry.Transform(2f, 100f, -100f, 90),
            CropGeometry.Transform(3f, -500f, 500f, 180),
            CropGeometry.Transform(4f, 0f, 0f, 270),
        )
        transforms.forEach { transform ->
            val rect = CropGeometry.sourceRect(1000f, 500f, 800, 600, 1600f, 1600f, transform)
            assertThat(rect.left).isAtLeast(0)
            assertThat(rect.top).isAtLeast(0)
            assertThat(rect.right).isAtMost(800)
            assertThat(rect.bottom).isAtMost(600)
            assertThat(rect.width()).isGreaterThan(0)
            assertThat(rect.height()).isGreaterThan(0)
        }
    }

    @Test
    fun `回填与正向映射互逆`() {
        // 框与矩形同比例时，回填后再正向映射应回到原区域（允许 1px 取整误差）
        val source = Rect(200, 100, 600, 300)
        val imageW = 1000
        val imageH = 1000
        val frameW = 1000f
        val frameH = 500f
        val baseW = 2000f
        val baseH = 2000f

        val transform = CropGeometry.initialTransform(
            frameW = frameW, frameH = frameH,
            imageW = imageW, imageH = imageH,
            baseW = baseW, baseH = baseH,
            rect = source,
        )
        val roundTrip = CropGeometry.sourceRect(frameW, frameH, imageW, imageH, baseW, baseH, transform)
        assertThat(roundTrip.left).isWithin(1).of(source.left)
        assertThat(roundTrip.top).isWithin(1).of(source.top)
        assertThat(roundTrip.right).isWithin(1).of(source.right)
        assertThat(roundTrip.bottom).isWithin(1).of(source.bottom)
    }

    @Test
    fun `没有历史裁剪区域时回落到最小缩放`() {
        // 基准 2000x2000 铺 1000x500 框：最小缩放是 0.5，居中不偏移
        val transform = CropGeometry.initialTransform(1000f, 500f, 1000, 1000, 2000f, 2000f, null)
        assertThat(transform.scale).isEqualTo(0.5f)
        assertThat(transform.offsetX).isEqualTo(0f)
        assertThat(transform.offsetY).isEqualTo(0f)
        assertThat(transform.rotation).isEqualTo(0)
    }

    @Test
    fun `越界的历史矩形按比例缩回图像内`() {
        val fitted = CropGeometry.fitIntoImage(Rect(-100, -100, 3000, 3000), 1000, 800)
        assertThat(fitted.left).isAtLeast(0)
        assertThat(fitted.top).isAtLeast(0)
        assertThat(fitted.right).isAtMost(1000)
        assertThat(fitted.bottom).isAtMost(800)
        assertThat(fitted.width()).isGreaterThan(0)
        assertThat(fitted.height()).isGreaterThan(0)

        // 已经在范围内的矩形原样返回
        val inside = Rect(10, 10, 100, 100)
        assertThat(CropGeometry.fitIntoImage(inside, 1000, 800)).isEqualTo(inside)
    }
}
