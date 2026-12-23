package app.painter.render

/** One double-buffered WetSimulation tick; rates are computed with the CPU's Float order. */
internal const val WET_COMPUTE_SHADER = """#version 320 es
precision highp float;
precision highp int;

layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;
layout(std430, binding = 0) readonly buffer Source { float src[]; };
layout(std430, binding = 1) writeonly buffer Destination { float dst[]; };
layout(std430, binding = 2) readonly buffer Paper { float paper[]; };
layout(std430, binding = 3) readonly buffer Metadata { int meta[]; };
uniform ivec2 extent;
uniform vec4 rates;
uniform uint precisionMask;

// GLES 3.1 has no precise qualifier. Materialize intermediate products as IEEE bits
// to enforce the same rounding boundaries as JVM Float before adding them.
float rounded(float x) { return uintBitsToFloat(floatBitsToUint(x) & precisionMask); }
vec4 rounded(vec4 x) { return uintBitsToFloat(floatBitsToUint(x) & uvec4(precisionMask)); }

const int CELLS = 16384;
const int STRIDE = 81920;
const float DRY = 0.01;
const ivec2 OFFSETS[4] = ivec2[4](
    ivec2(1, 0), ivec2(-1, 0), ivec2(0, 1), ivec2(0, -1)
);

void main() {
    int tile = int(gl_GlobalInvocationID.z);
    int m = tile * 7;
    if (meta[m + 6] == 0) return;
    ivec2 local = ivec2(gl_GlobalInvocationID.xy);
    if (local.x >= 128 || local.y >= 128) return;
    ivec2 cell = ivec2(meta[m], meta[m + 1]) + local;
    int idx = local.y * 128 + local.x;
    int base = tile * STRIDE;
    int k = base + CELLS + idx * 4;
    if (cell.x < 0 || cell.y < 0 || cell.x >= extent.x || cell.y >= extent.y) {
        dst[base + idx] = 0.0;
        for (int ch = 0; ch < 4; ++ch) dst[k + ch] = 0.0;
        return;
    }

    precise float w0 = src[base + idx];
    bool wet0 = w0 >= DRY;
    bool interiorLocal = local.x > 0 && local.x < 127 && local.y > 0 && local.y < 127;
    // Preserve sub-threshold water and dry pigment exactly, including evaporation.
    if (!wet0 && interiorLocal &&
        src[base + idx - 1] < DRY && src[base + idx + 1] < DRY &&
        src[base + idx - 128] < DRY && src[base + idx + 128] < DRY) {
        dst[base + idx] = w0;
        for (int ch = 0; ch < 4; ++ch) dst[k + ch] = src[k + ch];
        return;
    }

    precise vec4 p0 = vec4(src[k], src[k + 1], src[k + 2], src[k + 3]);
    precise float flow = 0.0;
    precise float ko = 0.0;
    precise vec4 incoming = vec4(0.0);
    bool wetNear = false;
    for (int d = 0; d < 4; ++d) {
        ivec2 adjacent = cell + OFFSETS[d];
        ivec2 nearLocal = local + OFFSETS[d];
        int nearTile = tile;
        if (nearLocal.x < 0 || nearLocal.x >= 128 || nearLocal.y < 0 || nearLocal.y >= 128)
            nearTile = meta[m + 2 + d];
        if (adjacent.x < 0 || adjacent.y < 0 || adjacent.x >= extent.x || adjacent.y >= extent.y || nearTile < 0) {
            flow = flow - w0;
            continue;
        }
        int ni = (nearLocal.y & 127) * 128 + (nearLocal.x & 127);
        int nearBase = nearTile * STRIDE;
        precise float wn = src[nearBase + ni];
        precise float permeabilityScale = 0.7000000476837158;
        precise float open = 0.3 + rounded(permeabilityScale * (paper[tile * CELLS + idx] + paper[nearTile * CELLS + ni]));
        flow = flow + rounded((wn - w0) * open);
        if (wn < DRY) continue;
        wetNear = true;
        if (!wet0) continue;
        precise float kn = rounded(rates.y * min(w0, wn) * open);
        ko = ko - kn;
        if (w0 > wn) {
            ko = ko - rounded(rates.z * (w0 - wn));
        } else if (wn > w0) {
            kn = kn + rounded(rates.z * (wn - w0));
        }
        int nk = nearBase + CELLS + ni * 4;
        precise vec4 pn = vec4(src[nk], src[nk + 1], src[nk + 2], src[nk + 3]);
        incoming = incoming + rounded(kn * pn);
    }
    precise float w1 = w0;
    if (wet0 || wetNear) w1 = w0 + rounded(rates.x * flow / 4.0) - rates.w;
    precise float waterNext = clamp(w1, 0.0, 1.0);
    precise vec4 pigmentNext = p0 + rounded(ko * p0) + incoming;
    dst[base + idx] = waterNext;
    dst[k] = pigmentNext.r;
    dst[k + 1] = pigmentNext.g;
    dst[k + 2] = pigmentNext.b;
    dst[k + 3] = pigmentNext.a;
}
"""
