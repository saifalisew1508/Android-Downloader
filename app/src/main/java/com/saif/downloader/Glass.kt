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

// Portfolio Study palette: quiet solid backdrop, translucent neutral surfaces,
// restrained rim and depth. No procedural gradients or expensive optical shader.
private val LocalDark = compositionLocalOf { false }

@Composable
fun GlassScene(dark: Boolean, content: @Composable BoxScope.() -> Unit) {
    CompositionLocalProvider(LocalDark provides dark) {
        Surface(Modifier.fillMaxSize(), color=MaterialTheme.colorScheme.background,
            contentColor=MaterialTheme.colorScheme.onBackground) {
            Box(Modifier.fillMaxSize(),content=content)
        }
    }
}

@Composable
fun GlassPanel(modifier: Modifier = Modifier, radius: Int = 18, content: @Composable BoxScope.() -> Unit) {
    val dark=LocalDark.current
    val shape=RoundedCornerShape(radius.dp)
    val frost=if(dark)Color(0xFF2D343F).copy(alpha=.82f) else Color.White.copy(alpha=.72f)
    val border=if(dark)Color(0xFFB4C2D6).copy(alpha=.18f) else Color(0xFF41536A).copy(alpha=.16f)
    Box(modifier.shadow(2.dp,shape,clip=false).clip(shape)
        .background(frost).border(1.dp,border,shape),content=content)
}
