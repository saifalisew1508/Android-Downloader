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
        File(folder,"$name.png").outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        bitmap.recycle()
    }
    private fun tap(text:String){
        compose.onAllNodesWithText(text,substring=false).onFirst().performClick()
        compose.waitForIdle()
    }
    @Test fun captureActualApp(){
        compose.onNodeWithContentDescription("Browser menu").performClick()
        tap("Settings")
        tap("Light")
        tap("Browser")
        shot("01-browser-light")
        tap("Downloads")
        shot("02-downloads")
        tap("Files")
        shot("03-files")
        tap("Settings")
        shot("04-settings-light")
        tap("Dark")
        tap("Browser")
        shot("05-browser-dark")
        compose.onNode(hasSetTextAction()).performTextReplacement("http://127.0.0.1:8765/index.html")
        tap("Go")
        compose.waitUntil(15000){compose.onAllNodesWithContentDescription("Find media").fetchSemanticsNodes().isNotEmpty()}
        // Allow the local fixture's HTML and video metadata to initialize.
        SystemClock.sleep(3500)
        compose.onNodeWithContentDescription("Find media").performClick()
        compose.waitUntil(20000){compose.onAllNodesWithText("Preview media").fetchSemanticsNodes().isNotEmpty()}
        SystemClock.sleep(2000)
        shot("06-media-results")
    }
}
