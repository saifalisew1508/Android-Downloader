package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class TransferRecoveryTest {
    @Test fun rangeMustMatchTheSavedFile(){
        fun verify(code:Int=206,header:String="bytes 10-99/100",tag:String="v1",length:Long=90)=
            remainingTotal(code,header,10,100,"v1",tag,length)
        assertEquals(100L,verify())
        assertNull(verify(200))
        assertNull(verify(header="bytes 0-99/100"))
        assertNull(verify(header="bytes 10-100/101"))
        assertNull(verify(header="bytes 10-40/100"))
        assertNull(verify(tag="v2"))
        assertNull(verify(length=89))
        assertNull(validator("W/\"weak\"",null))
    }
    @Test fun speedUsesElapsedTimeAndResets(){
        val meter=SpeedMeter()
        assertEquals(0L,meter.sample(1,100,0))
        assertEquals(1024L,meter.sample(1,2148,2000))
        assertEquals(0L,meter.sample(2,1000,2000))
        assertEquals(0L,meter.sample(1,2148,3000))
        meter.retain(emptySet())
        assertEquals(0L,meter.sample(1,9000,4000))
    }
}
