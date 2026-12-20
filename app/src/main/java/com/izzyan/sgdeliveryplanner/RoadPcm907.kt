package com.izzyan.sgdeliveryplanner

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Only the missing street name is synthesized. Nothing here plays sound or
 * changes the direction recordings, their playback speed or the camera pack. */
internal object RoadPcm907 {
    private fun buffer(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private const val RATE = PandaWav.SAMPLE_RATE
    private const val LIMIT = 12

    /** Decode local engine RIFF output into mono PCM at the Panda pack rate.
     * Ignore ancillary chunks. Reject incomplete data instead of playing noise. */
    fun decode(wave: ByteArray): ByteArray {
        require(wave.size in 44..5_000_000)
        val input=buffer(wave)
        fun id(offset:Int)=String(wave,offset,4,Charsets.US_ASCII)
        require(id(0)=="RIFF" && id(8)=="WAVE")
        var pos=12
        var format=0
        var rate=0
        var channels=0
        var bits=0
        while (pos+8<=wave.size) {
            val chunk=id(pos)
            val size=input.getInt(pos+4)
            pos+=8
            require(size in 0..(wave.size-pos))
            if (chunk=="fmt ") {
                require(size>=16)
                format=input.getShort(pos).toInt()
                channels=input.getShort(pos+2).toInt()
                rate=input.getInt(pos+4)
                bits=input.getShort(pos+14).toInt()
            }
            if (chunk=="data") {
                require(rate in 8000..48000 && channels in 1..2)
                require((format==1 && bits in listOf(8,16)) || (format==3 && bits==32))
                val frame=channels*bits/8
                val count=size/frame
                require(size%frame==0 && count in rate/20..rate*LIMIT)
                val samples=IntArray(count) { i ->
                    var sum=0
                    repeat(channels) { channel ->
                        val index=pos+i*frame+channel*bits/8
                        sum+=when(bits) {
                            8 -> ((input.get(index).toInt() and 255)-128)*256
                            16 -> input.getShort(index).toInt()
                            else -> (input.getFloat(index).coerceIn(-1f,1f)*32767).roundToInt()
                        }
                    }
                    sum/channels
                }
                val output=ByteArray((count.toLong()*RATE/rate).toInt()*2)
                val pcm=buffer(output)
                repeat(output.size/2) { i ->
                    val offset=i.toDouble()*rate/RATE
                    val lo=offset.toInt().coerceAtMost(count-1)
                    val hi=(lo+1).coerceAtMost(count-1)
                    pcm.putShort((samples[lo]+(samples[hi]-samples[lo])*(offset-lo)).roundToInt().toShort())
                }
                require(samples.any { abs(it)>128 })
                return output
            }
            pos+=size+(size and 1)
        }
        error("No road PCM")
    }

    private fun trim(input: ByteArray): ByteArray {
        val data=buffer(input).asShortBuffer()
        val pad=RATE*15/1000
        val lo=(0 until data.limit()).firstOrNull { abs(data[it].toInt())>112 } ?: return input
        val hi=(data.limit()-1 downTo lo).first { abs(data[it].toInt())>112 }
        return input.copyOfRange(maxOf(0,lo-pad)*2,minOf(data.limit(),hi+pad+1)*2)
    }

    private fun level(pcm:ByteArray):Pair<Double,Int> {
        val b=buffer(pcm).asShortBuffer()
        var peak=1
        var squares=0.0
        var voiced=0
        while (b.hasRemaining()) {
            val value=abs(b.get().toInt())
            if(value>256) {
                peak=maxOf(peak,value)
                squares+=value.toDouble()*value
                voiced++
            }
        }
        return sqrt(squares/maxOf(1,voiced)) to peak
    }

    /** Keep a single WAV, focus owner, priority, playback clock and cancellation
     * token. A missing name never leaves a dangling 'onto' or blocks the turn. */
    fun attach(direction: List<ByteArray>, road: RoadTarget907?, load: (String)->ByteArray,
               ready: (String)->ByteArray?):List<ByteArray> {
        if (road==null) return direction
        val clip=PandaVoiceMapper.recordedName(road)
        val name=if (clip!=null) load(clip) else ready(road.speech) ?: return direction
        val action=trim(direction.last())
        val joiner=trim(load(road.connector))
        val value=trim(name)
        if(clip==null) {
            val (rms,peak)=level(value)
            val gain=minOf((level(action).first/maxOf(rms,1.0)).coerceIn(0.35,3.0),31500.0/peak)
            val pcm=buffer(value).asShortBuffer()
            val fade=RATE/200
            for (i in 0 until pcm.limit()) {
                val weight=minOf(i,pcm.limit()-i-1,fade).toDouble()/fade
                pcm.put(i,(pcm[i]*weight*gain).roundToInt().toShort())
            }
        }
        return direction.dropLast(1)+listOf(action,joiner,value)
    }
}
