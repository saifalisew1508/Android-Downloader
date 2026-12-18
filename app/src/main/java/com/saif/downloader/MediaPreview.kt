package com.saif.downloader

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

// In-app preview using the open-source AndroidX Media3 player.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun MediaPreview(item:MediaLinkResult,onDismiss:()->Unit) {
    val context=LocalContext.current
    val owner=LocalLifecycleOwner.current
    var error by remember(item.url){mutableStateOf<String?>(null)}
    val player=remember(item.url){
        val source=DefaultHttpDataSource.Factory().setDefaultRequestProperties(item.request.headers())
        ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(source)).build().apply {
            val media=MediaItem.Builder().setUri(item.url)
            when(item.kind){
                "HLS"->media.setMimeType(MimeTypes.APPLICATION_M3U8)
                "DASH"->media.setMimeType(MimeTypes.APPLICATION_MPD)
            }
            setMediaItem(media.build())
            playWhenReady=false
        }
    }
    DisposableEffect(player,owner) {
        val listener=object:Player.Listener{
            override fun onPlayerError(e:PlaybackException){error="Preview not available (${e.errorCodeName})"}
        }
        val observer=LifecycleEventObserver { _,event-> if(event==Lifecycle.Event.ON_STOP)player.pause() }
        owner.lifecycle.addObserver(observer)
        player.addListener(listener)
        player.prepare()
        onDispose {
            owner.lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    AlertDialog(onDismissRequest=onDismiss,title={Text(item.title.ifBlank{"Media preview"},maxLines=2)},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                AndroidView(factory={ctx->PlayerView(ctx).apply{this.player=player;useController=true}},
                    modifier=Modifier.fillMaxWidth().height(220.dp))
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                Text("Playback only. Download availability depends on the source.",style=MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton={TextButton(onClick=onDismiss){Text("Close preview")}})
}
