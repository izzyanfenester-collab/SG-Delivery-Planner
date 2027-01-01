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
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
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
  assertTrue(ImageIO.write(BufferedImage(8,8,BufferedImage.TYPE_INT_RGB),"jpg",photo))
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
