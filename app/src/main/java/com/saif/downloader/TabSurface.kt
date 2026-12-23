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

// An opener is a live tab identity, never an index or a URL to reload.
internal enum class BackTarget { HISTORY, OPENER, HOME }
internal fun backTarget(history:Boolean, opener:String?, privateMode:Boolean, live:List<Pair<String,Boolean>>):BackTarget =
    when {
        history -> BackTarget.HISTORY
        opener!=null && live.any{it.first==opener && it.second==privateMode} -> BackTarget.OPENER
        else -> BackTarget.HOME
    }
