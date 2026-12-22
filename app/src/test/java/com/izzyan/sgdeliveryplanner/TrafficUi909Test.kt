package com.izzyan.sgdeliveryplanner

import android.graphics.Bitmap
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35], qualifiers="en-rSG-w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class TrafficUi909Test {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val example=Site909("sample","Accident",GpsPoint(1.32,103.804),
        "(22/12)14:12 Accident on PIE (towards Changi Airport) after Exit 4.")
    private fun save(name:String){
        ui.waitForIdle()
        ui.runOnIdle {
            val root=ui.activity.findViewById<View>(android.R.id.content)
            val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(bitmap))
            val out=File("build/reports/b909").apply{mkdirs()}
            File(out,"B909-$name-Simulation.png").outputStream().use{
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
            }
            bitmap.recycle()
        }
    }
    @Test fun incidentDetail(){
        ui.setContent{
            IzzDeliveryTheme(true){
                Column(Modifier.fillMaxSize().background(PremiumNavy).padding(24.dp),
                    verticalArrangement=Arrangement.spacedBy(20.dp)){
                    Text("SIMULATION  /  INCIDENT DETAIL",color=PremiumGold,fontSize=15.sp)
                    HorizontalDivider()
                    Incident909(example,420.0,1797920100000L,false)
                    HorizontalDivider()
                    Text("Test data only · No live LTA connection",color=Color.White,fontSize=12.sp)
                }
            }
        }
        ui.onNodeWithText("Accident").assertIsDisplayed()
        ui.onNodeWithText("Towards Changi Airport").assertIsDisplayed()
        ui.onNodeWithText("420 m",substring=true).assertIsDisplayed()
        save("Incident")
    }
    @Test fun trafficLayerComponents(){
        val links=listOf(8,6,3,1,0).mapIndexed{i,band->
            val y=1.324-i*.002
            val low=maxOf(0.0,(band-1)*10.0)
            Link909("$i","PIE",1,band,low,low+9,GpsPoint(y,103.801),GpsPoint(y,103.805))
        }
        val net=Network909(links)
        val features=lines909(net,false).features()!!
        assertEquals(5,features.size)
        assertTrue(lines909(net,true).features()!!.all{it.getStringProperty("colour")=="#9CA3AF"})
        val marker=markers909(listOf(example)).features()!!.single()
        assertEquals(example.key,marker.getStringProperty("key"))
        assertEquals(103.804,(marker.geometry() as org.maplibre.geojson.Point).longitude(),.000001)
        val kinds=listOf(Kind909.CAMERA,Kind909.WORKS,Kind909.ACCIDENT,Kind909.CLOSURE,Kind909.DIVERSION)
        val icons=kinds.map{icon909(it,3f,ui.activity.resources).let{b->Bitmap.createScaledBitmap(b,90,90,true)}}
        ui.setContent {
            IzzDeliveryTheme(true) {
                Column(Modifier.fillMaxSize().background(PremiumNavy).padding(20.dp),
                    verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Text("SIMULATION  /  TRAFFIC LAYER",color=PremiumGold,fontSize=15.sp)
                    Text("Test road grid · No live map or LTA connection",color=Color.White,fontSize=12.sp)
                    Canvas(Modifier.fillMaxWidth().height(280.dp).background(Color(0xffecf1e8))){
                        val w=size.width
                        val h=size.height
                        for(i in 0..6)drawLine(Color.White,Offset(i*w/6,0f),Offset(i*w/6,h),24f)
                        features.forEachIndexed{i,f->
                            val y=h*(i+1)/6
                            drawLine(Color.White,Offset(0f,y),Offset(w,y),45f)
                            drawLine(Color(android.graphics.Color.parseColor(f.getStringProperty("colour"))),
                                Offset(.08f*w,y),Offset(.92f*w,y),21f,StrokeCap.Round)
                            drawContext.canvas.nativeCanvas.drawBitmap(icons[i],w*(i+2)/8-45,y-45,null)
                        }
                    }
                    TrafficBadge909("SIMULATION · Example only",Kind909.ACCIDENT.alert)
                    TrafficLegend909()
                }
            }
        }
        ui.onNodeWithText("Accident reported ahead.").assertIsDisplayed()
        save("Traffic")
    }
    @Test fun preferenceAndUnavailableStatus(){
        val s=LiveTraffic909(ui.activity)
        s.setLive(false)
        assertFalse(LiveTraffic909(ui.activity).enabled)
        assertEquals("LIVE TRAFFIC OFF",status909(s))
        assertNull(s.displayNetwork)
        assertTrue(s.sites.isEmpty())
        s.setLive(true)
        assertEquals("TRAFFIC UNAVAILABLE",status909(s))
        s.outside=true
        assertEquals("OUTSIDE LTA COVERAGE",status909(s))
    }
    @Test fun dataContractAndVoice(){
        val net=parseSpeeds909(JsonParser.parseString("""[["1","PIE",1,2,10,19,1.32,103.80,1.32,103.809]]""").asJsonArray)
        assertEquals(14.5,net.links.single().speed,.01)
        val event=parseSites909(JsonParser.parseString("""[["x","Accident",1.32,103.804,"Accident on PIE"]]""").asJsonArray,false)
        assertEquals(Kind909.ACCIDENT,event.single().kind)
        val camera=parseSites909(JsonParser.parseString("""[["4",1.32,103.804,"https://example.invalid/test.jpg"]]""").asJsonArray,true)
        assertEquals(Kind909.CAMERA,camera.single().kind)
        val phrase=VoicePhrase("lta-ACCIDENT",VoicePriority.CHARACTER,listOf(VoicePart("lta909",example.kind.alert)))
        assertEquals("Accident reported ahead.",NavigationSpeech908.sentence(phrase,NavigationSpeech908::transcript))
        assertTrue(phrase.priority.rank<VoicePriority.CAMERA.rank && phrase.priority.rank<VoicePriority.CRITICAL.rank)
    }
}
