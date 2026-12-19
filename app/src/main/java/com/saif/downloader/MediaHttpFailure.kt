package com.saif.downloader

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

internal fun mediaHttpFailure(code:Int):String=when(code){
    400->"HTTP 400 — Invalid media request"
    401->"HTTP 401 — Authentication required"
    403->"HTTP 403 — Server refused direct media access"
    404,410->"HTTP $code — Media no longer available"
    416->"HTTP 416 — Requested byte range unavailable"
    429->"HTTP 429 — Server rate limit; wait before retrying"
    in 500..599->"HTTP $code — Media server error; try again later"
    else->"HTTP $code — Media request unsuccessful"
}
internal class MediaHttpException(val code:Int):java.io.IOException(mediaHttpFailure(code))
internal fun mediaConnectionFailure(e:Exception):String=when(e){
    is MediaHttpException->mediaHttpFailure(e.code)
    is SocketTimeoutException->"Connection timed out"
    is UnknownHostException->"Cannot resolve media host; check DNS and connection"
    is SSLException->"Secure connection failed"
    else->"Media request failed"
}
