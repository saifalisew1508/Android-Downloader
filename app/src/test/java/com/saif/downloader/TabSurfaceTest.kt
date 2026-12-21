package com.saif.downloader

import org.junit.Assert.assertEquals
import org.junit.Test

class TabSurfaceTest {
    @Test fun redirectNeverShowsStartPage(){
        var state=TabSurface.initial("https://first.example",false)
        for(url in listOf(null,"","about:blank","https://next.example","about:blank","https://final.example")){
            state=state.location(url)
            assertEquals(TabSurface.WEB,state)
        }
    }
    @Test fun newWindowsAndDeliberateHomeAreDifferent(){
        assertEquals(TabSurface.WEB,TabSurface.initial("",true).location("about:blank"))
        assertEquals(TabSurface.HOME,TabSurface.initial("",false).location(null))
        assertEquals(TabSurface.HOME,TabSurface.HOME.location("about:blank"))
        assertEquals(TabSurface.WEB,TabSurface.HOME.location("https://example.org"))
    }
}
