package com.saif.downloader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Composable
fun GlassScene(dark: Boolean, content: @Composable BoxScope.() -> Unit) {
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background,
        contentColor=MaterialTheme.colorScheme.onBackground){
        Box(Modifier.fillMaxSize(),content=content)
    }
}

@Composable
fun GlassPanel(modifier:Modifier=Modifier,radius:Int=14,content:@Composable BoxScope.()->Unit){
    Surface(modifier,shape=RoundedCornerShape(radius.dp),color=MaterialTheme.colorScheme.surface,
        contentColor=MaterialTheme.colorScheme.onSurface,shadowElevation=2.dp){
        Box(content=content)
    }
}
