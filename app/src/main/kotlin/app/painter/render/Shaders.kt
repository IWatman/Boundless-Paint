package app.painter.render

/** GLSL ES 3.00 sources of the canvas renderer. Blend formulas follow spec/blend-and-color.md. */
internal object Shaders {
    /** Internal pseudo-mode: result = mix(dst, src, opacity) (passthrough groups with opacity). */
    const val MODE_LERP = 100

    const val PREVIEW_NONE = 0
    const val PREVIEW_PAINT = 1
    const val PREVIEW_ERASE = 2
    const val PREVIEW_WET = 3

    const val QUAD_VS = """#version 300 es
layout(location = 0) in vec2 a_pos;
void main() { gl_Position = vec4(a_pos * 2.0 - 1.0, 0.0, 1.0); }
"""

    /** GLSL shared by the layer and adjustment fragment shaders: mask falloff, W3C color helpers, [composite]. */
    const val BLEND_FUNCS = """
/** Effective mask factor: 1 - density * (1 - m). */
float maskEff(float m, float density) { return 1.0 - density * (1.0 - m); }

float lum(vec3 c) { return dot(c, vec3(0.3, 0.59, 0.11)); }
vec3 clipColor(vec3 c) {
    float l = lum(c);
    float n = min(min(c.r, c.g), c.b);
    float x = max(max(c.r, c.g), c.b);
    if (n < 0.0) c = l + (c - l) * l / max(l - n, 1e-6);
    if (x > 1.0) c = l + (c - l) * (1.0 - l) / max(x - l, 1e-6);
    return c;
}
vec3 setLum(vec3 c, float l) { return clipColor(c + (l - lum(c))); }
float sat(vec3 c) { return max(max(c.r, c.g), c.b) - min(min(c.r, c.g), c.b); }
vec3 setSat(vec3 c, float s) {
    float mx = max(max(c.r, c.g), c.b);
    float mn = min(min(c.r, c.g), c.b);
    float d = mx - mn;
    if (d <= 1e-6) return vec3(0.0);
    return (c - mn) * s / d;
}

float burn(float b, float s) {
    if (b >= 1.0) return 1.0;
    if (s <= 0.0) return 0.0;
    return 1.0 - min(1.0, (1.0 - b) / s);
}
float dodge(float b, float s) {
    if (b <= 0.0) return 0.0;
    if (s >= 1.0) return 1.0;
    return min(1.0, b / (1.0 - s));
}
float hardLight(float b, float s) {
    return s <= 0.5 ? b * 2.0 * s : b + (2.0 * s - 1.0) - b * (2.0 * s - 1.0);
}
float softLight(float b, float s) {
    if (s <= 0.5) return b - (1.0 - 2.0 * s) * b * (1.0 - b);
    float d = b <= 0.25 ? ((16.0 * b - 12.0) * b + 4.0) * b : sqrt(b);
    return b + (2.0 * s - 1.0) * (d - b);
}
float vivid(float b, float s) { return s <= 0.5 ? burn(b, 2.0 * s) : dodge(b, 2.0 * s - 1.0); }

float sep(int m, float b, float s) {
    if (m == 2) return min(b, s);
    if (m == 3) return b * s;
    if (m == 4) return burn(b, s);
    if (m == 5) return max(0.0, b + s - 1.0);
    if (m == 7) return max(b, s);
    if (m == 8) return b + s - b * s;
    if (m == 9) return dodge(b, s);
    if (m == 10) return min(1.0, b + s);
    if (m == 13) return hardLight(s, b);
    if (m == 14) return softLight(b, s);
    if (m == 15) return hardLight(b, s);
    if (m == 16) return vivid(b, s);
    if (m == 17) return clamp(b + 2.0 * s - 1.0, 0.0, 1.0);
    if (m == 18) return s <= 0.5 ? min(b, 2.0 * s) : max(b, 2.0 * s - 1.0);
    if (m == 19) return vivid(b, s) < 0.5 ? 0.0 : 1.0;
    if (m == 20) return abs(b - s);
    if (m == 21) return b + s - 2.0 * b * s;
    if (m == 22) return 1.0 - abs(1.0 - b - s);
    if (m == 23) return 1.0 - b;
    if (m == 24) return max(0.0, b - s);
    if (m == 25) return s <= 0.0 ? 1.0 : min(1.0, b / s);
    return s;
}

vec3 blendFn(int m, vec3 cb, vec3 cs) {
    if (m == 26) return setLum(setSat(cs, sat(cb)), lum(cb));
    if (m == 27) return setLum(setSat(cb, sat(cs)), lum(cb));
    if (m == 28) return setLum(cs, lum(cb));
    if (m == 29) return setLum(cb, lum(cs));
    if (m == 6) return lum(cs) < lum(cb) ? cs : cb;
    if (m == 12) return lum(cs) > lum(cb) ? cs : cb;
    return vec3(sep(m, cb.r, cs.r), sep(m, cb.g, cs.g), sep(m, cb.b, cs.b));
}

vec4 composite(int m, vec4 d, vec4 s) {
    float ab = d.a;
    float as = s.a;
    vec3 cb = ab > 0.0 ? d.rgb / ab : vec3(0.0);
    vec3 cs = as > 0.0 ? s.rgb / as : vec3(0.0);
    if (m == 30) return d * (1.0 - as);
    // BlendMath.INVERT: backdrop alpha kept, colour inverted in proportion to source alpha.
    if (m == 23) return vec4(ab * (clamp(cb, 0.0, 1.0) + (1.0 - 2.0 * clamp(cb, 0.0, 1.0)) * as), ab);
    if (m == 31) return d * (lum(cs) * as + (1.0 - as));
    if (m == 32) {
        float mk = lum(cs) * as + (1.0 - as);
        float k = (1.0 - lum(cs)) * as;
        float a = max(ab * mk, k);
        return vec4(cb * (1.0 - k) * a, a);
    }
    float ao = as + ab * (1.0 - as);
    if (m == 11) {
        // BlendMath.ADD: k·Cs + aB·min(1, Cb + Cs·aS)
        float k = as * (1.0 - ab);
        vec3 sc = clamp(cs, 0.0, 1.0);
        return vec4(k * sc + ab * min(vec3(1.0), clamp(cb, 0.0, 1.0) + sc * as), ao);
    }
    if (m <= 1) return vec4(s.rgb + d.rgb * (1.0 - as), ao);
    vec3 b = clamp(blendFn(m, clamp(cb, 0.0, 1.0), clamp(cs, 0.0, 1.0)), 0.0, 1.0);
    return vec4((1.0 - ab) * s.rgb + as * ab * b + (1.0 - as) * d.rgb, ao);
}

/** sRGB -> linear light, premultiplied in and out; alpha is unchanged. */
vec4 gammaDecode(vec4 c) {
    if (c.a <= 0.0) return c;
    vec3 u = clamp(c.rgb / c.a, 0.0, 1.0);
    vec3 l = mix(u / 12.92, pow((u + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), u));
    return vec4(l * c.a, c.a);
}

/** Linear light -> sRGB, premultiplied in and out; alpha is unchanged. */
vec4 gammaEncode(vec4 c) {
    if (c.a <= 0.0) return c;
    vec3 u = clamp(c.rgb / c.a, 0.0, 1.0);
    vec3 s = mix(u * 12.92, 1.055 * pow(u, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), u));
    return vec4(clamp(s, 0.0, 1.0) * c.a, c.a);
}

/** [composite] in linear light when the document toggle g is set (BlendMath gamma-correct). */
vec4 compositeG(int m, vec4 d, vec4 s, int g) {
    return g == 0 ? composite(m, d, s) : gammaEncode(composite(m, gammaDecode(d), gammaDecode(s)));
}
"""

    const val BLEND_FS = """#version 300 es
precision highp float;
precision highp int;
uniform sampler2D u_dst;
uniform sampler2D u_src;
uniform sampler2D u_buf;
uniform sampler2D u_dryBuf;
uniform float u_dryOpacity;
uniform vec4 u_tip;
uniform vec4 u_tipColor;
uniform float u_tipRadius;
uniform int u_trailCount;
uniform vec4 u_trail[12];
uniform vec4 u_trailColor[12];
uniform vec2 u_trailShape[12]; // radius and remaining preview weight
uniform int u_dryMode;
uniform float u_dryStrength;
uniform sampler2D u_clip;
uniform sampler2D u_mask;
uniform sampler2D u_clipMask;
uniform int u_mode;
uniform float u_opacity;
uniform int u_preview;
uniform float u_previewOpacity;
uniform ivec2 u_brushRows; // half-open, zero end means unrestricted
uniform vec3 u_sheer; // document tile origin and strength
uniform vec2 u_stamp; // threshold, strength
uniform int u_strokeMode;
uniform float u_strokeStrength;
uniform bool u_alphaLock;
uniform bool u_useClip;
uniform int u_useMask;
uniform float u_maskDefault;
uniform float u_maskDensity;
uniform int u_useClipMask;
uniform float u_clipMaskDefault;
uniform float u_clipMaskDensity;
uniform int u_gamma;
out vec4 o;
""" + BLEND_FUNCS + """
// WetPreview packs four grain values per texel after the pigment row.
float grainAt(highp sampler2D image, ivec2 c) {
    return texelFetch(image, ivec2(130 + c.x / 4, c.y), 0)[c.x % 4];
}
vec4 strokePixel(highp sampler2D image, ivec2 p) {
    vec2 uv = (vec2(p) + 0.5) * 0.5 + 0.5;
    ivec2 a = ivec2(uv);
    ivec2 b = a + ivec2(1,0), c = a + ivec2(0,1), d = a + ivec2(1,1);
    vec2 f = fract(uv);
    // Pigment occupies the left 130 columns including the one-cell border.
    // Hardware interpolation stays inside that border. Grain is packed separately.
    vec4 pigment = textureLod(image, (uv + 0.5) / vec2(textureSize(image, 0)), 0.0);
    if (pigment.a <= 0.0) return vec4(0.0);
    float grain = mix(mix(grainAt(image,a), grainAt(image,b), f.x),
                      mix(grainAt(image,c), grainAt(image,d), f.x), f.y);
    pigment *= 1.0 + 0.06 * (2.0 * grain - 1.0);
    float alpha = clamp(pigment.a, 0.0, 1.0);
    return vec4(clamp(pigment.rgb, vec3(0.0), vec3(alpha)), alpha);
}
vec4 paintStroke(vec4 l, vec4 b, int mode, float strength) {
    if (u_alphaLock) return vec4(l.rgb * (1.0 - b.a) + b.rgb * l.a, l.a);
    vec4 n = b + l * (1.0 - b.a);
    if (mode > 1 && strength > 0.0 && b.a > 0.0) n += (composite(mode, l, b) - n) * strength;
    return n;
}
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 d = texelFetch(u_dst, p, 0);
    vec4 l = texelFetch(u_src, p, 0);
    float m = u_useMask != 0 ? texelFetch(u_mask, p, 0).r : u_maskDefault;
    float f = u_opacity * maskEff(m, u_maskDensity);
    if (u_useClip) {
        float cm = u_useClipMask != 0 ? texelFetch(u_clipMask, p, 0).r : u_clipMaskDefault;
        f *= texelFetch(u_clip, p, 0).a * maskEff(cm, u_clipMaskDensity);
    }
    if (u_mode == 100) {
        o = u_gamma != 0 ? gammaEncode(mix(gammaDecode(d), gammaDecode(l * f), f)) : mix(d, l, f);
        return;
    }
    if (u_dryOpacity > 0.0) {
        l = paintStroke(l, strokePixel(u_dryBuf, p) * u_dryOpacity, u_dryMode, u_dryStrength);
    }
    if (u_preview != 0 && (u_brushRows.y == 0 || (p.y >= u_brushRows.x && p.y < u_brushRows.y))) {
        vec4 b = (u_preview == 3 ? strokePixel(u_buf, p) :
            (textureSize(u_buf, 0).x == 128 ? textureLod(u_buf, (vec2(p) + 0.5) / 256.0, 0.0) :
            texelFetch(u_buf, p, 0))) * u_previewOpacity;
        if (u_tipRadius > 0.0) {
            vec2 segment = u_tip.zw - u_tip.xy;
            vec2 delta = gl_FragCoord.xy - u_tip.xy;
            float t = clamp(dot(delta, segment) / max(dot(segment, segment), 0.0001), 0.0, 1.0);
            float edge = length(delta - segment * t) / u_tipRadius;
            float alpha = u_tipColor.a * u_previewOpacity * (1.0 - smoothstep(0.55, 1.0, edge));
            // Never accumulate speculative opacity on top of the real pigment.
            if (alpha > b.a) b = vec4(u_tipColor.rgb * alpha, alpha);
        }
        vec4 estimate = vec4(0.0);
        float coverage = 0.0;
        for (int i = 0; i < 12; ++i) {
            if (i >= u_trailCount) break;
            vec2 segment = u_trail[i].zw - u_trail[i].xy;
            vec2 delta = gl_FragCoord.xy - u_trail[i].xy;
            float t = clamp(dot(delta, segment) / max(dot(segment, segment), 0.0001), 0.0, 1.0);
            vec2 offset = delta - segment * t;
            float radius = u_trailShape[i].x;
            float distance2 = dot(offset, offset);
            if (distance2 >= radius * radius) continue;
            float edge = sqrt(distance2) / radius;
            float w = u_trailShape[i].y * (1.0 - smoothstep(0.55, 1.0, edge));
            float alpha = u_trailColor[i].a * u_previewOpacity;
            // Blend one estimate into the actual pigment, even when the latter is darker.
            if (w * alpha > coverage * estimate.a) {
                estimate = vec4(u_trailColor[i].rgb * alpha, alpha);
                coverage = w;
            }
        }
        b = mix(b, estimate, coverage);
        if (u_preview == 2) l *= 1.0 - b.a;
        else l = paintStroke(l, b, u_strokeMode, u_strokeStrength);
    }
    if (u_sheer.z > 0.0 && l.a > 0.0) {
        vec2 g = u_sheer.xy + vec2(p);
        float band = 0.5 + 0.5 * cos(g.x * 0.045 - g.y * 0.031 + (g.x + g.y) * 0.002);
        float lum = dot(l.rgb, vec3(0.30, 0.59, 0.11)) / l.a;
        float k = 0.10 + 0.34 * band * (0.35 + 0.65 * lum);
        l.rgb += (vec3(l.a) - l.rgb) * (k * u_sheer.z);
    }
    if (u_stamp.y > 0.0 && l.a > 0.0) {
        float lum = dot(l.rgb, vec3(0.30, 0.59, 0.11)) / l.a;
        l.rgb = mix(l.rgb, vec3(step(u_stamp.x, lum) * l.a), u_stamp.y);
    }
    o = compositeG(u_mode, d, l * f, u_gamma);
}
"""

    const val DISPLAY_VS = """#version 300 es
layout(location = 0) in vec2 a_pos;
uniform mat4 u_mvp;
uniform vec2 u_origin;
uniform vec2 u_size;
uniform vec2 u_uvScale;
out vec2 v_uv;
void main() {
    vec2 p = a_pos * u_size;
    v_uv = p * u_uvScale;
    gl_Position = u_mvp * vec4(u_origin + p, 0.0, 1.0);
}
"""

    const val DISPLAY_FS = """#version 300 es
precision mediump float;
uniform sampler2D u_tex;
in vec2 v_uv;
out vec4 o;
void main() {
    vec4 c = clamp(texture(u_tex, v_uv), 0.0, 1.0);
    float k = mod(floor(gl_FragCoord.x / 12.0) + floor(gl_FragCoord.y / 12.0), 2.0);
    vec3 chk = mix(vec3(1.0), vec3(0.8), k);
    o = vec4(c.rgb + chk * (1.0 - c.a), 1.0);
}
"""
}
