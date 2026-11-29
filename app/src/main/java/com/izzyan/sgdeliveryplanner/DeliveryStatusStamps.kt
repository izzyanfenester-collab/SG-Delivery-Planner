package com.izzyan.sgdeliveryplanner

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

/** The same unchanged PNG artwork is used on live cards and shared report images. */
internal object DeliveryStatusStampArtwork {
    private val cache = ConcurrentHashMap<String, Bitmap>()
    private val decodeLock = Any()
    private fun assetName(status: String): String? =
        when (normalizedStatus(status.uppercase(Locale.ENGLISH).replace(' ', '_'))) {
            "DELIVERED" -> "delivered"
            "ON_HOLD" -> "on_hold"
            "PENDING" -> "pending"
            else -> null
        }
    fun cached(status: String): Bitmap? = assetName(status)?.let(cache::get)
    fun supports(status: String): Boolean = assetName(status) != null

    /** Blocking decoder for background callers, including report generation. */
    fun bitmap(context: Context, status: String): Bitmap? {
        val name = assetName(status) ?: return null
        cache[name]?.let { return it }
        return synchronized(decodeLock) {
            cache[name] ?: runCatching {
                context.assets.open("status_stamps/$name.png").use { BitmapFactory.decodeStream(it) }
            }.getOrNull()?.also { cache[name] = it }
        }
    }
    fun drawFit(canvas: Canvas, bitmap: Bitmap, frame: RectF) {
        val scale = min(frame.width() / bitmap.width, frame.height() / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        val left = frame.centerX() - w / 2f
        val top = frame.centerY() - h / 2f
        canvas.drawBitmap(bitmap, null, RectF(left, top, left + w, top + h),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }
}

private val LocalStampArtworkReady = staticCompositionLocalOf { false }

@Composable
private fun rememberStatusStamp(context: Context, status: String): Bitmap? = key(context, status) {
    val bitmap by produceState(DeliveryStatusStampArtwork.cached(status)) {
        if (value == null && DeliveryStatusStampArtwork.supports(status)) {
            value = withContext(Dispatchers.IO) { DeliveryStatusStampArtwork.bitmap(context, status) }
        }
    }
    bitmap
}

internal class DeliveryStatusStampLayout {
    val bounds = mutableStateMapOf<String, Rect>()
    val inkWidths = mutableStateMapOf<String, Float>()
    fun anchor(name: String): Modifier = Modifier.onGloballyPositioned { bounds[name] = it.boundsInRoot() }
    fun text(name: String, result: TextLayoutResult) {
        inkWidths[name] = (0 until result.lineCount).maxOfOrNull { result.getLineRight(it) } ?: 0f
    }
}

/** Preserve the original badge measurement and accessibility text; replace only its paint. */
@Composable
internal fun DeliveryStatusOriginalFootprint(layout: DeliveryStatusStampLayout, status: String,
    original: @Composable () -> Unit) {
    val replace = LocalStampArtworkReady.current && DeliveryStatusStampArtwork.supports(status)
    Box(layout.anchor("slot").testTag("original-status-slot")) {
        Box(if (replace) Modifier.alpha(0f) else Modifier) { original() }
    }
}

/** Draw the approved larger stamp above the card, without changing its measured layout. */
@Composable
internal fun DeliveryStatusStampFrame(page: String, status: String,
    hasMessageButton: Boolean = false, hasPaymentStamp: Boolean = false,
    showCurrentDelivery: Boolean = false,
    content: @Composable (DeliveryStatusStampLayout) -> Unit) {
    val layout = remember { DeliveryStatusStampLayout() }
    val context = LocalContext.current
    val bitmap = rememberStatusStamp(context.applicationContext, status)
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    Box(layout.anchor("root").testTag("delivery-status-card").drawWithContent {
        drawContent()
        val root = layout.bounds["root"] ?: return@drawWithContent
        val original = layout.bounds["slot"] ?: return@drawWithContent
        if (bitmap == null || image == null) return@drawWithContent
        val margin = 14.dp.toPx()
        val gap = 9.5.dp.toPx()
        val ratio = bitmap.width.toFloat() / bitmap.height
        val top = if (page == "Route") 11.dp.toPx() else 10.dp.toPx()
        val header = layout.bounds["header"] ?: original
        var maxWidth = 90.dp.toPx()
        val right: Float
        if (page == "Route") {
            val button = if (hasMessageButton) layout.bounds["message"] else null
            right = if (button != null) button.left - root.left - gap else size.width - margin
            val inkNames = if (showCurrentDelivery) listOf("title", "current") else listOf("title")
            val inkRight = inkNames.maxOf { name ->
                val text = layout.bounds[name]
                if (text == null) margin else text.left - root.left + (layout.inkWidths[name] ?: text.width)
            }
            maxWidth = min(maxWidth, right - inkRight - gap)
        } else {
            val payment = if (hasPaymentStamp) layout.bounds["payment"] else null
            right = if (payment != null) payment.left - root.left - gap else size.width - margin
            val inkRight = listOf("title", "customer", "phone").maxOf { name ->
                val text = layout.bounds[name]
                if (text == null) margin else text.left - root.left + (layout.inkWidths[name] ?: text.width)
            }
            maxWidth = min(maxWidth, right - inkRight - 3.dp.toPx())
        }
        maxWidth = min(maxWidth, (header.bottom - root.top - top) * (90f / 75f))
        // At large font scales the preferred gap can vanish. The original badge's
        // reserved footprint remains safe and must still display the status.
        val useOriginalSlot = maxWidth < 1.dp.toPx()
        val frameWidth = if (useOriginalSlot) original.width else maxWidth
        val frameHeight = if (useOriginalSlot) original.height else frameWidth * (75f / 90f)
        if (frameWidth <= 0f || frameHeight <= 0f) return@drawWithContent
        val width = min(frameWidth, frameHeight * ratio)
        val height = width / ratio
        val frameLeft = if (useOriginalSlot) original.left - root.left else right - frameWidth
        val frameTop = if (useOriginalSlot) original.top - root.top else top
        val left = frameLeft + (frameWidth - width) / 2f
        val imageTop = frameTop + (frameHeight - height) / 2f
        drawImage(image, dstOffset = IntOffset(left.roundToInt(), imageTop.roundToInt()),
            dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)))
    }) {
        CompositionLocalProvider(LocalStampArtworkReady provides (bitmap != null)) { content(layout) }
    }
}
