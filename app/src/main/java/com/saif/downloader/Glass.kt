package com.saif.downloader

import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

private data class Scene(val size: Size, val origin: Offset, val dark: Boolean, val liquid: Boolean)
private val LocalScene = compositionLocalOf { Scene(Size.Zero, Offset.Zero, false, true) }

// Both the root surface and lens evaluate the same continuous scene. Lens pixels
// remap that scene's coordinates near the rounded edge (not a simulated blur).
private const val SHADER = """
uniform float2 viewport;
uniform float2 origin;
uniform float2 extent;
uniform float radius;
uniform float dark;
uniform float lens;
float3 scene(float2 p) {
    float2 uv = p / max(viewport, float2(1.0));
    float a = exp(-4.5 * dot(uv-float2(0.12,0.16),uv-float2(0.12,0.16)));
    float b = exp(-5.0 * dot(uv-float2(0.95,0.64),uv-float2(0.95,0.64)));
    float wave = 0.5 + 0.5 * sin(uv.x*13.0 + uv.y*9.0 + sin(uv.y*8.0));
    float3 day = float3(0.86,0.93,0.98) + a*float3(-0.17,0.015,0.02) + b*float3(0.07,-0.14,0.015);
    day += wave * float3(0.025,0.025,0.035);
    float3 night = float3(0.025,0.045,0.095) + a*float3(0.02,0.17,0.25) + b*float3(0.16,0.04,0.22);
    night += wave * float3(0.018,0.023,0.04);
    return clamp(mix(day,night,dark),0.0,1.0);
}
half4 main(float2 p) {
    if (lens < 0.5) return half4(scene(p+origin),1.0);
    float2 h = extent*0.5;
    float r = min(radius,min(h.x,h.y));
    float2 q = abs(p-h)-(h-float2(r));
    float d = length(max(q,0.0)) + min(max(q.x,q.y),0.0)-r;
    float edge = exp(-max(-d,0.0)/max(3.0,r*0.32));
    float2 n = p-h;
    float2 corner = max(q,0.0)*sign(n);
    float2 normal = length(corner)>0.01 ? normalize(corner) :
        (q.x>q.y ? float2(sign(n.x),0.0) : float2(0.0,sign(n.y)));
    float2 shifted = p+origin-normal*edge*r*0.72;
    float3 c = scene(shifted);
    c.r = scene(shifted-normal*edge*2.0).r;
    c.b = scene(shifted+normal*edge*2.0).b;
    c = mix(c,mix(float3(1.0),float3(0.10,0.16,0.25),dark),0.34);
    float light = max(0.0,dot(normal,normalize(float2(-0.7,-1.0))));
    float shade = max(0.0,dot(normal,normalize(float2(0.7,1.0))));
    c += edge*(0.21*light-0.08*shade);
    return half4(clamp(c,0.0,1.0),1.0);
}
"""

@Composable
private fun ShaderSurface(modifier: Modifier, scene: Scene, origin: Offset, lens: Boolean, radius: Float) {
    val shader = remember {
        if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(SHADER) }.getOrNull() else null
    }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG) }
    Canvas(modifier) {
        val fallback = if (scene.dark) listOf(Color(0xFF14273E), Color(0xFF24213E))
            else listOf(Color(0xFFCBECF6), Color(0xFFF1E6FB))
        if (Build.VERSION.SDK_INT >= 33 && shader != null && scene.liquid && scene.size.width > 0f) {
            drawIntoCanvas { canvas ->
                if (canvas.nativeCanvas.isHardwareAccelerated) {
                    shader.setFloatUniform("viewport", scene.size.width, scene.size.height)
                    shader.setFloatUniform("origin", origin.x-scene.origin.x, origin.y-scene.origin.y)
                    shader.setFloatUniform("extent", size.width, size.height)
                    shader.setFloatUniform("radius", radius)
                    shader.setFloatUniform("dark", if (scene.dark) 1f else 0f)
                    shader.setFloatUniform("lens", if (lens) 1f else 0f)
                    paint.shader = shader
                    canvas.nativeCanvas.drawRect(0f,0f,size.width,size.height,paint)
                } else drawRect(Brush.linearGradient(fallback))
            }
        } else drawRect(Brush.linearGradient(fallback.map { if (lens) it.copy(alpha = 0.70f) else it }))
    }
}

@Composable
fun GlassScene(dark: Boolean, liquid: Boolean, content: @Composable BoxScope.() -> Unit) {
    var scene by remember(dark, liquid) { mutableStateOf(Scene(Size.Zero, Offset.Zero, dark, liquid)) }
    Box(Modifier.fillMaxSize().onGloballyPositioned {
        scene = Scene(Size(it.size.width.toFloat(),it.size.height.toFloat()),it.positionInRoot(),dark,liquid)
    }) {
        ShaderSurface(Modifier.matchParentSize(),scene,scene.origin,false,0f)
        CompositionLocalProvider(LocalScene provides scene) { content() }
    }
}

@Composable
fun GlassPanel(modifier: Modifier = Modifier, radius: Int = 26, content: @Composable BoxScope.() -> Unit) {
    val scene = LocalScene.current
    var position by remember { mutableStateOf(Offset.Zero) }
    val shape = RoundedCornerShape(radius.dp)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pixels = with(density) { radius.dp.toPx() }
    Box(modifier.onGloballyPositioned { position = it.positionInRoot() }
        .shadow(7.dp,shape,clip=false).clip(shape)
        .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha=0.8f),
            Color.White.copy(alpha=0.10f),Color.White.copy(alpha=0.40f))),shape)) {
        ShaderSurface(Modifier.matchParentSize(),scene,position,true,pixels)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
            Color.White.copy(alpha=if(scene.dark) 0.035f else 0.12f),Color.Transparent))))
        content()
    }
}
