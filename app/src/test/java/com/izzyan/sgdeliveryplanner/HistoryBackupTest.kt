package com.izzyan.sgdeliveryplanner

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime
import java.util.UUID
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28],manifest=Config.NONE)
class HistoryBackupTest {
    private val app get()=ApplicationProvider.getApplicationContext<Application>()
    private val databases=mutableListOf<PlannerDb>()
    private fun db()=Room.inMemoryDatabaseBuilder(app,PlannerDb::class.java).build().also(databases::add)
    @After fun close(){databases.forEach{it.close()}}
    private fun plan():Plan {
        val place=Place("735689",1.44,103.77,"689","Woodlands","689 Woodlands Drive")
        val scheduled=schedule(listOf(place,place),List(3){Leg(1.0,60.0,0.0)},
            LocalDateTime.of(2026,10,4,10,0),8,"Normal",emptyList())
        return scheduled.copy(stops=scheduled.stops.mapIndexed { i,stop ->
            stop.copy(orderId="order-"+i,order=CustomerOrder(orderId="order-"+i,
                postalCode=place.postal,customerName="Customer "+i,phoneNumber="+6588888888",
                paymentStatus=if(i==0)"COD" else "PAYNOW",proofFileId=if(i==0)"delivery_backup_test.jpg" else null,
                paymentProofFileId=if(i==0)"payment_backup_test.jpg" else null))
        })
    }
    private fun createProof(name:String,color:Int):File {
        val f=File(app.filesDir,"order_proofs/"+name)
        check(f.parentFile!!.isDirectory||f.parentFile!!.mkdirs())
        val image=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888).apply {eraseColor(color)}
        f.outputStream().use { image.compress(Bitmap.CompressFormat.JPEG,95,it) }
        image.recycle()
        return f
    }
    @Test fun paymentCapacityFailureDoesNotLeaveRoutesWithDeletedProofs()=runBlocking {
        val prefs=app.getSharedPreferences("payment_ledger",android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val imported=PaymentRecord("2026-10-26",2,"15.00","30.00","2.00","3.00","35.00")
        val existing=PaymentRecord("2026-10-27",1,"10.00","10.00","0.00","0.00","10.00")
        val photo=createProof("delivery_backup_test.jpg",Color.GREEN)
        val original=plan()
        val archive=File(app.cacheDir,"restore-capacity-${UUID.randomUUID()}.zip")
        try {
            assertTrue(PaymentLedger(app).append(imported))
            val source=db()
            source.dao().save(SavedRoute(original.id,PlanJson.encode(original),original.created))
            HistoryBackup(app,source.dao()).export(Uri.fromFile(archive))
            photo.delete()
            val saved=com.google.gson.Gson().toJson(List(10000) {existing})
            assertTrue(prefs.edit().putString("records",saved).commit())
            val destination=db()
            assertTrue(runCatching { HistoryBackup(app,destination.dao()).restore(Uri.fromFile(archive)) }.isFailure)
            assertNull("A failed restore must not leave an inserted route",destination.dao().route(original.id))
            assertFalse(photo.exists())
            assertEquals(saved,prefs.getString("records",null))
        } finally {archive.delete();photo.delete();prefs.edit().clear().commit()}
    }
    @Test fun failureAfterMetadataWritesRollsBackRoutesPreferencesAndNewProofFiles()=runBlocking {
        val payments=app.getSharedPreferences("payment_ledger",android.content.Context.MODE_PRIVATE)
        val locations=app.getSharedPreferences("start_end_locations",android.content.Context.MODE_PRIVATE)
        payments.edit().clear().commit();locations.edit().clear().commit()
        val imported=PaymentRecord("2026-10-26",2,"15.00","30.00","2.00","3.00","35.00")
        val existing=PaymentRecord("2026-10-27",1,"10.00","10.00","0.00","0.00","10.00")
        val ledger=PaymentLedger(app)
        val tax=PaymentTaxOverrideLedger(app)
        val settings=StartLocationSettings(app)
        val photo=createProof("delivery_backup_test.jpg",Color.GREEN)
        val original=plan()
        val archive=File(app.cacheDir,"restore-rollback-${UUID.randomUUID()}.zip")
        try {
            assertTrue(ledger.append(imported))
            assertTrue(tax.save(java.time.LocalDate.of(2026,10,26),"2.00"))
            settings.saveHome(woodlandsStartLocation.copy(address="Imported Home"))
            val source=db()
            source.dao().save(SavedRoute(original.id,PlanJson.encode(original),original.created))
            HistoryBackup(app,source.dao()).export(Uri.fromFile(archive))
            photo.delete();payments.edit().clear().commit()
            assertTrue(ledger.append(existing))
            assertTrue(tax.save(java.time.LocalDate.of(2026,10,27),"7.00"))
            settings.saveHome(woodlandsStartLocation.copy(address="Existing Home"))
            locations.edit().putString("unrelated_setting","keep me").commit()
            val beforePayments=payments.all.toMap()
            val beforeLocations=locations.all.toMap()
            val destination=db()
            val untouched=SavedRoute("untouched","original route","2026-10-01")
            destination.dao().save(untouched)
            var metadataWasApplied=false
            val failingDao=object:PlannerDao by destination.dao() {
                override fun restoreRoutesWithMetadata(rows:List<SavedRoute>,saveMetadata:()->Unit):List<Long> =
                    destination.dao().restoreRoutesWithMetadata(rows) {
                        saveMetadata()
                        assertTrue(ledger.read().contains(imported))
                        assertEquals("Imported Home",settings.home()?.address)
                        metadataWasApplied=true
                        throw java.io.IOException("Simulated failure after metadata writes")
                    }
            }
            val failure=runCatching { HistoryBackup(app,failingDao).restore(Uri.fromFile(archive)) }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertTrue(metadataWasApplied)
            assertNull(destination.dao().route(original.id))
            assertEquals(untouched,destination.dao().route(untouched.id))
            assertEquals(beforePayments,payments.all)
            assertEquals(beforeLocations,locations.all)
            assertFalse(photo.exists())
        } finally {archive.delete();photo.delete();payments.edit().clear().commit();locations.edit().clear().commit()}
    }
    @Test fun backupRestoresMultipleIndependentOrdersBothProofPhotosAndNeverOverwritesExistingRoute()=runBlocking {
        val payment=createProof("payment_backup_test.jpg",Color.RED)
        val delivery=createProof("delivery_backup_test.jpg",Color.GREEN)
        val original=plan()
        val first=db()
        first.dao().save(SavedRoute(original.id,PlanJson.encode(original),original.created))
        val out=File(app.cacheDir,"history-export-"+UUID.randomUUID()+".zip")
        try {
            val result=HistoryBackup(app,first.dao()).export(Uri.fromFile(out))
            assertEquals(1,result.routes);assertEquals(2,result.photos);assertEquals(0,result.missing)
            ZipFile(out).use { zip ->
                assertNotNull(zip.getEntry("manifest.json"))
                assertNotNull(zip.getEntry("routes.json"))
                assertNotNull(zip.getEntry("proofs/payment_backup_test.jpg"))
                assertNotNull(zip.getEntry("proofs/delivery_backup_test.jpg"))
            }
            payment.delete();delivery.delete()
            val second=db()
            val restored=HistoryBackup(app,second.dao()).restore(Uri.fromFile(out))
            assertEquals(1,restored.restored);assertEquals(0,restored.skipped)
            assertTrue(payment.isFile);assertTrue(delivery.isFile)
            val recovered=PlanJson.decode(requireNotNull(second.dao().route(original.id)).json)
            assertEquals(original,recovered)
            assertEquals(2,recovered.stops.count { it.place.postal=="735689" })
            assertEquals(2,recovered.stops.map { it.orderId }.distinct().size)
            assertTrue(generateSingleDeliveryReport(app,recovered.stops[0],0).isFile)
            val current=original.copy(remark="TODAY'S UNSENT CUSTOMER NOTES")
            second.dao().save(SavedRoute(current.id,PlanJson.encode(current),current.created))
            val next=HistoryBackup(app,second.dao()).restore(Uri.fromFile(out))
            assertEquals(0,next.restored);assertEquals(1,next.skipped)
            assertEquals(current,PlanJson.decode(requireNotNull(second.dao().route(current.id)).json))
        } finally {out.delete();payment.delete();delivery.delete()}
    }

    @Test fun backupAndRestoreIncludePaymentHistoryWithoutDuplicatingOnRetry()=runBlocking {
        val prefs = app.getSharedPreferences("payment_ledger", android.content.Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val ledger = PaymentLedger(app)
        val firstPayment = PaymentRecord("2026-10-26", 2, "15.00", "30.00", "2.00", "3.00", "35.00")
        val secondPayment = PaymentRecord("2026-10-27", 1, "10.00", "10.00", "0.00", "0.00", "10.00")
        assertTrue(ledger.append(firstPayment))
        assertTrue(ledger.append(secondPayment))
        val taxLedger = PaymentTaxOverrideLedger(app)
        assertTrue(taxLedger.save(java.time.LocalDate.of(2026, 10, 26), "23.50"))
        val archive = File(app.cacheDir, "payment-backup-" + UUID.randomUUID() + ".zip")
        try {
            val source = db()
            val summary = HistoryBackup(app, source.dao()).export(Uri.fromFile(archive))
            assertEquals(2, summary.payments)
            ZipFile(archive).use { zip ->
                assertNotNull(zip.getEntry("payments.json"))
                assertNotNull(zip.getEntry("payment_tax_overrides.json"))
                assertTrue(zip.getInputStream(zip.getEntry("manifest.json"))
                    .bufferedReader().readText().contains("\"version\":3"))
            }
            prefs.edit().clear().commit()
            assertTrue(ledger.read().isEmpty())
            assertTrue(taxLedger.read().isEmpty())
            val destination = db()
            val restored = HistoryBackup(app, destination.dao()).restore(Uri.fromFile(archive))
            assertEquals(2, restored.payments)
            assertEquals(listOf(firstPayment, secondPayment), ledger.read())
            assertEquals("23.50", taxLedger.read()["2026-10-26"])
            assertEquals(0, HistoryBackup(app, destination.dao()).restore(Uri.fromFile(archive)).payments)
            assertEquals(listOf(firstPayment, secondPayment), ledger.read())
            assertEquals(mapOf("2026-10-26" to "23.50"), taxLedger.read())
        } finally {
            archive.delete()
            prefs.edit().clear().commit()
        }
    }

    @Test fun legacyV1HistoryZipWithoutPaymentFileStillRestores()=runBlocking {
        val source = db()
        val route = plan().copy(stops = plan().stops.map {
            it.copy(order = null)
        })
        source.dao().save(SavedRoute(route.id, PlanJson.encode(route), route.created))
        val backup = File(app.cacheDir,"legacy-history-" + UUID.randomUUID() + ".zip")
        try {
            java.util.zip.ZipOutputStream(backup.outputStream()).use { zip ->
                val header = """{"format":"sg-delivery-history","version":1,"routeCount":1}"""
                zip.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
                zip.write(header.toByteArray()); zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("routes.json"))
                zip.write(com.google.gson.Gson().toJson(listOf(SavedRoute(route.id, PlanJson.encode(route), route.created))).toByteArray())
                zip.closeEntry()
            }
            val output = db()
            val result = HistoryBackup(app, output.dao()).restore(Uri.fromFile(backup))
            assertEquals(1, result.restored)
            assertEquals(0, result.payments)
            assertNotNull(output.dao().route(route.id))
        } finally { backup.delete() }
    }

    @Test fun maliciousArchiveEntryIsRejectedWithoutTouchingExistingProof()=runBlocking {
        val existing=createProof("payment_backup_test.jpg",Color.BLUE)
        val dest=db()
        val out=File(app.cacheDir,"invalid-history-"+UUID.randomUUID()+".zip")
        try {
            java.util.zip.ZipOutputStream(out.outputStream()).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("../evil"))
                zip.write(byteArrayOf(3,4,5))
                zip.closeEntry()
            }
            try {HistoryBackup(app,dest.dao()).restore(Uri.fromFile(out));fail("Malicious ZIP accepted")}
            catch(e:Exception){assertTrue(e.message.orEmpty().contains("Unexpected"))}
            assertTrue(existing.isFile)
        }finally{out.delete();existing.delete()}
    }
}
