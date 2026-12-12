package com.izzyan.sgdeliveryplanner

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.math.RoundingMode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class WhatsAppChoice(val label: String, val packageName: String) {
    PERSONAL("WhatsApp", "com.whatsapp"), BUSINESS("WhatsApp Business", "com.whatsapp.w4b")
}
class WhatsAppPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("whatsapp_preferences", Context.MODE_PRIVATE)
    var default by androidx.compose.runtime.mutableStateOf(prefs.getString("default", null)?.let { saved -> WhatsAppChoice.entries.firstOrNull { it.name == saved } })
        private set
    fun updateDefault(choice: WhatsAppChoice?) {
        default = choice
        prefs.edit().apply { if (choice == null) remove("default") else putString("default", choice.name) }.apply()
    }
}
/** Do not synthesize missing order items: older saved routes need the WhatsApp order re-imported. */
fun orderMessageDraft(order: CustomerOrder): String? =
    order.originalMessage?.takeIf { it.isNotBlank() }?.trim()

/** Check original payment fields without rewriting the customer's order. */
private val draftTotalLine = Regex("(?im)^[ \\t]*[^\\p{L}\\p{N}\\r\\n]*(?:total|amount)[ \\t]*:[ \\t]*([^\\r\\n]*)")
private val draftMethod = Regex("(?i)\\b(COD|PAYNOW)\\b")
private val draftAmount = Regex("(?i)^(?:S\\$|\\$|SGD)?[ \\t]*([0-9]+(?:\\.[0-9]{1,2})?)(?![0-9.])")

fun deliveryPaymentMethod(stop: Stop): String? =
    stop.order?.paymentStatus?.trim()?.uppercase(Locale.ENGLISH)?.takeIf { it == "COD" || it == "PAYNOW" }

/** An uploaded proof image alone is not verification. Confirmation is explicit per draft. */
fun deliveryWhatsAppDraftIssue(stop: Stop): String? {
    val order = stop.order ?: return "Customer order unavailable."
    val original = orderMessageDraft(order) ?: return "Original WhatsApp order is missing. Re-import or correct this order before messaging."
    val method = deliveryPaymentMethod(stop)
    if (method == "COD" && (order.parcelPrice == null || order.parcelPrice.signum() < 0))
        return "COD amount is missing or invalid. Review this order before messaging."
    val totals = draftTotalLine.findAll(original).map { it.groupValues[1].trim() }.toList()
    val originalMethods = totals.flatMap { total -> draftMethod.findAll(total).map { it.value.uppercase(Locale.ENGLISH) }.toList() }.distinct()
    val originalAmounts = totals.mapNotNull { draftAmount.find(it)?.groupValues?.get(1)?.toBigDecimalOrNull() }
    if (originalMethods.size > 1 || (method != null && originalMethods.any { it != method }) ||
        (order.parcelPrice != null && originalAmounts.any { it.compareTo(order.parcelPrice) != 0 }))
        return "Original WhatsApp payment details conflict with this parcel. Review the payment method and amount before messaging. The original order has not been changed."
    return null
}

/** Match the Delivery screen's displayed start and finish, never invent an ETA. */
private fun deliveryDraftEta(stop: Stop): Pair<LocalDateTime, LocalDateTime>? {
    val updated = stop.etaArrival?.takeIf { it.isNotBlank() }
    val start = runCatching { LocalDateTime.parse(updated ?: stop.arrival) }.getOrNull() ?: return null
    val end = runCatching { LocalDateTime.parse(if (updated != null) stop.etaLeave ?: stop.leave else stop.leave) }.getOrNull() ?: return null
    return if (end.isBefore(start)) null else start to end
}

/** Only the selected stop's order is used. Unknown and unconfirmed payment never imply paid. */
fun deliveryWhatsAppMessageDraft(stop: Stop, payNowConfirmed: Boolean = false): String? {
    if (deliveryWhatsAppDraftIssue(stop) != null) return null
    val order = stop.order ?: return null
    val original = orderMessageDraft(order) ?: return null
    val method = deliveryPaymentMethod(stop)
    val eta = deliveryDraftEta(stop)
    val codFormatter = DateTimeFormatter.ofPattern("h.mma", Locale.ENGLISH)
    val standardFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
    fun codTime(value: LocalDateTime) = value.format(codFormatter).lowercase(Locale.ENGLISH)
    fun standardTime(value: LocalDateTime) = value.format(standardFormatter)
    return buildString {
        if (method == "COD") {
            appendLine("Hi! I’ll be delivering your COD parcel today.")
            appendLine()
            append("*COD Amount: S$").append(requireNotNull(order.parcelPrice).setScale(2, RoundingMode.HALF_UP).toPlainString()).appendLine("*")
            eta?.let { append("*ETA : ").append(codTime(it.first)).append(" - ").append(codTime(it.second)).appendLine("*") }
            appendLine()
        } else {
            appendLine("Hi! Your parcel is out for delivery today.")
            if (method == "PAYNOW") {
                appendLine(if (payNowConfirmed) "💰 *Payment: Paid via PayNow (No payment needed)*" else "💰 *Payment method: PayNow*")
            }
            eta?.let { append("⏰ *ETA: ").append(standardTime(it.first)).append(" – ").append(standardTime(it.second)).appendLine("*") }
            appendLine()
            appendLine()
        }
        appendLine("Order Details :")
        appendLine("=================================")
        appendLine(original)
        appendLine("=================================")
        if (method == "COD") appendLine("To make the delivery process easier and faster, please have the exact cash ready.")
        appendLine()
        append("Thank you for your purchase with us! 🙏 We truly appreciate your support. We hope to serve you again for your next order. 😊")
    }
}

/** Only launches an editable WhatsApp draft. Never sends a message automatically. */
fun customerWhatsAppIntent(phone: String, choice: WhatsAppChoice = WhatsAppChoice.PERSONAL, draft: String? = null): Intent {
    val normalized = requireNotNull(normalizeCustomerPhone(phone))
    val link = Uri.Builder().scheme("https").authority("wa.me").appendPath(normalized.removePrefix("+")).apply {
        if (!draft.isNullOrBlank()) appendQueryParameter("text", draft)
    }.build()
    return Intent(Intent.ACTION_VIEW,link)
        .setPackage(choice.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
fun openCustomerWhatsApp(context: Context, phone: String, choice: WhatsAppChoice = WhatsAppChoice.PERSONAL, draft: String? = null): Boolean {
    if (normalizeCustomerPhone(phone) == null) { Toast.makeText(context,"Customer phone number unavailable.",Toast.LENGTH_LONG).show(); return false }
    try {
        val intent = customerWhatsAppIntent(phone,choice,draft)
        if (intent.resolveActivity(context.packageManager) != null) { context.startActivity(intent); return true }
    } catch (_: android.content.ActivityNotFoundException) { }
    catch (_: SecurityException) { }
    Toast.makeText(context,"${choice.label} is not installed.",Toast.LENGTH_LONG).show()
    return false
}
