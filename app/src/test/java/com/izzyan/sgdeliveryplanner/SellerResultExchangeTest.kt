package com.izzyan.sgdeliveryplanner

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime
import java.util.zip.ZipFile

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class)
class SellerResultExchangeTest {
 @Test fun importsActualSellerExportAndReturnsProof(){
  val context=ApplicationProvider.getApplicationContext<Context>()
  val raw=requireNotNull(javaClass.getResourceAsStream("/b916-demo-seller-route.json")).use{it.readBytes()}
  val imported=readSellerRoute(raw)
  var plan=createSellerPlan(imported,LocalDateTime.parse("2027-01-01T09:00:00"),8,"Normal","3.60")
  assertEquals(5,plan.stops.size)
  assertEquals(imported.route.parcels.map{it.awb},plan.stops.map{it.order!!.sellerAwb})
  val dir=File(context.filesDir,"order_proofs").apply{mkdirs()}
  val id="delivery_b916_demo.jpg"
  val photo=File(dir,id)
  // Valid synthetic 8x8 JPEG fixture; avoid desktop-only Java AWT in Android tests.
  photo.writeBytes(java.util.Base64.getDecoder().decode("/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCAAIAAgDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDw6iiivuTmP//Z"))
  plan=updateOrderProof(plan,plan.stops[0].orderId,ProofKind.DELIVERY,id,"2027-01-01T09:15:00")
  plan=reviewStop(plan,"DELIVERED","2027-01-01T09:16:00")
  val reopened=PlanJson.decode(PlanJson.encode(plan))
  val zip=writeSellerResults(context,reopened)
  ZipFile(zip).use{z->
   val body=z.getInputStream(z.getEntry("results.json")).readBytes()
   val m=sellerGson.fromJson(body.toString(Charsets.UTF_8),SellerResultManifest::class.java)
   assertEquals(imported.digest,m.routeSha256)
   assertEquals("DELIVERED",m.rows[0].status)
   assertEquals(imported.route.parcels[0].awb,m.rows[0].awb)
   val h=sellerSHA(photo.readBytes())
   assertArrayEquals(photo.readBytes(),z.getInputStream(z.getEntry("proofs/"+h)).readBytes())
   assertEquals(sellerSHA(body),z.getInputStream(z.getEntry("results.sha256")).readBytes().toString(Charsets.UTF_8))
  }
  val report=File("build/reports/b916-runner-results.zip").absoluteFile
  report.parentFile.mkdirs()
  zip.copyTo(report,overwrite=true)
 }
}
