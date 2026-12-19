package com.saif.downloader

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class MediaHttpTest {
    private fun withServer(handler:(com.sun.net.httpserver.HttpExchange)->Unit, test:(String)->Unit){
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.createContext("/media.mp4"){ exchange->try{handler(exchange)}finally{exchange.close()} }
        server.start()
        try{test("http://127.0.0.1:${server.address.port}/media.mp4")}finally{server.stop(0)}
    }

    @Test fun forbiddenIsNotRetriedAndClearsStaleVerification(){
        val calls=AtomicInteger()
        withServer({e->calls.incrementAndGet();e.sendResponseHeaders(403,-1)}){url->
            val result=MediaProbe.enrich(MediaLinkResult(url,"Video",verified=true,bytes=200,finalUrl=url))
            assertFalse(result.verified)
            assertNull(result.bytes)
            assertNull(result.finalUrl)
            assertTrue(result.failure.orEmpty().startsWith("HTTP 403"))
            assertEquals(1,calls.get())
        }
    }

    @Test fun publicRangeRejectionUsesOrdinaryGet(){
        val calls=AtomicInteger()
        val bytes=byteArrayOf(0,0,0,16,102,116,121,112,105,115,111,109,0,0,0,0)
        withServer({e->
            calls.incrementAndGet()
            if(e.requestHeaders.getFirst("Range")!=null)e.sendResponseHeaders(416,-1)
            else{
                e.responseHeaders.add("Content-Type","video/mp4")
                e.sendResponseHeaders(200,bytes.size.toLong())
                e.responseBody.write(bytes)
            }
        }){url->
            val result=MediaProbe.enrich(MediaLinkResult(url,"Video",playback=true))
            assertTrue(result.failure,result.verified)
            assertEquals(16L,result.bytes?:-1L)
            assertEquals(2,calls.get())
        }
    }
    @Test fun unauthorizedAndRateLimitedMessagesAreDistinct(){
        assertTrue(mediaHttpFailure(401).contains("Authentication"))
        assertTrue(mediaHttpFailure(429).contains("rate limit"))
        assertTrue(mediaHttpFailure(503).contains("server error"))
    }
}
