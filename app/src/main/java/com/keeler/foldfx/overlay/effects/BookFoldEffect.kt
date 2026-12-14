package com.keeler.foldfx.overlay.effects

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader

/**
 * 书本式折叠效果（X Fold3 默认）：系统合成器把覆盖层背后的一切做真实模糊，
 * 本效果再叠加一层「毛玻璃从铰链侧向另一侧翻开」的明暗渐变与高光。
 *
 * 零分配渲染路径：渐变在单位坐标里构建一次，靠 canvas 矩阵平移/缩放，
 * 120Hz 折叠也不产生 GC —— 内屏外屏共用同一个效果实例时同样成立。
 */
class BookFoldEffect : FoldEffect {

    override val id = "book_fold"
    override val displayName = "书本毛玻璃"

    private val scrimPaint = Paint()
    private val glassPaint = Paint()
    private val sweepPaint = Paint()
    private val spinePaint = Paint()

    /**
     * 单位坐标 (-1 -> +1) 的玻璃渐变：一侧偏亮（刚翻起的毛玻璃边缘），
     * 另一侧偏暗（尚未翻到的部分）。用 canvas 矩阵适配任意屏幕尺寸与方向。
     */
    private fun glassShader(): Shader {
        var shader = glassPaint.shader
        if (shader == null) {
            shader = LinearGradient(
                -1f, 0f, 1f, 0f,
                intArrayOf(0x18FFFFFF, 0x04FFFFFF, 0x00000000, 0x14000000),
                floatArrayOf(0f, 0.35f, 0.72f, 1f),
                Shader.TileMode.CLAMP,
            )
            glassPaint.shader = shader
        }
        return shader
    }

    private fun sweepShader(): Shader {
        var shader = sweepPaint.shader
        if (shader == null) {
            shader = LinearGradient(
                -1f, 0f, 1f, 0f,
                intArrayOf(0x00000000, 0x55FFFFFF, 0x00000000),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
            sweepPaint.shader = shader
        }
        return shader
    }

    override fun render(canvas: Canvas, progress: Float, width: Int, height: Int, intensity: Float) {
        val p = FoldEffect.activeProgress(progress) ?: return

        val w = width.toFloat()
        val h = height.toFloat()

        // 内屏：铰链在正中，玻璃从中轴向两侧翻开；
        // 外屏：铰链在长边一侧，玻璃从侧边翻开。用宽高比区分（X Fold3 外屏更细长）。
        val isCoverScreen = w / h > 1.8f
        val hingeCenter = if (isCoverScreen) 0f else 0.5f

        // 整体压暗，让毛玻璃的雾感更明显。
        scrimPaint.color = 0xFF000000.toInt()
        scrimPaint.alpha = FoldEffect.scaledAlpha(p, 82f, intensity, 150)
        canvas.drawRect(0f, 0f, w, h, scrimPaint)

        // 毛玻璃翻开渐变：以铰链为起点向整屏铺开。
        glassShader()
        val bandW = if (isCoverScreen) w * 1.15f else w * 0.72f
        val glassX = if (isCoverScreen) {
            w * 0.5f // 外屏：从中线向两侧
        } else {
            w * (hingeCenter + 0.22f * (1f - p)) // 内屏：从中轴偏向铰链侧逐渐归位
        }
        val checkpoint = canvas.save()
        canvas.translate(glassX, 0f)
        canvas.scale(bandW, 1f)
        if (isCoverScreen) {
            canvas.drawRect(-1f, -h * 0.2f, 1f, h * 1.2f, glassPaint)
            // 外屏镜像一层，覆盖另一侧
            canvas.save()
            canvas.scale(-1f, 1f)
            canvas.drawRect(-1f, -h * 0.2f, 1f, h * 1.2f, glassPaint)
            canvas.restore()
        } else {
            canvas.drawRect(-1f, -h * 0.2f, 1f, h * 1.2f, glassPaint)
        }
        canvas.restoreToCount(checkpoint)

        // 光扫：随折叠推进横跨屏幕，像光沿着倾斜的玻璃滑过。
        val sweepBandW = w * 0.28f
        val sweepX = w * (0.15f + 0.7f * p)
        sweepShader()
        val sweepCheckpoint = canvas.save()
        canvas.translate(sweepX, 0f)
        canvas.skew(-0.18f, 0f)
        canvas.scale(sweepBandW, 1f)
        canvas.drawRect(-1f, -h * 0.2f, 1f, h * 1.2f, sweepPaint)
        canvas.restoreToCount(sweepCheckpoint)

        // 书脊高光：内屏画在正中铰链，外屏画在侧边铰链。
        spinePaint.color = 0xFFFFFFFF.toInt()
        spinePaint.alpha = FoldEffect.scaledAlpha(p, 70f, intensity, 110)
        val spineW = minOf(w, h) * 0.012f + 2f
        val spineX = if (isCoverScreen) w * 0.02f else w / 2f
        canvas.drawRect(spineX - spineW, 0f, spineX + spineW, h, spinePaint)
    }
}
