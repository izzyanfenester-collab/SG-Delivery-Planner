package com.izzyan.sgdeliveryplanner

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.*
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.UUID
import java.util.zip.*

data class HistoryBackupResult(val routes:Int, val photos:Int, val missing:Int, val payments:Int = 0)
data class HistoryRestoreResult(val restored:Int, val skipped:Int, val photos:Int, val payments:Int = 0)

/** A portable, unencrypted ZIP with saved routes and their private proof images. */
class HistoryBackup(private val context:Context, private val dao:PlannerDao) {
    private companion object { val restoreLock=Mutex() }
    private val gson=Gson()
    private val store=OrderProofStore(context)
    private val paymentLedger=PaymentLedger(context)
    private val taxOverrideLedger=PaymentTaxOverrideLedger(context)
    private val imageName=Regex("[A-Za-z0-9_-]+\\.jpg")
    private fun photoIds(plan:Plan)=plan.stops.flatMap { listOfNotNull(it.order?.proofFileId,it.order?.paymentProofFileId) }
        .filter { imageName.matches(it) }.distinct()
    suspend fun export(uri:Uri):HistoryBackupResult=withContext(Dispatchers.IO) {
        val routes=dao.allHistoryForBackup()
        require(routes.size<=2000) { "Too many routes for one backup." }
        val names=routes.flatMap { photoIds(PlanJson.decode(it.json)) }.distinct()
        val available=names.mapNotNull { id -> store.file(id)?.let { id to it } }
        val json=gson.toJson(routes).toByteArray()
        require(json.size<=30*1024*1024) { "History file is too large." }
        val payments=paymentLedger.read()
        val paymentJson=gson.toJson(payments).toByteArray()
        require(paymentJson.size<=5*1024*1024) { "Payment history file is too large." }
        val taxOverrides=taxOverrideLedger.read()
        val taxOverridesJson=gson.toJson(taxOverrides).toByteArray()
        require(taxOverridesJson.size<=1024*1024) { "Tax override data is too large." }
        val manifest=gson.toJson(mapOf("format" to "sg-delivery-history","version" to 3,
            "routeCount" to routes.size,"paymentCount" to payments.size,
            "taxOverrideCount" to taxOverrides.size,
            "exportedAt" to LocalDateTime.now().toString()))
        val stream=context.contentResolver.openOutputStream(uri,"w") ?: error("Cannot write backup.")
        stream.use { target -> ZipOutputStream(target.buffered()).use { zip ->
            fun textEntry(name:String,bytes:ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
            textEntry("manifest.json",manifest.toByteArray())
            textEntry("routes.json",json)
            textEntry("payments.json",paymentJson)
            textEntry("payment_tax_overrides.json",taxOverridesJson)
            StartLocationSettings(context).home()?.let { textEntry("home_location.json",gson.toJson(it).toByteArray()) }
            available.forEach { (id,file) ->
                require(file.length()<=20L*1024*1024) { "Proof file too large." }
                zip.putNextEntry(ZipEntry("proofs/"+id))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        } }
        HistoryBackupResult(routes.size,available.size,names.size-available.size,payments.size)
    }

    private fun hash(file:File):ByteArray {
        val digest=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val bytes=ByteArray(8192)
            while(true){val n=input.read(bytes);if(n<0)break;digest.update(bytes,0,n)}
        }
        return digest.digest()
    }
    private fun restoreStrings(prefs:SharedPreferences, values:Map<String,String?>) {
        val editor=prefs.edit()
        values.forEach { (key,value) -> if(value==null)editor.remove(key) else editor.putString(key,value) }
        check(editor.commit()) { "Could not roll back restore metadata." }
    }
    suspend fun restore(uri:Uri):HistoryRestoreResult=restoreLock.withLock { withContext(Dispatchers.IO) {
        val tmp=File(context.cacheDir,"restore_"+UUID.randomUUID()).apply { check(mkdirs()) }
        try {
            val images=linkedMapOf<String,File>()
            val seen=hashSetOf<String>()
            var manifest:ByteArray?=null
            var routesJson:ByteArray?=null
            var paymentsJson:ByteArray?=null
            var taxOverridesJson:ByteArray?=null
            var homeJson:ByteArray?=null
            var total=0L
            val stream=context.contentResolver.openInputStream(uri) ?: error("Cannot read backup.")
            stream.use { source -> ZipInputStream(source.buffered()).use { zip ->
                while(true){
                    val entry=zip.nextEntry ?: break
                    val name=entry.name
                    require(!entry.isDirectory&&seen.add(name)) { "Invalid or duplicate archive entry." }
                    val cap=when {
                        name=="manifest.json" || name=="home_location.json" -> 32768L
                        name=="routes.json" -> 30L*1024*1024
                        name=="payments.json" -> 5L*1024*1024
                        name=="payment_tax_overrides.json" -> 1024L*1024
                        name.startsWith("proofs/")&&imageName.matches(name.removePrefix("proofs/")) -> 20L*1024*1024
                        else -> error("Unexpected backup file.")
                    }
                    var size=0L
                    val buffer=ByteArray(8192)
                    val text=if(name=="manifest.json"||name=="routes.json"||name=="payments.json"||
                        name=="payment_tax_overrides.json"||name=="home_location.json")ByteArrayOutputStream() else null
                    val id=name.removePrefix("proofs/")
                    if(text==null) require(images.size<5000) { "Too many images." }
                    val file=if(text==null)File(tmp,id) else null
                    val sink:OutputStream=text?:file!!.outputStream()
                    sink.use { out ->
                        while(true){
                            val n=zip.read(buffer)
                            if(n<0)break
                            size+=n; total+=n
                            require(size<=cap&&total<=350L*1024*1024) { "Backup exceeds safety limits." }
                            out.write(buffer,0,n)
                        }
                    }
                    if(name=="manifest.json")manifest=text!!.toByteArray()
                    else if(name=="routes.json")routesJson=text!!.toByteArray()
                    else if(name=="payments.json")paymentsJson=text!!.toByteArray()
                    else if(name=="payment_tax_overrides.json")taxOverridesJson=text!!.toByteArray()
                    else if(name=="home_location.json")homeJson=text!!.toByteArray()
                    else images[id]=file!!
                    zip.closeEntry()
                }
            } }
            val header=JsonParser.parseString(requireNotNull(manifest) { "Not an SG Delivery backup." }.toString(Charsets.UTF_8)).asJsonObject
            val version=header.get("version")?.asInt
            require(header.get("format")?.asString=="sg-delivery-history"&&version!=null&&version in 1..3) { "Unsupported backup format." }
            // v1 is routes/proofs; v2 adds payment records; v3 adds per-day Tax overrides.
            val payments=if(version>=2) {
                val bytes=requireNotNull(paymentsJson) { "Payment history missing from backup." }
                val parsed=gson.fromJson(bytes.toString(Charsets.UTF_8),Array<PaymentRecord>::class.java)?.toList()
                    ?: error("Invalid payment history in backup.")
                require(parsed.size<=10000 && parsed.size==header.get("paymentCount")?.asInt &&
                    parsed.all(::validPaymentRecord)) { "Invalid payment history in backup." }
                parsed
            } else {
                require(paymentsJson==null) { "Unexpected payment history in legacy backup." }
                emptyList()
            }
            val overrides:Map<String,String> = if(version==3) {
                val bytes=requireNotNull(taxOverridesJson) { "Tax overrides missing from backup." }
                val type=object : TypeToken<Map<String,String>>() {}.type
                val parsed=gson.fromJson<Map<String,String>>(bytes.toString(Charsets.UTF_8),type)
                    ?: error("Invalid Tax overrides in backup.")
                require(validTaxOverrides(parsed) && parsed.size==header.get("taxOverrideCount")?.asInt) {
                    "Invalid Tax overrides in backup."
                }
                parsed
            } else {
                require(taxOverridesJson==null) { "Unexpected Tax overrides in legacy backup." }
                emptyMap()
            }
            val restoredHome=homeJson?.let { gson.fromJson(it.toString(Charsets.UTF_8),StartLocation::class.java).also { p -> require(p.isValid() && p.type=="HOME") } }
            val rows=gson.fromJson(requireNotNull(routesJson) { "History data missing." }.toString(Charsets.UTF_8),
                Array<SavedRoute>::class.java).toList()
            require(rows.size<=2000&&rows.size==header.get("routeCount")?.asInt) { "Invalid history count." }
            require(rows.all { it.id.isNotBlank()&&it.id.length<=200&&it.created.length<=100 }&&
                rows.map { it.id }.distinct().size==rows.size) { "Invalid route identifiers." }
            val expected=rows.flatMap { row ->
                val plan=PlanJson.decode(row.json)
                require(plan.id==row.id) { "Route ID mismatch." }
                photoIds(plan)
            }.toSet()
            require(images.keys.all { it in expected }) { "Unexpected photo in backup." }
            images.forEach { (id,file) ->
                store.file(id)?.let { existing ->
                    require(hash(existing).contentEquals(hash(file))) { "Existing proof photo conflict; no data overwritten." }
                }
            }
            synchronized(UserDataWriteLock) {
                paymentLedger.previewRestore(payments)
                taxOverrideLedger.previewRestore(overrides)
            }
            val newFiles=mutableListOf<File>()
            try {
                images.forEach { (id,file) ->
                    if(store.file(id)==null) {
                        val dir=File(context.filesDir,"order_proofs").apply { check(isDirectory||mkdirs()) }
                        val dest=File(dir,id)
                        check(dest.createNewFile()) { "Proof photo appeared during restore; retry." }
                        newFiles.add(dest)
                        file.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }
                    }
                }
                synchronized(UserDataWriteLock) {
                    // All writers to these keys share this lock. Restore only the keys
                    // we own so unrelated settings are never overwritten during rollback.
                    val paymentPrefs=context.getSharedPreferences("payment_ledger",Context.MODE_PRIVATE)
                    val homePrefs=context.getSharedPreferences("start_end_locations",Context.MODE_PRIVATE)
                    val snapshots=listOf(
                        paymentPrefs to mapOf("records" to paymentPrefs.getString("records",null),
                            "tax_overrides_by_date" to paymentPrefs.getString("tax_overrides_by_date",null)),
                        homePrefs to mapOf("home" to homePrefs.getString("home",null)))
                    var metadataTouched=false
                    var restoredPayments=0
                    try {
                        val restored=dao.restoreRoutesWithMetadata(rows) {
                            metadataTouched=true
                            // Revalidate under the lock; other writes may have happened
                            // while proof files were copied. Any failure rolls back Room.
                            restoredPayments=paymentLedger.mergeRestored(payments)
                            taxOverrideLedger.mergeRestored(overrides)
                            restoredHome?.let { StartLocationSettings(context).saveHome(it) }
                        }.count { it!=-1L }
                        HistoryRestoreResult(restored,rows.size-restored,newFiles.size,restoredPayments)
                    } catch(e:Exception) {
                        if(metadataTouched) snapshots.forEach { (prefs,values) ->
                            runCatching { restoreStrings(prefs,values) }.exceptionOrNull()?.let(e::addSuppressed)
                        }
                        throw e
                    }
                }
            } catch(e:Exception) {
                newFiles.forEach { it.delete() }
                throw e
            }
        } finally { tmp.deleteRecursively() }
    } }
}
