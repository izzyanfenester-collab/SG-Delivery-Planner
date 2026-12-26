package com.izzyan.sgdeliveryplanner

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.math.BigDecimal
import java.time.LocalDate
import java.util.concurrent.TimeUnit

private const val DELIVERY_LINK_CONFIG = "https://raw.githubusercontent.com/izzyanfenester-collab/SG-Delivery-Planner/feature/build-914-delivery-link-testing/deliverylink914/endpoint.json"
internal data class DeliveryBatch914(
    val id: String, val date: LocalDate, val start: StartLocation,
    val end: EndLocationSelection, val orders: List<CustomerOrder>
)

internal fun deliveryOrigin914(origin: String): String {
    require(origin.matches(Regex("""https://sg-delivery-link-testing\.[a-z0-9-]+\.workers\.dev"""))) { "Delivery Link testing server is not configured." }
    return origin
}

internal fun deliveryBatchId914(link: String, origin: String): String {
    val expected = deliveryOrigin914(origin)
    val url = link.trim().toHttpUrl()
    require(url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
        url.query == null && url.fragment == null && "https://${url.host}" == expected)
    val match = Regex("""/d/([A-Za-z0-9_-]{43})""").matchEntire(url.encodedPath)
    return requireNotNull(match) { "Paste the complete SG Delivery Link." }.groupValues[1]
}


// Only URLs belonging to the isolated testing endpoint may enter the app-link flow.
internal fun verifiedIncomingDeliveryLink915(raw: String?): String? =
    raw?.takeIf { candidate -> runCatching {
        deliveryBatchId914(candidate, "https://sg-delivery-link-testing.izzyan-fenester.workers.dev")
    }.isSuccess }

internal fun decodeDeliveryBatch914(raw: String, batchId: String, runnerFp: String, now: Long): DeliveryBatch914 {
    val root = JsonParser.parseString(raw).asJsonObject
    fun field(obj: JsonObject, name: String, max: Int, required: Boolean = true): String {
        val element = obj.get(name)
        require(element != null && element.isJsonPrimitive && element.asJsonPrimitive.isString)
        val text = element.asString
        require(text.length <= max && (!required || text.isNotBlank()) &&
            text.none { it.code < 32 && it != '\n' && it != '\r' && it != '\t' })
        return text
    }
    require(root.get("schema").asInt == 1 && field(root,"batchId",43) == batchId &&
        field(root,"runnerFp",64) == runnerFp)
    require(root.get("expires").asLong in (now+1)..(now+48L*60*60*1000+120000))
    val date = LocalDate.parse(field(root,"deliveryDate",10))
    val start = when (field(root,"start",20)) {
        "WOODLANDS" -> woodlandsStartLocation
        "TUAS" -> tuasStartLocation
        else -> error("Invalid start checkpoint")
    }
    val end = when (field(root,"end",20)) {
        "WOODLANDS" -> EndLocationSelection(false,woodlandsEndLocation)
        "TUAS" -> EndLocationSelection(false,tuasEndLocation)
        "LAST_DELIVERY" -> EndLocationSelection(true)
        else -> error("Invalid end checkpoint")
    }
    val list = root.getAsJsonArray("orders")
    require(list.size() in 1..50)
    val seen = mutableSetOf<String>()
    val awbPrefix = "S" + date.toString().substring(2).replace("-","")
    val orders = list.map {
        val item = it.asJsonObject
        val awb = field(item,"awb",10)
        require(awb.matches(Regex(Regex.escape(awbPrefix)+"[0-9]{3}")) && !awb.endsWith("000") && seen.add(awb))
        val orderRef = field(item,"orderId",40)
        val postal = field(item,"postal",6)
        val name = field(item,"customer",120)
        val address = field(item,"address",500)
        val phone = field(item,"phone",20)
        val seller = field(item,"seller",120)
        val payment = field(item,"payment",8)
        val amount = field(item,"amount",12)
        val notes = field(item,"notes",500,false)
        require(postal.matches(Regex("[0-9]{6}")) && Regex("(?<![0-9])"+postal+"(?![0-9])").containsMatchIn(address))
        require(phone.matches(Regex("[+]65[89][0-9]{7}")) && payment in setOf("COD","PAYNOW","PAYLATER") &&
            amount.matches(Regex("[0-9]{1,7}\\.[0-9]{2}")))
        val items = item.getAsJsonArray("items")
        require(items.size() in 1..6)
        val itemText = items.mapIndexed { index, entry ->
            val detail = entry.asJsonObject
            val qty = detail.get("qty").asInt
            require(qty in 1..999)
            "${index+1}. ${field(detail,"product",200)} | ${field(detail,"variant",200,false)} × $qty"
        }.joinToString("\n")
        val message = buildString {
            append("$seller\nAWB: $awb\nOrder ID: $orderRef\nTotal: $$amount ($payment)\n")
            append("Nama: $name\nAlamat:\n$address\nNo.telefon: $phone\nOrder:\n$itemText")
            if(notes.isNotEmpty())append("\nNotes: $notes")
        }
        CustomerOrder(orderId="DL914-$batchId-$awb",postalCode=postal,customerName=name,
            phoneNumber=phone,fullAddress=address,parcelPrice=BigDecimal(amount),paymentStatus=payment,originalMessage=message)
    }
    return DeliveryBatch914(batchId,date,start,end,orders)
}

internal class DeliveryLinkClient914 {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(20,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS).callTimeout(45,TimeUnit.SECONDS).build()
    suspend fun fetch(link: String): DeliveryBatch914 = withContext(Dispatchers.IO) {
        val origin = http.newCall(Request.Builder().url(DELIVERY_LINK_CONFIG).build()).execute().use { r ->
            check(r.isSuccessful) { "Delivery Link testing config is unavailable." }
            val source = requireNotNull(r.body).source()
            check(!source.request(4097))
            deliveryOrigin914(JsonParser.parseString(source.readUtf8()).asJsonObject.get("url").asString)
        }
        val id = deliveryBatchId914(link,origin)
        val path = "/v1/batches/$id"
        val builder = Request.Builder().url(origin+path)
        Identity909.sign(builder,path)
        http.newCall(builder.build()).execute().use { r ->
            if(r.code==403) error("This testing runner is not authorized. Ask the admin to register this Device ID.")
            if(r.code==404) error("Delivery link expired, is invalid, or is assigned to another runner.")
            check(r.isSuccessful) { "Delivery Link service unavailable. Try again." }
            val source=requireNotNull(r.body).source()
            check(!source.request(180001)) { "Batch response exceeds the testing limit." }
            decodeDeliveryBatch914(source.readUtf8(),id,Identity909.fingerprint(),System.currentTimeMillis())
        }
    }
}
