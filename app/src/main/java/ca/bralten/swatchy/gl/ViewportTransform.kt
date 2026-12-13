package ca.bralten.swatchy.gl

/**
 * Shared coordinate mapping between normalized upright image space [0,1]x[0,1] (top-left origin)
 * and Android Compose / GLSurfaceView pixel space [0, viewWidth]x[0, viewHeight] (top-left origin).
 */
data class ViewportTransform(
    val viewWidth: Int = 1,
    val viewHeight: Int = 1,
    val imageWidth: Int = 1,
    val imageHeight: Int = 1,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val drawnWidth: Float = 1f,
    val drawnHeight: Float = 1f
) {
    fun normalizedToViewX(nx: Float): Float = offsetX + nx * drawnWidth
    fun normalizedToViewY(ny: Float): Float = offsetY + ny * drawnHeight

    fun viewToNormalizedX(vx: Float): Float = ((vx - offsetX) / drawnWidth).coerceIn(0f, 1f)
    fun viewToNormalizedY(vy: Float): Float = ((vy - offsetY) / drawnHeight).coerceIn(0f, 1f)

    /**
     * Maps a viewport normalized rectangle [vx0..vx1, vy0..vy1] (top-left origin)
     * into FBO UV coordinates (bottom-left origin: v = 1 - ny).
     */
    fun viewNormRectToFboUvRect(vx0: Float, vy0: Float, vx1: Float, vy1: Float): FloatArray {
        val sx0 = vx0 * viewWidth
        val sx1 = vx1 * viewWidth
        val sy0 = vy0 * viewHeight
        val sy1 = vy1 * viewHeight

        val nx0 = ((sx0 - offsetX) / drawnWidth).coerceIn(0f, 1f)
        val nx1 = ((sx1 - offsetX) / drawnWidth).coerceIn(0f, 1f)
        val ny0 = ((sy0 - offsetY) / drawnHeight).coerceIn(0f, 1f)
        val ny1 = ((sy1 - offsetY) / drawnHeight).coerceIn(0f, 1f)

        // FBO texture origin is bottom-left
        val u0 = nx0
        val u1 = nx1
        val vTop = 1f - ny0
        val vBottom = 1f - ny1
        return floatArrayOf(u0, vBottom, u1, vTop)
    }

    companion object {
        /**
         * Converts an FBO UV rect [u0, vBottom, u1, vTop] (bottom-left origin)
         * into normalized upright image coordinates [nx0, ny0, nx1, ny1] (top-left origin).
         */
        fun fboUvRectToImageNormRect(uvRect: FloatArray): FloatArray {
            val nx0 = uvRect[0].coerceIn(0f, 1f)
            val nx1 = uvRect[2].coerceIn(0f, 1f)
            val ny0 = (1f - uvRect[3]).coerceIn(0f, 1f)
            val ny1 = (1f - uvRect[1]).coerceIn(0f, 1f)
            return floatArrayOf(nx0, ny0, nx1, ny1)
        }

        fun compute(
            viewWidth: Int,
            viewHeight: Int,
            imageWidth: Int,
            imageHeight: Int,
            centerCrop: Boolean
        ): ViewportTransform {
            if (viewWidth <= 0 || viewHeight <= 0 || imageWidth <= 0 || imageHeight <= 0) {
                return ViewportTransform()
            }
            val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
            val imgAspect = imageWidth.toFloat() / imageHeight.toFloat()

            val scaleToFitOrCrop = if (centerCrop) {
                if (imgAspect > viewAspect) {
                    viewHeight.toFloat() / imageHeight.toFloat()
                } else {
                    viewWidth.toFloat() / imageWidth.toFloat()
                }
            } else {
                if (imgAspect > viewAspect) {
                    viewWidth.toFloat() / imageWidth.toFloat()
                } else {
                    viewHeight.toFloat() / imageHeight.toFloat()
                }
            }

            val drawnW = imageWidth * scaleToFitOrCrop
            val drawnH = imageHeight * scaleToFitOrCrop
            val offX = (viewWidth - drawnW) * 0.5f
            val offY = (viewHeight - drawnH) * 0.5f

            return ViewportTransform(
                viewWidth = viewWidth,
                viewHeight = viewHeight,
                imageWidth = imageWidth,
                imageHeight = imageHeight,
                offsetX = offX,
                offsetY = offY,
                drawnWidth = drawnW,
                drawnHeight = drawnH
            )
        }
    }
}
