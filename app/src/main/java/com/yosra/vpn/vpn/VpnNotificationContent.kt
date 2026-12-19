package com.yosra.vpn.vpn

import android.app.PendingIntent
import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.core.app.NotificationCompat
import com.yosra.vpn.R

internal data class VpnNotificationCountry(val name: String, @DrawableRes val flag: Int?)

/** Bordered buttons inside the custom view; system actions cannot take a border. */
internal data class VpnNotificationActions(
    val disconnectLabel: String,
    val pauseLabel: String,
    val closeLabel: String,
    val disconnectIntent: PendingIntent,
    val pauseIntent: PendingIntent,
    val closeIntent: PendingIntent,
)

internal fun NotificationCompat.Builder.setVpnContent(
    context: Context,
    status: String,
    country: VpnNotificationCountry?,
    traffic: NotificationTraffic?,
    showRates: Boolean,
    actions: VpnNotificationActions,
): NotificationCompat.Builder {
    setContentTitle(country?.let { "${it.name} · $status" } ?: status)

    val down = traffic?.let { NotificationTrafficMeter.downText(it, showRates) }.orEmpty()
    val up = traffic?.let { NotificationTrafficMeter.upText(it, showRates) }.orEmpty()

    fun views(showButtons: Boolean) = RemoteViews(context.packageName, R.layout.notification_vpn_status_v2).apply {
        // Same avatar inside both collapsed and expanded views; the system
        // large icon is intentionally not used, it swaps on expand.
        val avatar = VpnNotificationAvatar.bitmap(context)
        setViewVisibility(R.id.notification_avatar, if (avatar == null) View.GONE else View.VISIBLE)
        avatar?.let { setImageViewBitmap(R.id.notification_avatar, it) }
        setViewVisibility(R.id.notification_country_group, if (country == null) View.GONE else View.VISIBLE)
        if (country != null) {
            setTextViewText(R.id.notification_country, country.name)
            setViewVisibility(R.id.notification_flag, if (country.flag == null) View.GONE else View.VISIBLE)
            country.flag?.let { setImageViewResource(R.id.notification_flag, it) }
        }
        setTextViewText(R.id.notification_status, status)
        setViewVisibility(R.id.notification_rates_row, if (traffic == null) View.GONE else View.VISIBLE)
        setTextViewText(R.id.notification_down, down)
        setTextViewText(R.id.notification_up, up)
        // Buttons only fit the expanded view; the collapsed card stays compact.
        setViewVisibility(R.id.notification_buttons_row, if (showButtons) View.VISIBLE else View.GONE)
        if (showButtons) {
            setTextViewText(R.id.notification_btn_disconnect, actions.disconnectLabel)
            setTextViewText(R.id.notification_btn_pause, actions.pauseLabel)
            setTextViewText(R.id.notification_btn_close, actions.closeLabel)
            setOnClickPendingIntent(R.id.notification_btn_disconnect, actions.disconnectIntent)
            setOnClickPendingIntent(R.id.notification_btn_pause, actions.pauseIntent)
            setOnClickPendingIntent(R.id.notification_btn_close, actions.closeIntent)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            setLegacyVpnTextSizes(context, country, status, down, up)
        }
    }
    // No DecoratedCustomViewStyle: its system header swaps the small/large
    // icon slot between collapsed and expanded (seen on Xiaomi). A plain
    // custom view keeps the system small icon identical in both states.
    return setContentText(if (traffic == null) status else "\u2066$down   $up\u2069")
        .setCustomContentView(views(showButtons = false))
        .setCustomBigContentView(views(showButtons = true))
}

/** Android 7 uses the same weighted layout but has no framework TextView autosizing. */
private fun RemoteViews.setLegacyVpnTextSizes(
    context: Context,
    country: VpnNotificationCountry?,
    status: String,
    down: String,
    up: String,
) {
    val metrics = context.resources.displayMetrics
    val widthDp = context.resources.configuration.screenWidthDp
    if (widthDp <= 68) return
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = minOf(
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, metrics),
            16 * metrics.density,
        )
    }

    fun rowSize(text: List<String>, reservedDp: Int, bold: Boolean): Float {
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val needed = text.sumOf { Layout.getDesiredWidth(it, paint).toDouble() }.toFloat()
        val available = (widthDp - 52 - reservedDp) * metrics.density
        return (paint.textSize * minOf(1f, available / needed))
            .coerceAtLeast(minOf(8 * metrics.density, paint.textSize))
    }

    val title = rowSize(listOfNotNull(country?.name, status), if (country?.flag != null) 24 else 4, bold = true)
    val transfer = rowSize(listOf(down, up), 4, bold = false)
    setTextViewTextSize(R.id.notification_country, TypedValue.COMPLEX_UNIT_PX, title)
    setTextViewTextSize(R.id.notification_status, TypedValue.COMPLEX_UNIT_PX, title)
    setTextViewTextSize(R.id.notification_down, TypedValue.COMPLEX_UNIT_PX, transfer)
    setTextViewTextSize(R.id.notification_up, TypedValue.COMPLEX_UNIT_PX, transfer)
}
