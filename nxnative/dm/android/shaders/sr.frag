#version 450
#extension GL_GOOGLE_include_directive : require
// Android port: Snapdragon Game Super Resolution 1.0, the edge-direction variant, for the pause menu's Super resolution (gfx_vk_present.c). One pass
// upscales the game's window texture into the window's picture rectangle and sharpens its edges: the base sample is the bilinear value under the
// destination pixel, and the 12 taps are four textureGather reads (a 2x2 block left of it, one right of it, one above and one below), weighted by a
// fast-Lanczos kernel stretched along the edge direction the taps vote for. The taps come from the Adreno texture unit's gather instruction, so the
// whole filter costs one pass and no intermediate image: nothing is written to memory between the game's frame and the swapchain.
// vp: the window texture's texel size and size (1/w, 1/h, w, h), as the shader's ViewportInfo. The sampler is LINEAR with CLAMP_TO_EDGE
// (gfx_vk_present.c sr_ready): the base sample sits between the four texels it snaps to, and the taps at the border repeat the last row or column.
//
// Copyright (c) 2025, Qualcomm Innovation Center, Inc. All rights reserved.
// SPDX-License-Identifier: BSD-3-Clause
// Upstream: SnapdragonGameStudios/snapdragon-gsr, sgsr/v1/include/glsl/sgsr1_shader_mobile_edge_direction.frag (OperationMode 1, RGBA, with
// UseEdgeDirection; the uniform block is this pass's push constant). The BSD 3-clause license is beside this file, sgsr1.LICENSE.
// (the same push constant block as sr.vert: this stage reads vp only)
layout(push_constant) uniform S { vec4 vp; vec4 dst; vec4 uv; float flip; float sharp; int flags; } s;
layout(set = 0, binding = 0) uniform sampler2D ps0;
layout(location = 0) in vec4 vTex;
layout(location = 0) out vec4 outColor;

// The pause menu's Sharpness (0..1) moves the three values the published shader fixes: the edge threshold (8/255: only real edges are
// refined), the sharpen multiplier (2.0) and its step's limit (23/255). At 1 the filter also refines near-flat texture and lets the step
// past the neighbours' range -- the ringing an emulator's 100% has -- which is what makes cloth and ground detail pop. 0 is the shader as
// published (and the step stays inside the neighbours' range).
#define EdgeThreshold 8.0/255.0
#define EdgeSharpness 2.0

float fastLanczos2(float x) {
    float wA = x - 4.0;
    float wB = x * wA - wA;
    wA *= wA;
    return wB * wA;
}
vec2 weightY(float dx, float dy, float c, vec3 data) {   // data: the taps' deviation scale and the edge direction
    float std = data.x;
    vec2 dir = data.yz;
    float edgeDis = ((dx * dir.y) + (dy * dir.x));
    float x = (((dx * dx) + (dy * dy)) + ((edgeDis * edgeDis) * ((clamp(((c * c) * std), 0.0, 1.0) * 0.7) - 1.0)));
    float w = fastLanczos2(x);
    return vec2(w, w * c);
}
vec2 edgeDirection(vec4 left, vec4 right) {
    vec2 dir;
    float RxLz = (right.x + (-left.z));
    float RwLy = (right.w + (-left.y));
    vec2 delta;
    delta.x = (RxLz + RwLy);
    delta.y = (RxLz + (-RwLy));
    float lengthInv = inversesqrt((delta.x * delta.x + 3.075740e-05) + (delta.y * delta.y));
    dir.x = (delta.x * lengthInv);
    dir.y = (delta.y * lengthInv);
    return dir;
}
vec3 sgsr(vec3 base) {
    vec4 color;
    color.xyz = base;
    vec2 imgCoord = ((vTex.xy * s.vp.zw) + vec2(-0.5, 0.5));
    vec2 imgCoordPixel = floor(imgCoord);
    vec2 coord = (imgCoordPixel * s.vp.xy);
    vec2 pl = (imgCoord + (-imgCoordPixel));
    // The taps clamp to the picture's crop: a window or vi crop must not pull in the texels just outside it. One texel in at
    // the crop's left/top and 1.5 at its right/bottom keep every 2x2 gather block inside it (half-texel bounds sit on a
    // rounding edge). A side at the image's own edge gets a bound the taps never cross, so a full picture gathers as published
    vec2 lo = s.uv.xy + vec2(s.uv.x > 0.0 ? 1.0 : -1.0, s.uv.y > 0.0 ? 1.0 : -1.0) * s.vp.xy;
    vec2 hi = s.uv.zw - vec2(s.uv.z < 1.0 ? 1.5 : -1.0, s.uv.w < 1.0 ? 1.5 : -1.0) * s.vp.xy;
    hi = max(hi, lo);   // a crop narrower than two texels is not a picture (clamp would be undefined)
    vec4 left = textureGather(ps0, clamp(coord, lo, hi), 1);
    // a smooth area starts from the three texels of its own block; only an edge (the base differs from its neighbours) pays for the other taps
    float edgeVote = abs(left.z - left.y) + abs(color.y - left.y) + abs(color.y - left.z);
    if (edgeVote > mix(8.0, 2.0, s.sharp) / 255.0) {   // (EdgeThreshold at 0)
        coord.x += s.vp.x;
        vec4 right = textureGather(ps0, clamp(coord + vec2(s.vp.x, 0.0), lo, hi), 1);
        vec4 upDown;
        upDown.xy = textureGather(ps0, clamp(coord + vec2(0.0, -s.vp.y), lo, hi), 1).wz;
        upDown.zw = textureGather(ps0, clamp(coord + vec2(0.0, s.vp.y), lo, hi), 1).yx;
        float mean = (left.y + left.z + right.x + right.w) * 0.25;
        left = left - vec4(mean);
        right = right - vec4(mean);
        upDown = upDown - vec4(mean);
        color.w = color.y - mean;
        float sum = (((((abs(left.x) + abs(left.y)) + abs(left.z)) + abs(left.w)) + (((abs(right.x) + abs(right.y)) + abs(right.z)) + abs(right.w))) + (((abs(upDown.x) + abs(upDown.y)) + abs(upDown.z)) + abs(upDown.w)));
        float sumMean = 1.014185e+01 / sum;
        float std = (sumMean * sumMean);
        vec3 data = vec3(std, edgeDirection(left, right));
        vec2 aWY = weightY(pl.x, pl.y + 1.0, upDown.x, data);
        aWY += weightY(pl.x - 1.0, pl.y + 1.0, upDown.y, data);
        aWY += weightY(pl.x - 1.0, pl.y - 2.0, upDown.z, data);
        aWY += weightY(pl.x, pl.y - 2.0, upDown.w, data);
        aWY += weightY(pl.x + 1.0, pl.y - 1.0, left.x, data);
        aWY += weightY(pl.x, pl.y - 1.0, left.y, data);
        aWY += weightY(pl.x, pl.y, left.z, data);
        aWY += weightY(pl.x + 1.0, pl.y, left.w, data);
        aWY += weightY(pl.x - 1.0, pl.y - 1.0, right.x, data);
        aWY += weightY(pl.x - 2.0, pl.y - 1.0, right.y, data);
        aWY += weightY(pl.x - 2.0, pl.y, right.z, data);
        aWY += weightY(pl.x - 1.0, pl.y, right.w, data);
        float finalY = aWY.y / aWY.x;
        float maxY = max(max(left.y, left.z), max(right.x, right.w));
        float minY = min(min(left.y, left.z), min(right.x, right.w));
        float es = mix(EdgeSharpness, 8.0, s.sharp);
        float sharpened = mix(clamp(es * finalY, minY, maxY), es * finalY, s.sharp * 0.35);   // past the range only as far as Sharpness asks
        float deltaY = sharpened - color.w;
        float lim = mix(23.0, 70.0, s.sharp) / 255.0;   // high-contrast input: the sharpen step stays small
        deltaY = clamp(deltaY, -lim, lim);
        color.x = clamp((color.x + deltaY), 0.0, 1.0);
        color.y = clamp((color.y + deltaY), 0.0, 1.0);
        color.z = clamp((color.z + deltaY), 0.0, 1.0);
    }
    return color.xyz;
}

vec3 tap(vec2 uv) {
    vec2 lo = s.uv.xy + s.vp.xy * 0.5;
    vec2 hi = max(s.uv.zw - s.vp.xy * 0.5, lo);
    return textureLod(ps0, clamp(uv, lo, hi), 0.0).rgb;
}

mediump vec3 EasuLightTap(ivec2 pixel) {
    ivec2 first = ivec2(round(s.uv.xy * s.vp.zw));
    ivec2 last = max(first, ivec2(round(s.uv.zw * s.vp.zw)) - 1);
    return texelFetch(ps0, clamp(pixel, first, last), 0).rgb;
}
#include "fsr_easu_light.h"

float luma(vec3 rgb) { return dot(rgb, vec3(0.299, 0.587, 0.114)); }

vec3 fxaa(vec3 center, vec2 uv, out float edge) {
    vec2 t = s.vp.xy;
    float nw = luma(tap(uv + vec2(-t.x, -t.y)));
    float ne = luma(tap(uv + vec2( t.x, -t.y)));
    float sw = luma(tap(uv + vec2(-t.x,  t.y)));
    float se = luma(tap(uv + vec2( t.x,  t.y)));
    float middle = luma(center);
    float low = min(middle, min(min(nw, ne), min(sw, se)));
    float high = max(middle, max(max(nw, ne), max(sw, se)));
    float range = high - low;
    edge = smoothstep(0.025, 0.13, range);
    if (range < max(0.023, high * 0.09)) return center;
    vec2 dir = vec2(sw + se - nw - ne, nw + sw - ne - se);
    float reduce = max((nw + ne + sw + se) * 0.03125, 0.0078125);
    dir = clamp(dir / (min(abs(dir.x), abs(dir.y)) + reduce), vec2(-8), vec2(8)) * t;
    vec3 a = 0.5 * (tap(uv - dir / 6.0) + tap(uv + dir / 6.0));
    vec3 b = 0.5 * a + 0.25 * (tap(uv - dir * 0.5) + tap(uv + dir * 0.5));
    float y = luma(b);
    vec3 directional = y < low || y > high ? a : b;
    // An isolated subpixel can shimmer even when the diagonal direction is ambiguous.
    vec3 cross_mean = 0.25 * (tap(uv - vec2(t.x, 0)) + tap(uv + vec2(t.x, 0))
                            + tap(uv - vec2(0, t.y)) + tap(uv + vec2(0, t.y)));
    float outlier = abs(luma(cross_mean) - middle) / range;
    return mix(directional, cross_mean, 0.5 * smoothstep(0.14, 0.58, outlier));
}

void main() {
    vec2 uv = vTex.xy;
    vec3 base = tap(uv);
    float edge = 0.0;
    vec3 color = (s.flags & 2) != 0 ? fxaa(base, uv, edge) : base;
    // A strong sharpening pass can bring back the staircase the AA pass just reduced.
    float detail = 1.0 - 0.88 * edge;
    if ((s.flags & 1) != 0) color += detail * (sgsr(base) - base);
    if ((s.flags & 4) != 0) color += detail * (EasuLight(uv * s.vp.zw - 0.5) - base);
    if ((s.flags & 1) == 0 && s.sharp > 0.0) {
        vec2 x = vec2(s.vp.x, 0), y = vec2(0, s.vp.y);
        vec3 blur = 0.25 * (tap(uv - x) + tap(uv + x) + tap(uv - y) + tap(uv + y));
        color += clamp(base - blur, vec3(-0.16), vec3(0.16)) * (detail * 0.65 * s.sharp);
    }
    outColor = vec4(clamp(color, 0.0, 1.0), 1.0);
}
