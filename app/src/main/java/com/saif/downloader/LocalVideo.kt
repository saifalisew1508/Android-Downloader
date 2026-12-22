package com.saif.downloader

import android.content.Context
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalConfiguration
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
    val activity=LocalContext.current as? android.app.Activity
    if(playing)uri?.let{local->
        Dialog(onDismissRequest={playing=false},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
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
            DownloadPlayer(player,activity,entry.name,error){playing=false}
        }
    }
}

@Composable private fun DownloadPlayer(player:ExoPlayer,activity:android.app.Activity?,name:String,error:Boolean,close:()->Unit){
    val context=LocalContext.current
    val window=(LocalView.current.parent as? DialogWindowProvider)?.window
    val audio=remember{context.getSystemService(android.media.AudioManager::class.java)}
    val stream=android.media.AudioManager.STREAM_MUSIC
    val landscape=LocalConfiguration.current.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var full by remember{mutableStateOf(false)}
    var locked by remember{mutableStateOf(false)}
    var visible by remember{mutableStateOf(true)}
    var zoom by remember{mutableStateOf(false)}
    var speed by remember{mutableFloatStateOf(1f)}
    var now by remember{mutableLongStateOf(0)}
    var length by remember{mutableLongStateOf(0)}
    var running by remember{mutableStateOf(false)}
    var hint by remember{mutableStateOf("")}
    var scrubbing by remember{mutableStateOf(false)}
    var touched by remember{mutableIntStateOf(0)}
    fun seek(to:Long){if(length>0){now=to.coerceIn(0,length);player.seekTo(now)}}
    fun clock(ms:Long)="%02d:%02d".format(ms/60000,ms/1000%60)
    DisposableEffect(full,window){
        val old=activity?.requestedOrientation
        val bars=window?.let{androidx.core.view.WindowCompat.getInsetsController(it,it.decorView)}
        if(full){
            bars?.systemBarsBehavior=androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation=android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
        onDispose{if(full){
            bars?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            if(old!=null)activity?.requestedOrientation=old
        }}
    }
    LaunchedEffect(player){
        while(true){
            running=player.isPlaying
            length=player.duration.coerceAtLeast(0)
            if(!scrubbing)now=player.currentPosition.coerceAtLeast(0)
            delay(if(visible)250 else 700)
        }
    }
    LaunchedEffect(visible,running,touched,scrubbing,locked){
        if(visible&&running&&!scrubbing){delay(3500);visible=false}
    }
    LaunchedEffect(hint){if(hint.isNotEmpty()){delay(900);hint=""}}
    CompositionLocalProvider(LocalContentColor provides Color.White){
        Box(Modifier.fillMaxSize().background(Color.Black).then(if(full)Modifier else Modifier.systemBarsPadding())){
            AndroidView(factory={ctx->PlayerView(ctx).also{it.player=player;it.useController=false;it.keepScreenOn=true}},
                update={it.resizeMode=if(zoom)androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT},
                modifier=Modifier.fillMaxSize().then(if(full)Modifier else Modifier.padding(top=60.dp,bottom=132.dp)))
            Box(Modifier.matchParentSize().pointerInput(locked){
                detectTapGestures(onTap={visible=!visible},onDoubleTap={p->
                    if(!locked){val left=p.x<size.width/2f;seek(now+if(left)-5000L else 15000L);hint=if(left)"−5 s" else "+15 s"}
                })
            }.pointerInput(locked,window){
                if(locked)return@pointerInput
                var start=0L
                var left=false
                var volume=0
                var bright=.5f
                var dx=0f;var dy=0f;var axis=0
                detectDragGestures(onDragStart={p->
                    start=now;left=p.x<size.width/2f;volume=audio.getStreamVolume(stream)
                    bright=window?.attributes?.screenBrightness?.takeIf{it>=0}?: (android.provider.Settings.System.getInt(context.contentResolver,android.provider.Settings.System.SCREEN_BRIGHTNESS,128)/255f)
                    dx=0f;dy=0f;axis=0
                },onDragEnd={if(axis==1)seek(now);scrubbing=false},onDragCancel={scrubbing=false}){change,delta->
                    change.consume();dx+=delta.x;dy+=delta.y
                    if(axis==0)axis=if(kotlin.math.abs(dx)>kotlin.math.abs(dy))1 else 2
                    if(axis==1){
                        scrubbing=true;now=(start+(dx/size.width*120000).toLong()).coerceIn(0,length);hint=clock(now)
                    }else if(left){
                        val value=(bright-dy/size.height).coerceIn(.02f,1f)
                        window?.let{it.attributes=it.attributes.apply{screenBrightness=value}}
                        hint="Brightness "+(value*100).toInt()+"%"
                    }else{
                        val max=audio.getStreamMaxVolume(stream).coerceAtLeast(1)
                        val value=(volume-dy/size.height*max).toInt().coerceIn(0,max)
                        if(value!=audio.getStreamVolume(stream))runCatching{audio.setStreamVolume(stream,value,0)}
                        hint="Volume "+audio.getStreamVolume(stream)*100/max+"%"
                    }
                }
            })
            if(error||hint.isNotBlank())Text(if(error)"Playback unavailable" else hint,Modifier.align(Alignment.Center).lens(24,Color.Black).padding(14.dp))
            if(visible||!full){
                val panel=Color(0xff222436)
                if(!locked)Row(Modifier.align(Alignment.TopCenter).padding(6.dp).fillMaxWidth().lens(26,panel,.73f,5),verticalAlignment=Alignment.CenterVertically){
                    IconButton(onClick=close){Icon(Icons.Default.ArrowBack,"Close player")}
                    Text(name,Modifier.weight(1f),maxLines=1,overflow=TextOverflow.Ellipsis)
                    TextButton(onClick={speed=when(speed){1f->1.25f;1.25f->1.5f;1.5f->2f;2f->.5f;else->1f};player.setPlaybackSpeed(speed);touched++}){Text("$speed×",color=Color.White)}
                    if(full)IconButton(onClick={
                        activity?.requestedOrientation=if(landscape)android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                        touched++
                    }){Text("↻",style=MaterialTheme.typography.headlineMedium)}
                }
                Column(Modifier.align(Alignment.BottomCenter).padding(6.dp).lens(26,panel,.76f,5).padding(horizontal=6.dp)){
                    if(!locked)Row(verticalAlignment=Alignment.CenterVertically){
                        Text(clock(now),style=MaterialTheme.typography.labelSmall)
                        Slider(if(length>0)(now.toFloat()/length).coerceIn(0f,1f)else 0f,
                            {scrubbing=true;now=(it*length).toLong()},Modifier.weight(1f),enabled=length>0,
                            onValueChangeFinished={seek(now);scrubbing=false;touched++})
                        Text(clock(length),style=MaterialTheme.typography.labelSmall)
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically){
                        IconButton(onClick={locked=!locked;touched++}){Icon(Icons.Default.Lock,if(locked)"Unlock" else "Lock",tint=if(locked)Color.Cyan else Color.White)}
                        if(!locked){
                            IconButton(onClick={seek(now-5000);touched++}){Text("−5")}
                            IconButton(modifier=Modifier.glassMotion().lens(25,Color(0xff6156bc)),onClick={
                                if(player.isPlaying)player.pause()else{if(player.playbackState==Player.STATE_ENDED)seek(0);player.play()};touched++
                            }){if(running)Text("Ⅱ")else Icon(Icons.Default.PlayArrow,"Play")}
                            IconButton(onClick={seek(now+15000);touched++}){Text("+15")}
                            IconButton(onClick={zoom=!zoom;touched++}){Text(if(zoom)"Fit" else "Fill")}
                            IconButton(onClick={full=!full;touched++}){Text(if(full)"⤡" else "⛶",style=MaterialTheme.typography.headlineSmall)}
                        }
                    }
                }
            }
        }
    }
}
