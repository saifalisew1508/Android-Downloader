package com.saif.downloader

// Physical pixels. The layer contains a margin of the same scene around the control.
// Text and icons are composed after this pass and never enter the lens.
internal const val LIQUID_LENS = """
    uniform shader source;
    uniform float2 bounds;
    uniform float pad;
    uniform float radius;
    uniform float strength;
    uniform float depth;
    uniform float shine;
    uniform float rim;
    uniform float separation;

    half4 main(float2 p) {
        float2 h = 0.5 * bounds;
        float2 q = p - pad - h;
        float2 d = abs(q) - h + radius;
        float2 curved = max(d, float2(0.0));
        float arc = length(curved);
        float inside = radius - arc - min(max(d.x,d.y),0.0);
        if (inside < -1.0) return half4(0.0);
        // Keep the rim width in physical pixels. The bevel follows the smaller
        // dimension and is deliberately shallower on the round shortcut tiles.
        float inset = max(0.0,inside);
        float roundness = min(h.x,h.y)/max(max(h.x,h.y),1.0);
        float band = max(1.0,radius*mix(0.54,0.36,roundness));
        if (inset > max(band,rim+1.0)) return source.eval(p);
        float2 axis = d.x > d.y ? float2(1,0) : float2(0,1);
        float2 n = sign(q)*(arc>0.001 ? curved/max(arc,0.001) : axis);
        float2 radial = q/max(h,float2(1.0));
        float t = clamp(inset/band,0.0,1.0);
        float u = 1.0-t;
        // Circular lens profile with a finite derivative at the silhouette.
        // Avoid the old negative lobe that copied sharp stripes into the icon.
        float sag = (1.0-sqrt(max(0.0,1.0-0.94*u*u)))/0.75505;
        float travel = band*strength*depth*sag*mix(1.38,0.92,roundness);
        float2 ray = n+radial*0.17;
        ray /= max(length(ray),0.001);
        float2 uv = clamp(p-ray*travel,float2(0.5),bounds+2.0*pad-0.5);
        half4 pixel = source.eval(uv);
        if (separation>0.0 && travel>0.5) {
            float2 offset = ray*min(2.6,travel*0.115)*separation;
            pixel.r = source.eval(uv+offset).r;
            pixel.b = source.eval(uv-offset).b;
        }
        if (pixel.a<0.98) return source.eval(p);
        float3 rgb=float3(pixel.rgb);
        float luma=dot(rgb,float3(0.2126,0.7152,0.0722));
        float facing=clamp(dot(ray,float2(-0.56,-0.8285)),-1.0,1.0);
        float key=pow(max(facing,0.0),5.0);
        float bounce=pow(max(-facing,0.0),7.0);
        float light=key+0.78*bounce;
        float line = rim>0.0 ? 1.0-smoothstep(max(0.0,rim-0.6),rim+0.6,inset) : 0.0;
        float glint=pow(abs(facing),24.0);
        float reflection=line*(0.19+shine*(0.52*light+0.21*glint));
        float caustic=exp(-92.0*(t-0.21)*(t-0.21));
        reflection += shine*(0.16*u*u*u*light+0.085*caustic*glint);
        // Preserve the hue of the scene instead of painting a silver inner ring.
        float3 lightColor=mix(float3(1.0),rgb,0.18);
        rgb += (rgb-luma)*0.09*depth*strength*sag;
        rgb *= 1.0-shine*(0.025+0.10*luma)*sag*(1.0-light);
        rgb=mix(rgb,lightColor,clamp(reflection,0.0,1.0));
        return half4(half3(clamp(rgb,0.0,1.0)),pixel.a);
    }
"""
