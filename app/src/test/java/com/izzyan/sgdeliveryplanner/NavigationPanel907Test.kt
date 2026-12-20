package com.izzyan.sgdeliveryplanner

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
@Config(sdk=[35], qualifiers="zh-rCN-w400dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NavigationPanel907Test {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun englishOnlyPanelFromMultilingualRouteWithDeviceInChinese() {
        val current="Pasir Ris Drive 1; 巴西立1通道; பாசிர் ரிஸ்"
        val raw="Turn left onto Pasir Ris Street 11/巴西立11街/பாசிர் ரிஸ்."
        val steps=NavigationPanelSigns.metadata("""{"routes":[{"legs":[{"steps":[
            {"name":"$current","maneuver":{"type":"depart"}},
            {"name":"巴西立11街; பாசிர் ரிஸ்","name:en":"Pasir Ris Street 11.","maneuver":{
            "type":"turn","modifier":"left","instruction":"$raw"}}]}]}]}""")
        val cue=NavigationPanelSigns.cue("turn","left",raw,steps[1],steps[0])
        val roads=RoadGuidance907.panel(steps,steps.indices.map { RoadGuidance907.resolve(steps,it) },
            0,1,current,null,raw,cue)
        val lanes=LaneStrip885(1,listOf(LaneDirection885.LEFT,LaneDirection885.STRAIGHT,
            LaneDirection885.STRAIGHT,LaneDirection885.RIGHT).mapIndexed { index,d ->
                GuidanceLane885(listOf(d),index==0,if(index==0) setOf(d) else emptySet())
            })
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(3f,1f)) {
                IzzDeliveryTheme(true) {
                    NavigationGuidanceHeader885(VisualGuidanceState885(lanes),
                        Modifier.width(376.dp).testTag("english-panel")) {
                        NavigationPrimaryInstruction885(cue,false,false,293.0,raw,current,392,roads)
                    }
                }
            }
        }
        ui.waitForIdle()
        listOf("293 m","Pasir Ris Street 11","Current: Pasir Ris Drive 1").forEach {
            ui.onNodeWithText(it).assertIsDisplayed()
        }
        listOf("巴西立","பாசிர்",";").forEach { ui.onNodeWithText(it,substring=true).assertDoesNotExist() }
        ui.onNodeWithTag("gps-lane-0").assertIsSelected()
        for(i in 1..3) ui.onNodeWithTag("gps-lane-$i").assertIsNotSelected()
        val bounds=ui.onNodeWithTag("english-panel",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val out=File("build/reports/b907").apply { mkdirs() }
        ui.runOnIdle {
            val root=ui.activity.findViewById<View>(android.R.id.content)
            val location=IntArray(2)
            root.getLocationInWindow(location)
            val screen=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            root.draw(Canvas(screen))
            val panel=Bitmap.createBitmap(screen,bounds.left.toInt(),bounds.top.toInt(),
                bounds.width.toInt(),bounds.height.toInt())
            assertEquals(1128,panel.width)
            assertTrue(panel.height>280)
            File(out,"SG-Delivery-B907-GPS-Panel.png").outputStream().use {
                assertTrue(panel.compress(Bitmap.CompressFormat.PNG,100,it))
            }
            panel.recycle()
            screen.recycle()
        }
    }
}
