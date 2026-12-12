package com.izzyan.sgdeliveryplanner

import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.*
import org.junit.Test

class CameraSafetyRemoteLimitTest {
    @Test fun unknownLengthResponseIsStoppedAtTheByteLimit() {
        var consumed=0
        var disconnected=false
        val source=object:InputStream() {
            override fun read():Int = if(consumed++<6_000_000) 'x'.code else -1
            override fun read(b:ByteArray,off:Int,len:Int):Int {
                val count=minOf(len,6_000_000-consumed)
                if(count<=0)return -1
                b.fill('x'.code.toByte(),off,off+count);consumed+=count;return count
            }
        }
        val connection=object:HttpURLConnection(URL("https://example.invalid/cameras")) {
            override fun connect()=Unit
            override fun disconnect() { disconnected=true }
            override fun usingProxy()=false
            override fun getResponseCode()=200
            override fun getContentLength()=-1
            override fun getInputStream()=source
        }
        assertTrue(runCatching { CameraSafetyRemote.download { connection } }.isFailure)
        assertTrue("Read $consumed bytes before enforcing the 2 MB limit",consumed<=2_000_001)
        assertTrue(disconnected)
    }
}
