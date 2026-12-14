package com.keeler.foldfx.overlay.effects

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader

/**
 * 书本式毛玻璃（X Fold3 默认）。
 *
 * 视觉分层（贴近 iPhone Duo「翻开一块磨砂玻璃」的观感）：
 *  1. 全屏柔和压暗，让玻璃更突出；
 *  2. 磨砂玻璃主体：从铰链侧向外的半透明白雾，越靠前缘越亮；
 *  3. 折射亮边：玻璃正在翻开的那条边，一条锐利的白色高光；
 *  4. 书脊高光：铰链位置一条细亮线；
 *  5. 斜向光泽：随折叠推进扫过玻璃的柔光，赋予流动感。
 *
 * 真正的背景模糊由系统合成器的 blur-behind 完成；本效果叠加的是「玻璃材质」。
 * 所有 shader 在单位坐标构建一次，逐帧只靠 canvas 矩阵变换，零分配。
 */
class BookFoldEffect : FoldEffect {

    override val id = "book_fold"
    override val displayName = "书本毛玻璃"

    private val scrimPaint = Paint()
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spinePaint = Paint()
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // 单位坐标 (-1 -> +1) 横向磨砂渐变：铰链侧亮 -> 中段淡雾 -> 前缘高光 -> 边缘散开。
    private val glassShader: Shader by lazy {
        LinearGradient(
            -1f, 0f, 1f, 0f,
            intArrayOf(0x26FFFFFF, 0x10FFFFFF, 0x18F2F7FF, 0x46FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, 0.40f, 0.74f, 0.93f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    // 折射亮边：中间一条锐利白光，两侧散开。
    private val edgeShader: Shader by lazy {
        LinearGradient(
            -1f, 0f, 1f, 0f,
            intArrayOf(0x00000000, 0x9AFFFFFF.toInt(), 0x00000000),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    // 斜向光泽：柔和的一道白光。
    private val sheenShader: Shader by lazy {
        LinearGradient(
            -1f, 0f, 1f, 0f,
            intArrayOf(0x00000000, 0x2EFFFFFF, 0x00000000),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    override fun render(
        canvas: Canvas,
        progress: Float,
        width: Int,
        height: Int,
        intensity: Float,
        isCover: Boolean,
    ) {
        val p = FoldEffect.activeProgress(progress) ?: return
        val w = width.toFloat()
        val h = height.toFloat()

        // 1) 全局压暗，衬托磨砂玻璃的雾感。
        scrimPaint.color = 0xFF000000.toInt()
        scrimPaint.alpha = FoldEffect.scaledAlpha(p, 54f, intensity, 120)
        canvas.drawRect(0f, 0f, w, h, scrimPaint)

        if (isCover) {
            // 外屏：铰链在左侧，玻璃从左向右翻开。
            val coverage = (0.30f + 0.70f * p).coerceIn(0f, 1f)
            val edge = w * coverage
            drawBand(canvas, 0f, edge, h, p, intensity, mirror = false)
            drawEdge(canvas, edge, h, p, intensity)
            drawSpine(canvas, 0f, w, h, p, intensity)
        } else {
            // 内屏：铰链在正中，玻璃向两侧翻开。
            val half = w / 2f
            val coverage = (0.22f + 0.78f * p).coerceIn(0f, 1f)
            val reach = half * coverage
            drawBand(canvas, half - reach, half, h, p, intensity, mirror = true)
            drawBand(canvas, half, half + reach, h, p, intensity, mirror = false)
            drawEdge(canvas, half - reach, h, p, intensity)
            drawEdge(canvas, half + reach, h, p, intensity)
            drawSpine(canvas, half, w, h, p, intensity)
        }

        drawSheen(canvas, w, h, p, intensity)
    }

    /** 把单位磨砂渐变绘制到 [x0, x1] 横向区间、全高。 */
    private fun drawBand(
        canvas: Canvas,
        x0: Float,
        x1: Float,
        h: Float,
        p: Float,
        intensity: Float,
        mirror: Boolean,
    ) {
        if (x1 <= x0) return
        glassPaint.shader = glassShader
        glassPaint.alpha = FoldEffect.scaledAlpha(p, 230f, intensity, 240)
        val cx = (x0 + x1) / 2f
        val halfW = (x1 - x0) / 2f
        val cp = canvas.save()
        canvas.translate(cx, h / 2f)
        if (mirror) canvas.scale(-halfW, h / 2f) else canvas.scale(halfW, h / 2f)
        canvas.drawRect(-1f, -1f, 1f, 1f, glassPaint)
        canvas.restoreToCount(cp)
    }

    /** 前缘折射亮边：一条竖直线。 */
    private fun drawEdge(canvas: Canvas, x: Float, h: Float, p: Float, intensity: Float) {
        edgePaint.shader = edgeShader
        edgePaint.alpha = FoldEffect.scaledAlpha(p, 255f, intensity, 255)
        val halfBand = 46f
        val cp = canvas.save()
        canvas.translate(x, h / 2f)
        canvas.scale(halfBand, h / 2f)
        canvas.drawRect(-1f, -1f, 1f, 1f, edgePaint)
        canvas.restoreToCount(cp)
    }

    /** 书脊细高光。 */
    private fun drawSpine(canvas: Canvas, x: Float, w: Float, h: Float, p: Float, intensity: Float) {
        spinePaint.color = 0xFFFFFFFF.toInt()
        spinePaint.alpha = FoldEffect.scaledAlpha(p, 84f, intensity, 120)
        val sw = minOf(w, h) * 0.006f + 2f
        canvas.drawRect(x - sw, 0f, x + sw, h, spinePaint)
    }

    /** 斜向光泽随进度横扫玻璃。 */
    private fun drawSheen(canvas: Canvas, w: Float, h: Float, p: Float, intensity: Float) {
        sheenPaint.shader = sheenShader
        sheenPaint.alpha = FoldEffect.scaledAlpha(p, 64f, intensity, 90)
        val band = w * 0.55f
        val cx = w * (0.15f + 0.7f * p)
        val cp = canvas.save()
        canvas.translate(cx, h / 2f)
        canvas.skew(-0.22f, 0f)
        canvas.scale(band, h / 2f)
        canvas.drawRect(-1f, -1f, 1f, 1f, sheenPaint)
        canvas.restoreToCount(cp)
    }
}
