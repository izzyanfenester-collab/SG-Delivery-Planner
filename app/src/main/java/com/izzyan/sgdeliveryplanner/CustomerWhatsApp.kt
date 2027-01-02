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

/** Only the selected stop's data is used. Payment method is not payment confirmation. */
fun deliveryPaymentMethod(order: CustomerOrder): String? =
    effectivePayment(order)?.trim()?.uppercase(Locale.ENGLISH)?.takeIf { it == "COD" || it == "PAYNOW" }

/** Compare only labelled order totals, not unrelated item quantities or phone numbers. */
fun deliveryMessageMismatch(order: CustomerOrder): String? {
    val original = order.originalMessage ?: return null
    val totalLabel = Regex("(?i)^[^\\p{L}\\p{N}]*(?:Total|Amount)\\s*:\\s*(.*)$")
    val amountPattern = Regex("(?i)^(?:S\\$\\s*|SGD\\s*|\\$\\s*)?([0-9]+(?:\\.[0-9]{1,2})?)(?![0-9.])")
    val modePattern = Regex("(?i)\\b(COD|PAYNOW)\\b")
    val method = effectivePayment(order)?.trim()?.uppercase(Locale.ENGLISH)
    for (line in original.lineSequence()) {
        val total = totalLabel.matchEntire(line.trim())?.groupValues?.get(1) ?: continue
        val rawMethod = modePattern.find(total)?.value?.uppercase(Locale.ENGLISH)
        val rawAmount = amountPattern.find(total)?.groupValues?.get(1)?.toBigDecimalOrNull()
        if (rawMethod != null && method != null && rawMethod != method)
            return "Payment method differs from the original order. Review both before opening WhatsApp."
        if (rawAmount != null && order.parcelPrice != null && rawAmount.compareTo(order.parcelPrice) != 0)
            return "Parcel amount differs from the original order. Review both before opening WhatsApp."
    }
    return null
}

/** Use the same arrival and finish as the Delivery page, never an invented duration. */
private fun deliveryDraftEta(stop: Stop, cod: Boolean): String? {
    val updated = stop.etaArrival
    val start = runCatching { LocalDateTime.parse(updated ?: stop.arrival) }.getOrNull() ?: return null
    val end = runCatching { LocalDateTime.parse(if (updated != null) stop.etaLeave ?: stop.leave else stop.leave) }.getOrNull() ?: return null
    if (end.isBefore(start)) return null
    val formatter = DateTimeFormatter.ofPattern(if (cod) "h.mma" else "h:mm a", Locale.ENGLISH)
    fun formatted(value: LocalDateTime) = value.format(formatter).let { if (cod) it.lowercase(Locale.ENGLISH) else it }
    return formatted(start) + (if (cod) " - " else " – ") + formatted(end)
}

/** Strip only a leading WhatsApp export envelope. Never edit the saved order or any body line. */
private const val exportDate = """(?:[0-9]{4}[/.\-][0-9]{1,2}[/.\-][0-9]{1,2}|[0-9]{1,2}[/.\-][0-9]{1,2}(?:[/.\-][0-9]{2,4})?)"""
private const val exportTime = """(?:[01]?[0-9]|2[0-3]):[0-5][0-9](?::[0-5][0-9])?(?:\h*(?:am|pm))?"""
private const val exportLeading = """\A[\h\u200E\u200F\u202A-\u202E\uFEFF]*"""
private const val exportSender = """\h*[^:\r\n\[\]]{1,128}:\h*(?=[^\h\r\n])"""
private val bracketedExportPrefix = Regex(
    exportLeading + """\[""" + exportDate + """(?:\h*,\h*|\h+)""" + exportTime + """\h*\]""" + exportSender,
    RegexOption.IGNORE_CASE
)
private val plainExportPrefix = Regex(
    exportLeading + exportDate + """\h*,\h*""" + exportTime + """\h+[-–—]\h+""" + exportSender,
    RegexOption.IGNORE_CASE
)
internal fun cleanOutgoingOrderDetails(original: String): String {
    val header = bracketedExportPrefix.find(original) ?: plainExportPrefix.find(original) ?: return original
    return original.substring(header.range.last + 1)
}

/** Creates an editable draft only. Confirmation is explicit per draft and never changes payment records. */
fun deliveryWhatsAppMessageDraft(stop: Stop, payNowConfirmed: Boolean = false): String? {
    val order = stop.order ?: return null
    val original = order.originalMessage?.takeIf { it.isNotBlank() }?.let(::cleanOutgoingOrderDetails)?.takeIf { it.isNotBlank() } ?: return null
    val method = if(sellerConfirmedPaid(order)) "PAYNOW" else deliveryPaymentMethod(order)
    val amount = if(order.sellerPayment!=null) java.math.BigDecimal.valueOf(sellerOutstanding(order),2) else order.parcelPrice
    if (method == "COD" && (amount == null || amount.signum() < 0)) return null
    val eta = deliveryDraftEta(stop, method == "COD")
    val thanks = "Thank you for your purchase with us! 🙏 We truly appreciate your support. We hope to serve you again for your next order. 😊"
    return buildString {
        if (method == "COD") {
            appendLine("Hi! I’ll be delivering your COD parcel today.")
            appendLine()
            append("💰 *COD Amount: S$").append(requireNotNull(amount).setScale(2, RoundingMode.HALF_UP).toPlainString()).appendLine("*")
            eta?.let { appendLine("⏰ *ETA : $it*") }
            appendLine()
        } else {
            appendLine("Hi! Your parcel is out for delivery today.")
            if (method == "PAYNOW") {
                appendLine()
                // Restore the original customer-facing PayNow wording. The seller's
                // pending/unconfirmed state is not a claim of payment or an instruction to collect cash.
                appendLine(when {
                    sellerConfirmedPaid(order) -> if (effectivePayment(order) == "PAYNOW") "💰 *Payment: Paid via PayNow (No payment needed)*" else "💰 *Payment: Paid (No payment needed)*"
                    order.sellerAwb == null && payNowConfirmed -> "💰 *Payment: Paid via PayNow (No payment needed)*"
                    else -> "💰 *Payment method: PayNow*"
                })
            }
            eta?.let { appendLine("⏰ *ETA: $it*") }
            appendLine()
            appendLine()
        }
        // For live seller orders go straight from ETA to the original order block,
        // with no extra dispatch-snapshot heading. A conflicting payment method
        // is reviewed in-app, not by adding extra wording to the customer's draft.
        if (order.sellerPayment == null) appendLine("Order Details :")
        appendLine("=================================")
        appendLine(original)
        appendLine("=================================")
        if (method == "COD") appendLine("To make the delivery process easier and faster, please have the exact cash ready.")
        appendLine()
        append(thanks)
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
