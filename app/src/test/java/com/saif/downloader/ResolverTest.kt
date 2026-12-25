package com.saif.downloader

import org.junit.Assert.*
import org.junit.Test

class ResolverTest {
    @Test fun validateProviders(){
        for(url in secureResolvers.values)assertEquals(url,resolverUrl(url+"{?dns}"))
        for(url in listOf("http://dns.google","https://u@host/","https://bad port/","https://host:99999","https://host/#id",""))
            assertTrue(runCatching{resolverUrl(url)}.isFailure)
    }
    @Test fun validateWireAnswer(){
        val reply=resolverQuestion+byteArrayOf(-64,12,0,1,0,1,0,0,0,60,0,4,93,-72,-40,34)
        reply[2]=0x81.toByte();reply[3]=0x80.toByte();reply[7]=1
        assertTrue(validAnswer(reply))
        for(i in reply.indices)assertFalse(validAnswer(reply.copyOf(i)))
        for(index in listOf(0,2,3,13,32,34,40)){
            assertFalse(validAnswer(reply.clone().also{it[index]=3}))
        }
        assertFalse(validAnswer("<html>error</html>".toByteArray()))
    }
}
