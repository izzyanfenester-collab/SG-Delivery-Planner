package com.izzyan.sgdeliveryplanner

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test

class BoundedInputTest {
    @Test fun acceptsEmptyAndExactByteLimits() {
        assertEquals("",ByteArrayInputStream(byteArrayOf()).readBoundedUtf8(0,"JSON"))
        assertEquals("hello",ByteArrayInputStream("hello".toByteArray()).readBoundedUtf8(5,"JSON"))
        assertEquals("树",ByteArrayInputStream("树".toByteArray()).readBoundedUtf8(3,"JSON"))
    }
    @Test fun limitsUtf8BytesRatherThanCharacters() {
        assertThrows(IOException::class.java) {
            ByteArrayInputStream("树".toByteArray()).readBoundedUtf8(2,"JSON")
        }
        assertThrows(IOException::class.java) {
            ByteArrayInputStream(byteArrayOf(1)).readBoundedUtf8(0,"JSON")
        }
    }
    @Test fun stopsAnUnboundedStreamAfterOneOverflowByte() {
        var consumed=0
        val input=object:InputStream() {
            override fun read():Int {consumed++;return 'x'.code}
            override fun read(b:ByteArray,off:Int,len:Int):Int {
                b.fill('x'.code.toByte(),off,off+len);consumed+=len;return len
            }
        }
        assertThrows(IOException::class.java) { input.readBoundedUtf8(40000,"Metadata") }
        assertEquals(40001,consumed)
    }
    @Test fun doesNotSpinWhenAStreamReturnsZero() {
        var one=false
        val input=object:InputStream() {
            override fun read(b:ByteArray,off:Int,len:Int)=if(one)-1 else 0
            override fun read():Int = if(one)-1 else 'x'.code.also {one=true}
        }
        assertEquals("x",input.readBoundedUtf8(1,"Metadata"))
    }
}
