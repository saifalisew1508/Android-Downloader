package com.saif.downloader

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import android.os.SystemClock
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()

    private fun shot(name:String){
        compose.waitForIdle()
        SystemClock.sleep(700)
        val bitmap=instrumentation.uiAutomation.takeScreenshot()?:error("Screenshot failed")
        val folder=File(instrumentation.targetContext.filesDir,"screenshots").apply{mkdirs()}
        val temp=File(folder,"$name.tmp")
        temp.outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        bitmap.recycle()
        check(temp.renameTo(File(folder,"$name.png")))
        android.util.Log.i("DownloaderScreenshots","Captured $name")
    }
    private fun tap(text:String){
        compose.onAllNodesWithText(text,substring=false).onFirst().performClick()
        compose.waitForIdle()
    }
    private fun webView(root:android.view.View):android.webkit.WebView? {
        if(root is android.webkit.WebView)return root
        if(root is android.view.ViewGroup)for(i in 0 until root.childCount){webView(root.getChildAt(i))?.let{return it}}
        return null
    }
    private fun js(expression:String):String? {
        val answer=java.util.concurrent.atomic.AtomicReference<String?>()
        val done=java.util.concurrent.CountDownLatch(1)
        compose.runOnUiThread {
            val view=webView(compose.activity.window.decorView)
            if(view==null)done.countDown()
            else view.evaluateJavascript(expression){answer.set(it);done.countDown()}
        }
        check(done.await(5,java.util.concurrent.TimeUnit.SECONDS)){"WebView JS callback timed out"}
        return answer.get()
    }
    private fun waitForQuality(filename:String) {
        val deadline=SystemClock.elapsedRealtime()+20000
        while(SystemClock.elapsedRealtime()<deadline){
            if(js("(()=>{const v=document.querySelector('video');return !!v&&v.readyState>=1&&v.currentSrc.endsWith('$filename')})()")=="true"){
                SystemClock.sleep(2000)
                return
            }
            SystemClock.sleep(500)
        }
        error("Local test video did not load: $filename")
    }
    @androidx.test.filters.SdkSuppress(minSdkVersion = 33)
    @Test fun captureGlass(){
        // Fail on an invalid Android shader even if the app gracefully falls back.
        android.graphics.RuntimeShader(LIQUID_LENS)
        compose.onNodeWithContentDescription("Browser menu").performClick()
        tap("Settings")
        shot("00-settings")
        tap("Customize")
        tap("Background")
        compose.onNodeWithText("Choose photo or video").performScrollTo().assertExists()
        listOf("Blue Flame.mp4","Electric Jellyfish.mp4","Pearl Jellyfish.mp4","Prism Flow.mp4").forEach{
            compose.onAllNodesWithText(it,substring=true).onFirst().performScrollTo().assertExists()
        }
        compose.onAllNodesWithText("Electric Jellyfish.mp4",substring=true).onFirst().performClick()
        SystemClock.sleep(1700)
        shot("00-background")
        compose.onNodeWithContentDescription("Back").performClick()
        tap("Customize")
        compose.onNodeWithText("Dark").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        shot("01-settings-dark")
        tap("Customize")
        compose.onNodeWithText("Clear glass").performScrollTo().performClick()
        shot("02-clear-glass")
        compose.onNodeWithContentDescription("Back").performClick()
        shot("03-settings-clear")
        compose.onNodeWithText("Security and privacy").performScrollTo().performClick()
        shot("03-security")
        tap("Secure DNS")
        compose.onNodeWithText("Selected provider only",substring=true).performScrollTo().performClick()
        shot("03-dns")
        val providerStatus=runCatching{checkResolver(secureResolvers.getValue("Cloudflare (1.1.1.1)"))}.exceptionOrNull()
        android.util.Log.i("DownloaderScreenshots","Resolver test: "+(providerStatus?.javaClass?.simpleName?:"valid DNS answer received"))
        tap("Apply")
        compose.runOnUiThread{
            check(AppSettings(compose.activity).dnsLevel()=="Max")
            val engine=GeckoHost.get(compose.activity).settings
            check(engine.getTrustedRecusiveResolverMode()==org.mozilla.geckoview.GeckoRuntimeSettings.TRR_MODE_ONLY)
            check(engine.getTrustedRecursiveResolverUri()==secureResolvers.getValue("Cloudflare (1.1.1.1)"))
            check(engine.getFingerprintingProtection()==true)
        }
        tap("Ad blocker")
        compose.onNodeWithText("Block website ads").assertExists()
        shot("03-adblock")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onAllNodesWithText("Site settings").onFirst().performScrollTo().performClick()
        listOf("Location","Camera","Microphone").forEach{compose.onNodeWithText(it).assertExists()}
        shot("03-permissions")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        shot("04-home")
        compose.onNodeWithContentDescription("Browser menu").performClick()
        listOf("VPN/DNS","Extensions","Ad Blocker","Night mode").forEach{
            compose.onNodeWithText(it).assertExists().assertHasClickAction()
        }
        shot("05-menu")
        tap("VPN/DNS")
        compose.onNodeWithText("Browser DNS").assertExists()
        compose.onNodeWithText("Configure Secure DNS").performScrollTo().performClick()
        tap("Cancel")
        compose.onNodeWithText("Android VPN settings").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        verifyBlocker(compose.activity){action->compose.runOnUiThread{action()}}
    }

    @Test fun captureActualApp(){
        compose.onNodeWithContentDescription("Browser menu").performClick()
        tap("Settings")
        shot("01-settings")
        tap("Customize")
        compose.onNodeWithText("Liquid Glass").assertExists()
        tap("Dark")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        shot("02-gecko-home")
        compose.onNodeWithContentDescription("Browser menu").performClick()
        shot("03-browser-menu")
        tap("Extensions")
        compose.onNodeWithText("Velox Extensions").assertExists()
        compose.waitUntil(10000){compose.onAllNodesWithText("Velox Picks").fetchSemanticsNodes().any{!it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)}}
        tap("Velox Picks")
        compose.waitUntil(15000){compose.onAllNodesWithText("uBlock Origin").fetchSemanticsNodes().isNotEmpty()}
        shot("03b-velox-extensions")
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.onNodeWithContentDescription("Browser menu").performClick()
        tap("More")
        tap("Secure DNS")
        shot("04-secure-dns")
        tap("Cancel")
        compose.onNodeWithContentDescription("Browser menu").performClick()
        tap("More")
        tap("Private tab")
        compose.onNodeWithText("Private browsing").assertExists()
        compose.onNodeWithContentDescription("Browser menu").performClick()
        tap("More")
        tap("New tab")
        openFixture("player.html")
        compose.waitUntil(40000){compose.onAllNodesWithContentDescription("Find media").fetchSemanticsNodes().isNotEmpty()}
        // Gecko reports the URL before the poster reaches the Android compositor.
        // Wait for the fixture's color bars so we never capture an empty keyboard frame.
        val posterDeadline=SystemClock.elapsedRealtime()+15000
        while(true){
            val frame=checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            val ready=try{
                val y=frame.height/3
                (0 until frame.width step 8).count{x->
                    val pixel=frame.getPixel(x,y)
                    val rgb=listOf(android.graphics.Color.red(pixel),android.graphics.Color.green(pixel),android.graphics.Color.blue(pixel))
                    rgb.max()-rgb.min()>110
                }>frame.width/32
            }finally{frame.recycle()}
            if(ready)break
            check(SystemClock.elapsedRealtime()<posterDeadline){"Fixture poster was not rendered"}
            SystemClock.sleep(350)
        }
        shot("05-gecko-webpage")
        compose.onNodeWithContentDescription("Find media").performClick()
        compose.waitUntil(30000){compose.onAllNodesWithText("Download video",substring=true).fetchSemanticsNodes().isNotEmpty()}
        shot("06-gecko-media")
        val context=instrumentation.targetContext
        val engine=DownloadEngine(context)
        val before=engine.list().map{it.id}.toSet()
        compose.onNodeWithText("Download video",substring=true).performScrollTo().performClick()
        val deadline=SystemClock.elapsedRealtime()+45000
        while(SystemClock.elapsedRealtime()<deadline){
            val entry=engine.list().firstOrNull{it.id !in before}
            if(entry!=null){
                check(!entry.failed){entry.label}
                if(entry.complete){
                    check(entry.url.isEmpty()){"Player URL must not be persisted"}
                    val uri=checkNotNull(engine.localUri(entry.id))
                    checkNotNull(context.contentResolver.openInputStream(uri)).use{source->
                        File(context.filesDir,"verified-output.mp4").outputStream().use{out->source.copyTo(out)}
                    }
                    return
                }
            }
            SystemClock.sleep(300)
        }
        error("File transfer timed out")
    }

    @Test fun resumeHls(){
        val context=instrumentation.targetContext
        val engine=DownloadEngine(context)
        val id=engine.enqueueStream("http://127.0.0.1:8765/movie.m3u8","HLS fixture")
        fun waitFor(predicate:(Transfer)->Boolean):Transfer {
            val deadline=SystemClock.elapsedRealtime()+35000
            while(SystemClock.elapsedRealtime()<deadline){
                val entry=engine.list().first{it.id==id}
                check(!entry.failed){entry.label}
                if(predicate(entry))return entry
                SystemClock.sleep(80)
            }
            error("HLS timed out: "+engine.list().first{it.id==id}.label)
        }
        waitFor{it.status==android.app.DownloadManager.STATUS_RUNNING}
        engine.pauseStream(id)
        check(waitFor{it.pausedStream}.bytes>0)
        engine.resumeStream(id)
        waitFor{it.complete}
        checkNotNull(context.contentResolver.openInputStream(checkNotNull(engine.localUri(id)))).use{source->
            File(context.filesDir,"verified-stream.ts").outputStream().use{out->source.copyTo(out)}
        }
    }

    private fun openFixture(page:String="index.html"){
        compose.onNode(hasSetTextAction()).performTextReplacement("http://127.0.0.1:8765/$page")
        tap("Go")
        compose.waitUntil(40000){compose.onAllNodesWithContentDescription("Find media").fetchSemanticsNodes().isNotEmpty()}
    }

    @Test fun retainsBothObservedQualities(){
        compose.onNodeWithContentDescription("Browser menu").performClick()
        if(compose.onAllNodesWithText("More").fetchSemanticsNodes().isNotEmpty())tap("More")
        if(compose.onAllNodesWithText("Legacy browser").fetchSemanticsNodes().isNotEmpty())tap("Legacy browser")
        else instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        openFixture()
        waitForQuality("sample.mp4")
        android.util.Log.i("DownloaderScreenshots","First source loaded")
        // Force the initial player observation before changing quality.
        compose.onNodeWithContentDescription("Find media").performClick()
        compose.waitUntil(30000){compose.onAllNodesWithText("1 verified media sources").fetchSemanticsNodes().isNotEmpty()}
        compose.onAllNodesWithText("Player source").onFirst().assertExists()
        instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(10000){compose.onAllNodesWithText("1 verified media sources").fetchSemanticsNodes().isEmpty()}
        check(js("(()=>{const v=document.querySelector('video');v.src='/sample720.mp4';v.load();return true})()")=="true")
        waitForQuality("sample720.mp4")
        android.util.Log.i("DownloaderScreenshots","Second source loaded")
        compose.onNodeWithContentDescription("Find media").performClick()
        compose.waitUntil(30000){compose.onAllNodesWithText("2 verified media sources").fetchSemanticsNodes().isNotEmpty()}
        compose.onAllNodesWithText("Preview media").onFirst().assertExists()
    }
}
