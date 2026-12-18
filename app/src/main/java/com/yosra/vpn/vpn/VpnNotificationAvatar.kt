package com.yosra.vpn.vpn

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import com.yosra.vpn.R

/**
 * The app logo (Yosra's photo) as the notification logo inside the custom view: center-cropped
 * to a circle with a gold ring matching the app theme. Decoded once and
 * cached, since the notification is rebuilt on every traffic refresh.
 */
internal object VpnNotificationAvatar {
    @Volatile
    private var cached: Bitmap? = null

    fun bitmap(context: Context): Bitmap? {
        cached?.let { return it }
        val source = BitmapFactory.decodeResource(context.resources, R.drawable.yosra_avatar)
            ?: return null
        val size = 192
        val side = minOf(source.width, source.height)
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val ring = size * 0.035f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        // Circle mask first, then the photo clipped into it.
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - ring, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(
            source,
            Rect(left, top, left + side, top + side),
            RectF(ring, ring, size - ring, size - ring),
            paint,
        )
        paint.xfermode = null
        // Gold ring around the photo.
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ring * 1.6f
        paint.color = 0xFFE8B84B.toInt()
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - ring, paint)
        if (source !== out) source.recycle()
        cached = out
        return out
    }
}
