package com.izzyan.sgdeliveryplanner

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val reportDateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val reportTimeFormat = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

/** One set of values drives the preview, clipboard and shared report. */
private fun summaryReportFields(plan: Plan, includeSellerPaymentDetails:Boolean=false): List<Pair<String, String>> {
    val summary = deliverySummary(plan)
    val start = LocalDateTime.parse(summary.start)
    fun reportTime(value: String): String {
        val dateTime = LocalDateTime.parse(value)
        val time = dateTime.format(reportTimeFormat)
        return if (dateTime.toLocalDate() == start.toLocalDate()) time
        else "$time (${dateTime.format(reportDateFormat)})"
    }
    return listOf(
        "Date" to plan.deliveryDate.format(reportDateFormat),
        "Start" to reportTime(summary.start),
        "Finish" to reportTime(summary.finish),
        "Total Parcel" to summary.totalParcel.toString(),
        "Delivered" to summary.delivered.toString(),
        "On Hold" to summary.onHold.toString(),
        "Skipped" to summary.skipped.toString(),
        "Pending" to summary.pending.toString(),
        "Success Rate" to String.format(Locale.ENGLISH, "%.1f%%", summary.successRate),
        "Total KM" to String.format(Locale.ENGLISH, "%.1f KM", summary.totalKm),
        "Cash on Hand" to formatCurrency(plan.cashOnHand),
        "Tax" to formatTax(plan),
        "Rate" to plan.exchangeRate,
        "Remark" to plan.remark
    ) + if(includeSellerPaymentDetails&&plan.sellerBatchId!=null) {
        val c=sellerCollections(plan)
        fun sgd(cents:Long)="SGD "+java.math.BigDecimal.valueOf(cents,2).toPlainString()
        listOf("Runner COD (expected)" to sgd(c.filter{it.payment=="COD"}.sumOf{it.cents}),
            "Runner PayNow (legacy estimate)" to sgd(c.filter{it.payment=="PAYNOW"}.sumOf{it.cents}),
            "Seller receipts at delivery" to sgd(c.sumOf{it.sellerReceivedCents}),
            "Payment note" to "Amounts recorded at delivery; later seller payment changes require reconciliation.")
    }else emptyList()
}

// The original customer/runner-facing summary ends at Remark on every surface.
fun buildSummaryReport(plan: Plan): String = buildSummaryReport(plan,false)

/** The extended form is retained only to recognize summaries previously synced by older builds. */
internal fun buildSummaryReport(plan: Plan,includeSellerPaymentDetails:Boolean):String=buildString {
    append("Delivery Report Summary")
    summaryReportFields(plan,includeSellerPaymentDetails).forEach { (label, value) ->
        append('\n').append(label).append(": ").append(value)
    }
}

internal fun summaryReportShareIntent(context: Context, plan: Plan): Intent {
    val file=generateSummaryReportImage(context,plan)
    require(file.isFile && file.length()>0L && file.canRead()) {
        "Delivery Summary Report PNG could not be read."
    }
    return singleDeliveryShareIntent(context,file).apply {
        putExtra(Intent.EXTRA_SUBJECT,"Delivery Report Summary")
    }
}

/** Exactly the same saved-default and secure image URI flow as Delivery → Share Report Photo.
 * Returning a fallback request does NOT mean the report was sent; only the runner sends in WhatsApp.
 */
internal fun openSummaryReportShare(context: Context, send: Intent): WhatsAppImageShareFallbackRequest? =
    openDefaultWhatsAppImageShare(context,send,"Share Report")

internal fun copySummaryReport(context: Context, plan: Plan) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Delivery Report Summary", buildSummaryReport(plan)))
    Toast.makeText(context, "Report copied to clipboard", Toast.LENGTH_SHORT).show()
}

/** The owner shows this only after the complete summary has been persisted successfully. */
@Composable
fun DeliverySummaryReportPreview(plan: Plan, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var sharing by remember(plan) { mutableStateOf(false) }
    var shareFallback by remember(plan.id) { mutableStateOf<WhatsAppImageShareFallbackRequest?>(null) }
    val fields = remember(plan) { summaryReportFields(plan) }
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * .9f
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(.94f).heightIn(max = maxHeight),
            shape = RoundedCornerShape(SGDimensions.RadiusDialog),
            color = SGColors.Card,
            contentColor = Color.White,
            border = BorderStroke(1.dp, PremiumGold.copy(alpha = .7f)),
            tonalElevation = 0.dp
        ) {
            Column(Modifier.padding(SGDimensions.Normal), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Delivery Report Summary",
                    color = PremiumGold,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    fields.forEach { (label, value) ->
                        Text(
                            "$label: $value",
                            color = when (label) {
                                "Delivered" -> SGColors.Success
                                "On Hold" -> SGColors.Warning
                                else -> Color.White
                            },
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = DeliveryReportTypography.bodySp.sp, lineHeight = 20.sp)
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            sharing=true
                            scope.launch {
                                try {
                                    val send=withContext(Dispatchers.IO) {summaryReportShareIntent(context,plan)}
                                    shareFallback=openSummaryReportShare(context,send)
                                } catch(e: kotlinx.coroutines.CancellationException) {throw e}
                                catch(_: Exception) {Toast.makeText(context,"The report could not be shared. Please try again.",Toast.LENGTH_LONG).show()}
                                finally {sharing=false}
                            }
                        },
                        enabled=!sharing,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PremiumGold, contentColor = PremiumNavy),
                        shape = RoundedCornerShape(SGDimensions.RadiusSmall)
                    ) { Text(if(sharing) "Preparing report…" else "Share Report") }
                    OutlinedButton(
                        onClick = {
                            try {
                                copySummaryReport(context, plan)
                            } catch (_: SecurityException) {
                                Toast.makeText(context, "The report could not be copied. Please try again.", Toast.LENGTH_LONG).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        border = BorderStroke(1.dp, PremiumGold),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = PremiumGold),
                        shape = RoundedCornerShape(SGDimensions.RadiusSmall)
                    ) { Text("Copy Text") }
                    TextButton(
                        onClick = onClose,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White)
                    ) { Text("Close") }
                }
            }
        }
    }
    shareFallback?.let { request ->
        WhatsAppImageShareFallbackDialog(request) { shareFallback=null }
    }
}
