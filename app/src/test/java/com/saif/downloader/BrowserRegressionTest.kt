package com.saif.downloader

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.*
import org.junit.Test

class BrowserRegressionTest {
    @Test fun compatibilityOnlyChangesTextSearch(){
        val search=EditorInfo.IME_ACTION_SEARCH
        val text=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        val flags=searchInputFlags(text,search or EditorInfo.IME_FLAG_NO_FULLSCREEN,true)
        assertEquals(0,flags and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertTrue((flags and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)!=0)
        assertEquals(text,searchInputFlags(text,search,false))
        assertEquals(text,searchInputFlags(text,EditorInfo.IME_ACTION_GO,true))
        for(input in listOf(InputType.TYPE_CLASS_NUMBER, text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            text or InputType.TYPE_TEXT_VARIATION_PASSWORD,text or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)){
            assertEquals(input,searchInputFlags(input,search,true))
        }
    }

    @Test fun onlyFullResponsesMayFinish(){
        assertEquals(5000000000L,fullFileRange("bytes 0-4999999999/5000000000"))
        listOf(null,"bytes 1-99/100","bytes 0-8/10","bytes 0-9/*","bytes 0-9/0").forEach{assertNull(fullFileRange(it))}
    }

    @Test fun playlistCommentsAndQueryReferences(){
        val base="https://test.invalid/a/list.m3u8"
        val master=parseHls("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=700000\n\n# note\n?quality=720",base)!!
        assertEquals(base+"?quality=720",master.variants.single().url)
        assertNull(parseHls("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=700000\n",base))
    }

    @Test(expected=IllegalArgumentException::class) fun incompletePlaylist(){
        parseClearVodHls("#EXTM3U\n#EXTINF:5,\n1.ts\n#EXTINF:5,\n#EXT-X-ENDLIST","https://test.invalid/v.m3u8")
    }
}
