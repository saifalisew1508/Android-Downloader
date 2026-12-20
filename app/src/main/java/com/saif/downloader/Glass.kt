package com.saif.downloader

import android.content.Context
import androidx.compose.animation.core.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.*
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

internal val LocalGlass=staticCompositionLocalOf{true}
internal val LocalGlassChoice=staticCompositionLocalOf<MutableState<Boolean>>{error("Missing glass preference")}

@Composable
fun GlassScene(dark:Boolean,settings:AppSettings,content:@Composable BoxScope.()->Unit){
    val context=LocalContext.current
    val enabled=remember{mutableStateOf(settings.flag("liquid",true))}
    val power=remember{context.getSystemService(PowerManager::class.java)}
    var saving by remember{mutableStateOf(power.isPowerSaveMode)}
    DisposableEffect(context){
        val receiver=object:android.content.BroadcastReceiver(){
            override fun onReceive(ctx:Context,intent:android.content.Intent){saving=power.isPowerSaveMode}
        }
        androidx.core.content.ContextCompat.registerReceiver(context,receiver,android.content.IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose{context.unregisterReceiver(receiver)}
    }
    CompositionLocalProvider(LocalGlassChoice provides enabled,LocalGlass provides (enabled.value&&!saving&&LocalView.current.isHardwareAccelerated)){
        Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background,contentColor=MaterialTheme.colorScheme.onBackground){
            Box(Modifier.fillMaxSize(),content=content)
        }
    }
}

// Only the thin rim is shaded. The center stays neutral and type is always drawn at native resolution.
@Composable
internal fun Modifier.lens(radius:Int=24,tint:Color=MaterialTheme.colorScheme.surface,opacity:Float=.74f,elevation:Int=3):Modifier{
    val shape=RoundedCornerShape(radius.dp)
    if(!LocalGlass.current)return clip(shape).background(tint)
    val dark=tint.luminance()<.38f
    return shadow(elevation.dp,shape,clip=false,ambientColor=Color(0xff142b45),spotColor=Color(0xff173b60))
        .clip(shape).background(tint.copy(alpha=opacity)).drawWithCache{
            val r=radius.dp.toPx().coerceAtMost(size.minDimension/2)
            val edge=Brush.linearGradient(listOf(Color.White.copy(alpha=if(dark).55f else .98f),
                Color.White.copy(alpha=.10f),Color(0xff79b8ef).copy(alpha=.16f),Color.White.copy(alpha=.65f)),Offset.Zero,Offset(size.width,size.height))
            val shine=Brush.verticalGradient(listOf(Color.White.copy(alpha=if(dark).13f else .46f),Color.Transparent),endY=10.dp.toPx())
            val foot=Brush.verticalGradient(listOf(Color.Transparent,Color(0xff0c3457).copy(alpha=.09f)),startY=(size.height-7.dp.toPx()).coerceAtLeast(0f),endY=size.height.coerceAtLeast(1f))
            val px=1.dp.toPx()
            val rim=Stroke(px)
            onDrawWithContent{
                drawRect(shine)
                drawRect(foot)
                drawContent()
                if(size.minDimension>px)drawRoundRect(edge,Offset(px/2,px/2),Size(size.width-px,size.height-px),CornerRadius((r-px/2).coerceAtLeast(0f)),style=rim)
            }
        }
}

@Composable
fun GlassPanel(modifier:Modifier=Modifier,radius:Int=20,content:@Composable BoxScope.()->Unit){
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface){
        Box(modifier.lens(radius),content=content)
    }
}

// Record only Compose content, never read website pixels or capture the display.
@Composable
internal fun GlassHeaderScreen(header:@Composable ()->Unit,body:@Composable ColumnScope.(Modifier)->Unit){
    if(!LocalGlass.current || Build.VERSION.SDK_INT<33){
        Column(Modifier.fillMaxSize()){
            Box(if(LocalGlass.current)Modifier.padding(8.dp).lens(28) else Modifier.fillMaxWidth()){header()}
            body(Modifier)
        }
    }else RefractedHeader(header,body)
}

@androidx.annotation.RequiresApi(33)
@Composable
private fun RefractedHeader(header:@Composable ()->Unit,body:@Composable ColumnScope.(Modifier)->Unit){
    val scene=rememberGraphicsLayer()
    val shader=remember{android.graphics.RuntimeShader("""
        uniform shader source;
        uniform float2 bounds;
        uniform float radius;
        half4 main(float2 p) {
            float2 center=bounds*0.5;
            float2 q=p-center;
            float2 b=max(abs(q)-center+radius,0.0);
            float dist=radius-length(b);
            float edge=1.0-smoothstep(0.0,radius*0.72,dist);
            float2 normal=sign(q)*b/max(length(b),1.0);
            float2 pos=p-normal*(edge*radius*0.32);
            return source.eval(pos);
        }
    """.trimIndent())}
    var dimensions by remember{mutableStateOf(androidx.compose.ui.unit.IntSize.Zero)}
    val density=androidx.compose.ui.platform.LocalDensity.current
    val effect=remember(shader,dimensions,density){
        if(dimensions.width==0 || dimensions.height==0)null else{
            shader.setFloatUniform("bounds",dimensions.width.toFloat(),dimensions.height.toFloat())
            shader.setFloatUniform("radius",minOf(with(density){29.dp.toPx()},dimensions.height/2f))
            val blur=with(density){5.dp.toPx()}
            android.graphics.RenderEffect.createChainEffect(
                android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"source"),
                android.graphics.RenderEffect.createBlurEffect(blur,blur,android.graphics.Shader.TileMode.CLAMP)
            ).asComposeRenderEffect()
        }
    }
    val glass=MaterialTheme.colorScheme.surface
    Box(Modifier.fillMaxSize()){
        Column(Modifier.fillMaxSize().drawWithContent{
            scene.record{this@drawWithContent.drawContent()}
            drawLayer(scene)
        }){
            body(Modifier.padding(top=with(density){dimensions.height.toDp()}+16.dp))
        }
        Box(Modifier.fillMaxWidth().padding(8.dp).clip(RoundedCornerShape(29.dp))){
            Box(Modifier.matchParentSize().graphicsLayer{renderEffect=effect}.drawBehind{translate(-8.dp.toPx(),-8.dp.toPx()){drawLayer(scene)}})
            Box(Modifier.fillMaxWidth().onSizeChanged{dimensions=it}.lens(29,glass,.72f,0)){header()}
        }
    }
}

// Track the touch in the initial pass so normal clicks, scrolling and dragging keep ownership.
@Composable
internal fun Modifier.glassMotion():Modifier{
    if(!LocalGlass.current||!android.animation.ValueAnimator.areAnimatorsEnabled())return this
    var held by remember{mutableStateOf(false)}
    var point by remember{mutableStateOf(Offset.Zero)}
    val pressure=animateFloatAsState(if(held)1f else 0f,
        animationSpec=if(held)tween(90)else spring(dampingRatio=.49f,stiffness=480f),label="Glass pressure")
    return pointerInput(Unit){
        awaitEachGesture{
            val start=awaitFirstDown(false,PointerEventPass.Initial)
            held=true
            point=start.position
            try{
                do{
                    val e=awaitPointerEvent(PointerEventPass.Initial)
                    val finger=e.changes.firstOrNull{it.id==start.id}?:break
                    point=finger.position
                    if(point.y !in 0f..size.height.toFloat()||point.x !in 0f..size.width.toFloat())break
                }while(finger.pressed)
            }finally{held=false}
        }
    }.graphicsLayer{
        val p=pressure.value
        scaleX=1f-.035f*p
        scaleY=1f-.073f*p
        rotationY=(point.x/size.width.coerceAtLeast(1f)-.5f)*5f*p
        rotationX=(.5f-point.y/size.height.coerceAtLeast(1f))*6f*p
        cameraDistance=22*density
    }.drawWithContent{
        drawContent()
        val intensity=pressure.value.coerceIn(0f,1f)
        if(intensity>.01f&&size.minDimension>0){
            val spot=Brush.radialGradient(listOf(Color.White.copy(alpha=.29f*intensity),Color.Transparent),point,size.minDimension*1.65f)
            drawRoundRect(spot,cornerRadius=CornerRadius(size.minDimension/2))
        }
    }
}
