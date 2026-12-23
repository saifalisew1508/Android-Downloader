package com.saif.downloader

// Blur and displacement are independent of how much tint remains.
internal fun glassFill(transparency:Float, opacity:Float):Float =
    (1f-transparency.coerceIn(0f,100f)/100f)*opacity.coerceIn(0f,1f)
