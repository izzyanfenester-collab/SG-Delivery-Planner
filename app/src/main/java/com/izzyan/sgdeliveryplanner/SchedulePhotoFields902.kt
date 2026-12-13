package com.izzyan.sgdeliveryplanner

import java.math.BigDecimal
import java.util.Locale

/** Presentation-only fields derived from the original message of this parcel.
 * Never infer from the postal, customer name, payment mode or another parcel.
 */
internal object SchedulePhotoFields902 {
    private const val UNKNOWN = "NOT SET"
    private val explicit = Regex("""(?i)(?<![\p{L}\p{N}])(TT|PP|PT)[ \t]*(?:[.\-_][ \t]*)?CO(?![\p{L}\p{N}])""")
    private val heading = Regex("""(?im)^[^\p{L}\p{N}\r\n]*(?:\d+[ \t]*[-–—][ \t]*)?ORDER\b""")
    private val cs = Regex("""(?im)^[^\p{L}\p{N}\r\n]*CS[ \t]*:""")
    private val item = Regex("""(?im)^[^\p{L}\p{N}\r\n]*Item[ \t]+Colou?r[ \t]*(?:&|and)[ \t]*Size[ \t]*:""")
    private val facebook = Regex("""(?im)^[^\p{L}\p{N}\r\n]*Facebook[ \t]+Page[ \t]*:""")
    // Explicit currency and payment marker on a Total line. This is a read-only
    // fallback for older orders whose parser could not capture the S$ prefix.
    private val total = Regex("""(?im)^[^\p{L}\p{N}\r\n]*Total[ \t]*:[ \t]*(?:S[ \t]*)?\x24[ \t]*([0-9]+(?:\.[0-9]{1,2})?)[ \t]*\((?:COD|PAYNOW)\)[ \t]*$""")
    private val forwarding = Regex("""(?m)^[ \t]*\[[0-9]{1,4}[/.-][0-9]{1,2}[^]\n]*][ \t]*[^:\n]+:[ \t]*|^[ \t]*[0-9]{1,4}[/.-][0-9]{1,2}(?:[/.-][0-9]{2,4})?,[ \t]*[0-9]{1,2}:[0-9]{2}[^\n]*? - [^:\n]+:[ \t]*""")

    private fun body(order: CustomerOrder?) =
        order?.originalMessage.orEmpty().replace("\r\n", "\n").replace('\r', '\n').replace(forwarding, "")

    fun supplier(order: CustomerOrder?): String {
        val text = body(order)
        val codes = explicit.findAll(text).map { it.groupValues[1].uppercase(Locale.ENGLISH) }.toSet()
        if (codes.size > 1) return UNKNOWN
        codes.singleOrNull()?.let { return it }
        return if (heading.containsMatchIn(text) && cs.containsMatchIn(text) &&
            item.containsMatchIn(text) && facebook.containsMatchIn(text)) "LT" else UNKNOWN
    }

    fun price(order: CustomerOrder?): String {
        val value = order?.parcelPrice ?: total.findAll(body(order)).toList().singleOrNull()
            ?.groupValues?.get(1)?.toBigDecimalOrNull()
        if (value == null || value.signum() < 0) return UNKNOWN
        val compact = value.stripTrailingZeros()
        val amount = if (compact.scale() <= 0) compact.toPlainString()
            else value.setScale(maxOf(2, compact.scale())).toPlainString()
        return "$" + amount
    }
}
