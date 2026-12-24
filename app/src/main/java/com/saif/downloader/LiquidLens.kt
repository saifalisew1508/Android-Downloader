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
        float band = max(1.0, radius * 0.48);
        float inset = max(0.0,inside);
        if (inset > max(band,rim+1.0)) return source.eval(p);

        // A straight side needs its own normal, even far from the rounded corners.
        float2 axis = d.x > d.y ? float2(1.0,0.0) : float2(0.0,1.0);
        float2 n = sign(q) * (arc > 0.001 ? curved / max(arc,0.001) : axis);
        float2 radial = q / max(h,float2(1.0));
        float2 steer = n + radial*0.44;
        steer /= max(length(steer),0.001);
        float t = clamp(inset / band,0.0,1.0);
        // A convex shoulder bends rays most strongly at grazing angles. A small
        // counter-bend catches the detail just outside the silhouette.
        float slope = (1.0-t)*(1.0-t);
        float curve = sqrt(max(0.0,t*(2.0-t)));
        float bulge = slope / (1.0+1.4*t+0.52*curve);
        float travel = strength*depth*band * (1.85*bulge - 3.6*t*slope);
        float2 uv = p - steer*travel;
        // Slight optical magnification inside the shoulder. Preserve the clear center.
        uv -= radial * strength * depth * band * 0.19 * sin(t*3.14159265);
        uv = clamp(uv,float2(0.5),bounds+2.0*pad-0.5);
        half4 sampleColor = source.eval(uv);
        if (separation > 0.0 && abs(travel) > 0.5) {
            float2 split = steer * clamp(travel*0.075,-1.8,1.8) * separation;
            sampleColor.r = source.eval(uv+split).r;
            sampleColor.b = source.eval(uv-split).b;
        }
        // Do not introduce black at the screen boundary when scrolling.
        if (sampleColor.a < 0.98) sampleColor = source.eval(p);
        float3 rgb = float3(sampleColor.rgb);
        float2 light = float2(-0.61,-0.7924);
        float facing = dot(steer,light);
        float glow = pow(max(0.0,facing),3.0) + 0.72*pow(max(0.0,-facing),4.0);
        float core = rim>0.0 ? 1.0-smoothstep(max(0.0,rim-0.55),rim+0.55,inset) : 0.0;
        float focus = exp(-65.0*(t-0.23)*(t-0.23)) * slope;
        float shadow = 0.13*(1.0-glow)*slope + 0.08*focus;
        float flash = (0.10+0.83*glow)*core + (0.31*slope+0.11*focus)*glow;
        // Narrow specular glints plus a second caustic on the inside of the bevel.
        // Bright scenes need dark contrast just inside the reflection.
        float spark = pow(abs(clamp(facing,-1.0,1.0)),22.0);
        float bandLight = exp(-128.0*(t-0.34)*(t-0.34))*slope;
        flash += spark*(0.27*slope+0.24*focus) + 0.21*bandLight*(0.24+glow);
        float lum = dot(rgb,float3(0.2126,0.7152,0.0722));
        rgb += (rgb-lum)*0.15*slope*strength*depth;
        shadow += (0.06+0.24*lum)*focus + 0.16*lum*slope*(1.0-spark);
        rgb *= 1.0-shadow*shine;
        rgb = mix(rgb,float3(0.91,0.97,1.0),clamp(flash*shine+0.14*core*(1.0-shine),0.0,1.0));
        return half4(half3(clamp(rgb,0.0,1.0)),sampleColor.a);
    }
"""
