package com.saif.downloader

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
private fun mediaTint(accent:Boolean):Color {
    val dark=MaterialTheme.colorScheme.surface.luminance()<.4f
    return when{
        accent&&dark->Color(0xff344e94)
        accent->Color(0xffcee0ff)
        dark->Color(0xff202a40)
        else->Color(0xffedf4ff)
    }
}

@Composable
internal fun MediaQualities(item:MediaLinkResult,choice:MediaVariant?,files:List<MediaLinkResult>,select:(MediaVariant)->Unit){
    val context=LocalContext.current
    val colors=MaterialTheme.colorScheme
    val direct=files.isNotEmpty()
    val single=!direct && item.variants.isEmpty()
    val options=when{
        direct -> files.map{it.fileVariant()}
        single -> listOf(item.fileVariant())
        else -> item.variants
    }
    LazyRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        items(options){variant->
            val selected=if(direct)item.url==variant.url else !single && choice==variant
            val file=if(direct)files.firstOrNull{it.url==variant.url} else if(single)item else null
            val size=if(file!=null)file.bytes?:file.estimatedBytes else
                item.duration?.takeIf{it>0&&!item.live}?.let{seconds->variant.bandwidth?.let{(seconds*it/8).toLong()}}
            val sizeLabel=size?.takeIf{it>0}?.let{
                (if(file?.bytes!=null)"" else "≈ ")+Formatter.formatShortFileSize(context,it)
            }?:"Size unknown"
            val selectable=if(single)Modifier else Modifier.glassMotion()
            Column(selectable.lens(23,mediaTint(selected),.91f,crystal=true)
                .then(if(single)Modifier else Modifier.selectable(selected,role=Role.RadioButton){select(variant)})
                .widthIn(min=104.dp).padding(horizontal=15.dp,vertical=9.dp),
                horizontalAlignment=Alignment.CenterHorizontally){
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    if(selected)Icon(Icons.Default.Check,null,Modifier.size(16.dp))
                    Text(variant.label,style=MaterialTheme.typography.titleSmall)
                }
                variant.bandwidth?.let{Text("${it/1000} kbps",style=MaterialTheme.typography.labelSmall,
                    color=colors.onSurface.copy(alpha=.86f))}
                Text(sizeLabel,style=MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun MediaAction(label:String,preview:Boolean=false,onClick:()->Unit){
    val color=MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().glassMotion().lens(28,mediaTint(!preview),.95f,crystal=true)
        .clickable(role=Role.Button,onClick=onClick).heightIn(min=48.dp).padding(horizontal=14.dp,vertical=8.dp),
        horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),
        verticalAlignment=Alignment.CenterVertically){
        if(preview)Icon(Icons.Default.PlayArrow,null,Modifier.size(22.dp),tint=color)
        else DownloadGlyph(color)
        Text(label,style=MaterialTheme.typography.titleSmall,color=color,textAlign=TextAlign.Center)
    }
}
