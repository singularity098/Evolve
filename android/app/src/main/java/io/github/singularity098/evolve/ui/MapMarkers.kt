package io.github.singularity098.evolve.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path

/**
 * "You are here" on a GPS activity's map, the same for every activity: an arrow in the theme's
 * [fill] with a white edge and a soft shadow, pointing north for the map to turn to the heading.
 */
internal fun hereArrow(density: Float, fill: Int): Bitmap {
    // On a 48 grid, plus room round it for the shadow. It turns about the middle of the picture.
    val unit = 40f * density / 48f
    val size = (56 * unit).toInt()
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.scale(unit, unit)
    c.translate(4f, 4f)
    val arrow = Path().apply {
        moveTo(24f, 5f)
        lineTo(39f, 41f)
        lineTo(24f, 33.5f)
        lineTo(9f, 41f)
        close()
    }
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.strokeJoin = Paint.Join.ROUND
    p.style = Paint.Style.FILL_AND_STROKE
    p.strokeWidth = 7f
    p.color = Color.WHITE
    p.setShadowLayer(2.5f, 0f, 1.2f, 0x66000000)
    c.drawPath(arrow, p)
    p.clearShadowLayer()
    p.strokeWidth = 1.5f
    p.color = fill
    c.drawPath(arrow, p)
    return bmp
}
