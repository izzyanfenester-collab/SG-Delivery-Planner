package com.izzyan.sgdeliveryplanner

import java.util.UUID
import java.time.LocalDateTime

/** Identity is per parcel/customer, never a postal code. */
data class CustomerOrder(
    val orderId: String = UUID.randomUUID().toString(), val postalCode: String,
    val customerName: String? = null, val phoneNumber: String? = null, val fullAddress: String? = null,
    val parcelPrice: java.math.BigDecimal? = null, val paymentStatus: String? = null,
    val paymentProofFileId: String? = null, val paymentProofUploadedAt: String? = null,
    val proofFileId: String? = null, val proofUploadedAt: String? = null,
    /** The exact imported WhatsApp order body, including ordered items; bound to orderId. */
    val originalMessage: String? = null
)
/** A rejected WhatsApp block, retained for the runner to inspect or correct. */
data class FailedCustomerOrder(
    val customerName: String?,
    val address: String?,
    val suspectedPostal: String?,
    val reason: String,
    val originalMessage: String
)
data class OrderImport(
    val orders: List<CustomerOrder>,
    val failed: Int,
    val failedOrders: List<FailedCustomerOrder> = emptyList()
)


/**
 * Retry exactly ONE rejected WhatsApp order. All previously valid orders stay intact.
 * Corrected orders receive a new parcel ID even when the postal matches another customer.
 */
data class FailedOrderRetryResult(
    val updated: OrderImport? = null,
    val addedOrder: CustomerOrder? = null,
    val message: String
)

fun retryFailedCustomerOrder(
    previous: OrderImport, failedIndex: Int, editedMessage: String
): FailedOrderRetryResult {
    if (failedIndex !in previous.failedOrders.indices)
        return FailedOrderRetryResult(message = "The failed order is no longer available.")
    if (editedMessage.isBlank())
        return FailedOrderRetryResult(message = "Enter the corrected WhatsApp order text.")

    val checked = parseCustomerOrders(editedMessage)
    if (checked.failed == 0 && checked.orders.size == 1) {
        val fixed = checked.orders.single()
        if (previous.orders.any { it.originalMessage?.trim() == fixed.originalMessage?.trim() })
            return FailedOrderRetryResult(message = "This exact order is already in the import list.")
        val remaining = previous.failedOrders.toMutableList()
        remaining.removeAt(failedIndex)
        return FailedOrderRetryResult(
            updated = previous.copy(
                orders = previous.orders + fixed,
                failed = remaining.size,
                failedOrders = remaining
            ),
            addedOrder = fixed,
            message = "Corrected order added successfully."
        )
    }
    if (checked.failed == 1 && checked.orders.isEmpty() && checked.failedOrders.size == 1) {
        val remaining = previous.failedOrders.toMutableList()
        remaining[failedIndex] = checked.failedOrders.single()
        return FailedOrderRetryResult(
            updated = previous.copy(failed = remaining.size, failedOrders = remaining),
            message = "Still failed: ${remaining[failedIndex].reason}"
        )
    }
    return FailedOrderRetryResult(
        message = "Edit only one customer order at a time. Keep its name, address and other details together."
    )
}

fun normalizeCustomerPhone(raw: String?): String? {
    val digits = raw?.replace(Regex("[^0-9]"), "") ?: return null
    return when {
        digits.matches(Regex("[89][0-9]{7}")) -> "+65$digits"
        digits.matches(Regex("65[89][0-9]{7}")) -> "+$digits"
        else -> null
    }
}
private enum class OrderField { NAME, ADDRESS, PHONE, PRICE, END }
private data class OrderLabel(val field: OrderField, val value: String)
private val orderLabel = Regex("^([^:]+):[ \t]*(.*)$")
private fun label(line: String): OrderLabel? {
    // Only matching labels is normalized: customer/address content stays untouched.
    val clean=line.trimStart().replace(Regex("^[^\\p{L}\\p{N}]+"), "")
    val match=orderLabel.matchEntire(clean) ?: return null
    val key=match.groupValues[1].trim().lowercase(java.util.Locale.ENGLISH)
        .replace(".", "").replace(Regex("[ \t]+"), " ")
    val field=when(key) {
        "nama", "name", "customer", "customer name" -> OrderField.NAME
        "alamat", "address" -> OrderField.ADDRESS
        "no telefon", "notelefon", "phone", "phone no", "telephone", "whatsapp", "whatsapp no" -> OrderField.PHONE
        "total", "amount" -> OrderField.PRICE
        "order", "item", "items", "item color & size", "item colour & size", "item color and size", "item colour and size", "tarikh order", "date", "fb", "fb name", "page", "facebook page", "cs", "notes", "note", "remarks", "remark", "size", "colour", "color", "quantity" -> OrderField.END
        else -> return null
    }
    return OrderLabel(field,match.groupValues[2])
}
private val chatHeader=Regex("^[ \t]*\\[[0-9]{1,4}[/.-][0-9]{1,2}[^]\\n]*][ \t]*[^:\\n]+:[ \t]*(.*)$")
private val plainChatHeader=Regex("^[ \t]*[0-9]{1,4}[/.-][0-9]{1,2}(?:[/.-][0-9]{2,4})?,[ \t]*[0-9]{1,2}:[0-9]{2}[^\\n]*? - [^:\\n]+:[ \t]*(.*)$")
/** Retain export metadata locally, but never forward the runner's chat header to a customer. */
internal fun whatsappOrderBody(raw: String): String =
    raw.lineSequence().joinToString("\n") { line ->
        (chatHeader.matchEntire(line) ?: plainChatHeader.matchEntire(line))?.groupValues?.get(1) ?: line
    }.trim()

private fun orderHeading(line: String): Boolean {
    if (Regex("(?i)^\\s*\\d+\\s*[-.)]\\s*ORDER\\b").containsMatchIn(line)) return true
    if(label(line)!=null) return false
    val clean=line.trimStart().replace(Regex("^[^\\p{L}\\p{N}]+"), "")
    return Regex("(?i)^ORDER\\b|\\bINVOICE[ \t]*:").containsMatchIn(clean)
}
fun parseCustomerOrders(raw: String): OrderImport {
    if(raw.isBlank()) return OrderImport(emptyList(),0)
    val blocks=mutableListOf<List<String>>()
    var lines=mutableListOf<String>()
    var seen=mutableSetOf<OrderField>()
    fun flush() {
        if(lines.any {it.isNotBlank()}) blocks.add(lines.toList())
        lines=mutableListOf();seen=mutableSetOf()
    }
    // Totals following an address belong to the same order.
    // Remember total-first layout only for ambiguous headingless legacy blocks.
    var legacyTotalFirst = false
    var headed = false
    var firstPrimary: OrderField? = null
    fun finish() {
        if (firstPrimary != null) legacyTotalFirst = firstPrimary == OrderField.PRICE
        flush()
        headed = false
        firstPrimary = null
    }
    val input = raw.replace("\r\n","\n").replace('\r','\n').lines()
    input.forEachIndexed { index, original ->
        val header=chatHeader.matchEntire(original) ?: plainChatHeader.matchEntire(original)
        if(header!=null) finish()
        val line=header?.groupValues?.get(1) ?: original
        val field=label(line)?.field
        val heading=orderHeading(line)
        val primary=field in listOf(OrderField.NAME,OrderField.PRICE,OrderField.ADDRESS)
        val nextField = if (field == OrderField.PRICE && !headed && legacyTotalFirst &&
            OrderField.ADDRESS in seen && OrderField.PRICE !in seen) {
            input.asSequence().drop(index+1).firstOrNull { it.isNotBlank() }?.let { label(it)?.field }
        } else null
        if ((heading && seen.isNotEmpty()) || (primary && field in seen) ||
            (field == OrderField.PRICE && nextField == OrderField.NAME) ||
            (field == OrderField.NAME && OrderField.ADDRESS in seen)) finish()
        if (heading) headed = true
        if (primary && firstPrimary == null) firstPrimary = field
        lines.add(original)
        field?.let {seen.add(it)}
    }
    flush()
    var failed=0
    val failedOrders=mutableListOf<FailedCustomerOrder>()
    val orders=blocks.mapNotNull { block ->
        val fields=mutableMapOf<OrderField,String>()
        var current: OrderField?=null
        val value=StringBuilder()
        fun save() {current?.let {fields.putIfAbsent(it,value.toString().trim())};value.clear()}
        block.forEach { original ->
            val header=chatHeader.matchEntire(original) ?: plainChatHeader.matchEntire(original)
            val line=header?.groupValues?.get(1) ?: original
            val found=label(line)
            if(found!=null) {save();current=found.field;value.append(found.value)}
            else if(orderHeading(line)) {save();current=null}
            else if(current!=null) {if(value.isNotEmpty()) value.append('\n');value.append(line)}
        }
        save()
        val address=fields[OrderField.ADDRESS]?.takeIf {it.isNotBlank()}
        val searchable=address?.replace(Regex("https?://\\S+",RegexOption.IGNORE_CASE)," ")
            ?.replace(Regex("\\b[0-9]{1,4}[/.-][0-9]{1,2}[/.-][0-9]{2,4}\\b")," ")
        val postal=searchable?.let {
            Regex("(?i)(?:\\bSingapore|\\bS['’]pore|\\bSG|\\bS)[ \t]*([0-9]{6})(?![0-9])").find(it)?.groupValues?.get(1)
                ?: Regex("(?<!\\d)[0-9]{6}(?!\\d)").find(it)?.value
        }
        if(postal==null) {
            failed++
            // Show the closest postal-like value, but never treat it as a valid postcode.
            val suspected=searchable?.let {
                Regex("(?<!\\d)[0-9]{4,8}(?!\\d)").find(it)?.value
            }
            failedOrders.add(FailedCustomerOrder(
                customerName=fields[OrderField.NAME]?.lines()?.firstOrNull { it.isNotBlank() },
                address=address,
                suspectedPostal=suspected,
                reason=when {
                    address==null -> "Address field is missing or empty"
                    suspected!=null -> "Postal code '$suspected' is not a valid 6-digit Singapore postal code"
                    else -> "No 6-digit Singapore postal code found in the address"
                },
                originalMessage=block.joinToString("\n").trim()
            ))
            null
        }
        else {
            val phoneField=fields[OrderField.PHONE].orEmpty()
            val phone=Regex("(?i)wa\\.me/\\+?([0-9]+)").find(phoneField)?.groupValues?.get(1)
                ?: phoneField.lines().firstOrNull {it.isNotBlank()}
            val total=fields[OrderField.PRICE].orEmpty()
            val amount=Regex("(?i)^(?:\\$[ \t]*|SGD[ \t]*)?([0-9]+(?:\\.[0-9]{1,2})?)(?![0-9.])").find(total)?.groupValues?.get(1)
            CustomerOrder(postalCode=postal,customerName=fields[OrderField.NAME]?.lines()?.firstOrNull {it.isNotBlank()},
                phoneNumber=normalizeCustomerPhone(phone),fullAddress=address,
                parcelPrice=amount?.let {normalizedCurrency(it)?.toBigDecimal()},
                paymentStatus=Regex("(?i)\\b(COD|PAYNOW)\\b").find(total)?.value?.uppercase(java.util.Locale.ENGLISH),
                originalMessage=block.joinToString("\n").trim().takeIf { it.isNotBlank() })
        }
    }
    return OrderImport(orders,failed,failedOrders)
}
fun orderPrice(order: CustomerOrder?) = order?.parcelPrice?.let { "$${it.setScale(2).toPlainString()}" } ?: "—"
fun orderPayment(order: CustomerOrder?) = when (order?.paymentStatus) { "COD" -> "COD"; "PAYNOW" -> "PayNow"; else -> "—" }
fun customerAddress(stop: Stop) = stop.order?.fullAddress?.takeIf { it.isNotBlank() } ?: stop.place.address
fun displayCustomerPhone(phone: String?) = phone?.takeIf { it.length == 11 && it.startsWith("+65") }?.let { "+65 ${it.substring(3,7)} ${it.substring(7)}" } ?: phone ?: "—"

/** Expand optimized geographic visits to individual order IDs without changing optimizer costs. */
fun expandCustomerOrders(plan: Plan, orders: List<CustomerOrder>): Plan {
    require(orders.size in 1..50 && orders.map { it.orderId }.distinct().size == orders.size)
    require(plan.stops.map { it.place.postal }.toSet() == orders.map { it.postalCode }.toSet())
    val pairs = plan.stops.flatMap { stop -> orders.filter { it.postalCode == stop.place.postal }.mapIndexed { i, order ->
        Triple(stop.place, if (i == 0) stop.leg else Leg(0.0,0.0,0.0), order)
    } }
    val result = schedule(pairs.map { it.first }, pairs.map { it.second } + plan.returnLeg,
        LocalDateTime.parse(plan.start), plan.serviceMinutes, plan.mode, plan.geometry, plan.startLocation,
        endLocation = plan.endLocation, endAtLastDelivery = plan.endAtLastDelivery)
    return result.copy(id = plan.id, created = plan.created, stops = result.stops.mapIndexed { i, stop -> stop.copy(orderId = pairs[i].third.orderId, order = pairs[i].third) })
}
