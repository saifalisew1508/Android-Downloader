package com.saif.downloader

// Home is an explicit browser destination. An empty Gecko location can also
// be an intermediate document in a redirect or a script-created window.
internal enum class TabSurface {
    HOME, WEB;

    fun location(url:String?):TabSurface =
        if(url.isNullOrBlank() || url.equals("about:blank",true)) this else WEB

    companion object {
        fun initial(url:String,fromWindow:Boolean) =
            if(fromWindow || url.isNotBlank()) WEB else HOME
    }
}
