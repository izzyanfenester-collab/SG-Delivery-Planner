package com.izzyan.sgdeliveryplanner
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.Assert.*
import kotlinx.coroutines.runBlocking
class Upgrade911Test {
    @Test fun persist(){
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val id=runBlocking{LiveTraffic909(ctx).deviceId()}
        assertEquals(64,id.length)
        val db=androidx.room.Room.databaseBuilder(ctx,PlannerDb::class.java,"planner.db").build()
        val row=SavedRoute("upgrade911","{}", "2026-12-22")
        val prefs=ctx.getSharedPreferences("traffic909",0)
        if(InstrumentationRegistry.getArguments().getString("phase")=="before"){
            runBlocking{db.dao().save(row)}
            assertTrue(prefs.edit().putString("probe",id).putLong("last.$id",123456L).putBoolean("enabled",false).commit())
        }else{
            assertEquals(prefs.getString("probe",null),id)
            assertEquals(123456L,prefs.getLong("last.$id",0))
            assertFalse(LiveTraffic909(ctx).enabled)
            assertEquals(row,runBlocking{db.dao().route(row.id)})
        }
        db.close()
    }
}