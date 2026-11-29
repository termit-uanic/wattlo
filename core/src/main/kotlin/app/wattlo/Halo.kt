package app.wattlo

/**
 * A soft elliptical glow of [color] that fades to nothing exactly at the edges of the view it is the background
 * of (a round gradient would be cut off by the view's rectangle).
 */
class Halo(color: Int, strength: Int = 0x42) : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        // a radial gradient of radius 1 around the origin; draw() scales the canvas to the ellipse
        shader = android.graphics.RadialGradient(
            0f, 0f, 1f, intArrayOf((color and 0x00FFFFFF) or (strength shl 24), color and 0x00FFFFFF), null,
            android.graphics.Shader.TileMode.CLAMP
        )
    }

    override fun draw(canvas: android.graphics.Canvas) {
        val b = bounds
        canvas.save()
        canvas.translate(b.exactCenterX(), b.exactCenterY())
        canvas.scale(b.width() / 2f, b.height() / 2f)
        canvas.drawRect(-1f, -1f, 1f, 1f, paint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { paint.colorFilter = cf }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
