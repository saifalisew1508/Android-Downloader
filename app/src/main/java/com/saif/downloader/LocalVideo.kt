package com.saif.downloader

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.arthenica.ffmpegkit.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File

private val processing=Mutex()
private val writes=CoroutineScope(SupervisorJob()+Dispatchers.IO)
private fun localInput(context:Context,uri:Uri):String{
    require(uri.scheme=="content")
    return FFmpegKitConfig.getSafParameterForRead(context,uri)
}
private fun localOnly()=arrayOf("-protocol_whitelist","saf","-format_whitelist","mov,matroska,webm,mpegts,avi,flv,ogg,asf,mpeg,mpegvideo,3gp,m4a,mp4,mj2")
private fun probe(context:Context,uri:Uri,row:VideoLibrary.Video):Boolean{
    val session=FFprobeKit.executeWithArguments(arrayOf("-v","error",*localOnly(),
        "-select_streams","v:0","-show_entries","stream=codec_name,width,height,avg_frame_rate,duration:format=duration,bit_rate",
        "-of","json",localInput(context,uri)))
    if(!ReturnCode.isSuccess(session.returnCode))return false
    val json=JSONObject(session.output)
    val video=json.optJSONArray("streams")?.optJSONObject(0)?:return false
    val format=json.optJSONObject("format")
    val duration=format?.optDouble("duration")?.takeIf{it.isFinite()}?:video.optDouble("duration",0.0)
    row.durationMs=(duration*1000).toLong().coerceAtLeast(0)
    val rate=video.optString("avg_frame_rate").split("/")
    val fps=(rate.firstOrNull()?.toDoubleOrNull()?:0.0)/(rate.getOrNull(1)?.toDoubleOrNull()?:1.0)
    val w=video.optInt("width");val h=video.optInt("height")
    val bits=format?.optLong("bit_rate")?:0
    row.details=listOfNotNull(if(w>0&&h>0)"$w × $h" else null,video.optString("codec_name").uppercase().takeIf{it.isNotBlank()},
        if(fps in 1.0..1000.0)"%.1f fps".format(fps) else null,if(bits>0)"${bits/1000} kbps" else null).joinToString(" · ")
    return row.details.isNotBlank()
}

internal fun coverFile(context:Context,id:Long)=File(context.cacheDir,"cover-$id.jpg")

private suspend fun index(context:Context,entry:Transfer,uri:Uri):VideoLibrary.Video=processing.withLock{
    val db=VideoLibrary.get(context)
    val cache=db.read(entry.id)?.takeIf{it.size==entry.bytes&&it.filename==entry.name}
    val file=coverFile(context,entry.id)
    if(cache!=null&&file.length()>0)return@withLock cache
    val row=cache?:VideoLibrary.Video().apply{id=entry.id;size=entry.bytes;filename=entry.name}
    if(cache==null){file.delete();runCatching{probe(context,uri,row)}}
    val retriever=MediaMetadataRetriever()
    try{
        retriever.setDataSource(context,uri)
        fun read(key:Int)=retriever.extractMetadata(key)?.toLongOrNull()?:0L
        if(row.durationMs<=0)row.durationMs=read(MediaMetadataRetriever.METADATA_KEY_DURATION)
        if(row.details.isNullOrBlank()){
            val w=read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h=read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            if(w>0&&h>0)row.details="$w × $h"
        }
        val time=minOf(5_000_000L,row.durationMs*100)
        val frame=retriever.getScaledFrameAtTime(time,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,360,240)
        if(frame!=null)try{file.outputStream().use{frame.compress(Bitmap.CompressFormat.JPEG,83,it)}}finally{frame.recycle()}
    }catch(_:Exception){}finally{runCatching{retriever.release()}}
    currentCoroutineContext().ensureActive()
    if(cache==null)db.save(row)
    row
}

internal suspend fun remuxLocal(context:Context,uri:Uri,file:File):Boolean=withContext(Dispatchers.IO){
    processing.withLock{
        currentCoroutineContext().ensureActive()
        val success=runCatching{
            val session=FFmpegKit.executeWithArguments(arrayOf("-v","error","-nostdin","-y",*localOnly(),"-i",localInput(context,uri),
                "-map","0:v:0","-map","0:a:0?","-c","copy","-movflags","+faststart","-f","mp4",file.absolutePath))
            ReturnCode.isSuccess(session.returnCode)&&file.length()>0
        }.getOrDefault(false)
        if(!success)file.delete()
        success
    }
}

@Composable
internal fun LocalVideo(entry:Transfer,engine:DownloadEngine){
    val context=LocalContext.current.applicationContext
    var uri by remember(entry.id){mutableStateOf<Uri?>(null)}
    var row by remember(entry.id){mutableStateOf<VideoLibrary.Video?>(null)}
    var playing by remember(entry.id){mutableStateOf(false)}
    var position by remember(entry.id){mutableLongStateOf(0L)}
    LaunchedEffect(entry.id,entry.bytes,entry.name){
        val local=withContext(Dispatchers.IO){runCatching{engine.localUri(entry.id)}.getOrNull()}?:return@LaunchedEffect
        uri=local
        val info=withContext(Dispatchers.IO){runCatching{index(context,entry,local)}.getOrNull()}
        row=info;position=info?.positionMs?:0L
    }
    Box(Modifier.size(80.dp,54.dp).clip(RoundedCornerShape(9.dp))
        .background(MaterialTheme.colorScheme.secondaryContainer)
        .clickable(enabled=uri!=null,onClickLabel="Play in Velox"){playing=true},contentAlignment=Alignment.Center){
        Text("▶")
        if(row!=null&&coverFile(context,entry.id).exists())
            coil.compose.AsyncImage(coverFile(context,entry.id),"Video preview",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
        val duration=row?.durationMs?:0L
        if(duration>0) Text(formatDuration(duration/1000.0),Modifier.align(Alignment.BottomEnd).padding(3.dp)
            .background(Color.Black.copy(alpha=.76f),RoundedCornerShape(4.dp)).padding(horizontal=4.dp),
            color=Color.White,style=MaterialTheme.typography.labelSmall,maxLines=1)
    }
    if(playing)uri?.let{local->
        Dialog(onDismissRequest={playing=false},properties=DialogProperties(usePlatformDefaultWidth=false)){
            val owner=LocalLifecycleOwner.current
            var error by remember{mutableStateOf(false)}
            val player=remember(local){ExoPlayer.Builder(context).build().apply{
                setMediaItem(MediaItem.fromUri(local),position);playWhenReady=true
            }}
            DisposableEffect(player,owner){
                fun save(){
                    val now=player.currentPosition
                    val value=if(player.playbackState==Player.STATE_ENDED||now<1500||(player.duration>0&&now+2000>=player.duration))0L else now
                    position=value
                    writes.launch{VideoLibrary.get(context).position(entry.id,value)}
                }
                val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_STOP){player.pause();save()}}
                owner.lifecycle.addObserver(observer)
                player.addListener(object:Player.Listener{override fun onPlayerError(e:PlaybackException){error=true}})
                player.prepare()
                onDispose{save();owner.lifecycle.removeObserver(observer);player.release()}
            }
            Surface(Modifier.fillMaxWidth()){
                Column{
                    AndroidView(factory={ctx->PlayerView(ctx).also{it.player=player}},modifier=Modifier.fillMaxWidth().fillMaxHeight(.65f))
                    if(error)Text("Playback unavailable. Try Open with another player.")
                    TextButton(onClick={playing=false}){Text("Close player")}
                }
            }
        }
    }
}
