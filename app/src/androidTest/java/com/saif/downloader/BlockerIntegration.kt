package com.saif.downloader

import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.mozilla.geckoview.GeckoSession

// Two loopback names make a cross-origin subresource. Check actual HTTP requests,
// not just the state of the switch. No ad network is contacted.
internal fun verifyBlocker(activity:MainActivity,ui:(()->Unit)->Unit){
    val prefs=AppSettings(activity)
    val original=prefs.values("ad_custom")
    val count=AtomicInteger()
    ServerSocket(0,20,InetAddress.getByName("127.0.0.1")).use{server->
        val port=server.localPort
        kotlin.concurrent.thread(isDaemon=true){
            while(!server.isClosed){
                val socket=runCatching{server.accept()}.getOrNull()?:break
                kotlin.concurrent.thread(isDaemon=true){
                    runCatching{socket.use{
                        it.soTimeout=5000
                        val reader=it.getInputStream().bufferedReader()
                        val line=reader.readLine()?:return@use
                        while(!reader.readLine().isNullOrEmpty()){}
                        val script=line.contains("/banner.js")
                        val data=if(script){
                            count.incrementAndGet()
                            "document.title='loaded'"
                        }else """<script src="http://127.0.0.1:$port/banner.js" onerror="document.title='blocked'"></script>"""
                        val mime=if(script)"application/javascript" else "text/html"
                        it.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: $mime\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: ${data.length}\r\n\r\n"+data).toByteArray())
                    }}
                }
            }
        }
        try{
            for(block in listOf(false,true)){
                prefs.save("ad_custom",if(block)listOf("127.0.0.1") else emptyList())
                val done=CountDownLatch(1)
                lateinit var session:GeckoSession
                var result=""
                ui{
                    session=GeckoSession()
                    session.contentDelegate=object:GeckoSession.ContentDelegate{
                        override fun onTitleChange(session:GeckoSession,title:String?){
                            if(title=="loaded"||title=="blocked"){result=title;done.countDown()}
                        }
                    }
                    session.open(GeckoHost.get(activity))
                    session.loadUri("http://localhost:$port/?block=$block")
                }
                try{
                    check(done.await(18,TimeUnit.SECONDS)){"Loopback test timed out, block=$block"}
                    check(result==(if(block)"blocked" else "loaded")&&count.get()==1){"block=$block page=$result requests=${count.get()}"}
                }finally{ui{session.close()}}
            }
        }finally{prefs.save("ad_custom",original)}
    }
}
