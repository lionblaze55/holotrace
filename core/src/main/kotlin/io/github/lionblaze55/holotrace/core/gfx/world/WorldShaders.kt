/*
 * Shaders for the venues: arena floors and walls, stadiums, skyway roads and their scenery,
 * the sky and the cloud deck. Ported from the web version's three.js ShaderMaterials.
 */
package io.github.lionblaze55.holotrace.core.gfx.world

import io.github.lionblaze55.holotrace.core.gfx.Shaders

object WorldShaders {
    /** Plain world-space vertex shader for meshes with position only: passes the world position on. */
    const val POS_VS = """
layout(location = 0) in vec3 aPos;
uniform mat4 uViewProj;
out vec3 vW;
void main() { vW = aPos; gl_Position = uViewProj * vec4(aPos, 1.0); }"""

    /** Vertex shader for meshes with position and UV, both passed on. */
    const val UV_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 3) in vec2 aUv;
uniform mat4 uViewProj;
out vec2 vUv; out vec3 vW;
void main() { vUv = aUv; vW = aPos; gl_Position = uViewProj * vec4(aPos, 1.0); }"""

    /** Shaded scenery ([LitBatch]): toon lighting plus a per-vertex glow. */
    const val LIT_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in vec3 aCol;
layout(location = 4) in vec3 aEmi;
uniform mat4 uViewProj;
out vec3 vW; out vec3 vN; out vec3 vC; out vec3 vE;
void main() { vW = aPos; vN = aNrm; vC = aCol; vE = aEmi; gl_Position = uViewProj * vec4(aPos, 1.0); }"""
    const val LIT_FS = Shaders.LIGHT + """
in vec3 vW; in vec3 vN; in vec3 vC; in vec3 vE;
uniform vec3 uCam;
void main() {
  vec3 n = normalize(vN) * (gl_FrontFacing ? 1.0 : -1.0);
  fragColor = vec4(fog(toon(vC, n) + vE, length(uCam - vW)), 1.0);
}"""

    /** Flat-coloured scenery and lines ([FlatBatch]). */
    const val FLAT_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 2) in vec4 aCol;
uniform mat4 uViewProj;
out vec3 vW; out vec4 vC;
void main() { vW = aPos; vC = aCol; gl_Position = uViewProj * vec4(aPos, 1.0); }"""
    const val FLAT_FS = Shaders.LIGHT + """
in vec3 vW; in vec4 vC;
uniform vec3 uCam;
void main() { vec3 c = vC.rgb; if (vC.a > 0.5) c = fog(c, length(uCam - vW)); fragColor = vec4(c, 1.0); }"""

    /** The arena floor: a fine triangular grid near the camera, a major grid, rings and a pulse running outward. */
    const val FLOOR_FS = """
in vec3 vW;
uniform vec3 uTint, uHor, uCam; uniform float uTime, uR, uOpaque;
// a grid line w pixels wide; it fades out as its lines crowd together towards the horizon, before they can merge into a solid band
float ln(float u, float w) { float fw = fwidth(u) * w; float f = fract(u); return (1.0 - smoothstep(0.0, fw, min(f, 1.0 - f))) * (1.0 - smoothstep(0.1, 0.3, fw)); }
void main() {
  vec2 p = vW.xz; float dist = length(vW - uCam); float r = length(p);
  float fine = 0.0, major = 0.0;
  for (int i = 0; i < 3; i++) {
    float a = float(i) * 2.0944 + 0.5236; float u = dot(p, vec2(cos(a), sin(a)));
    fine = max(fine, ln(u / 7.0, 1.2)); major = max(major, ln(u / 28.0, 2.2));
  }
  float fadeF = 1.0 - smoothstep(50.0, 190.0, dist), fadeM = 1.0 - smoothstep(160.0, 420.0, dist);
  float pulse = smoothstep(0.92, 1.0, fract(r / 90.0 - uTime * 0.11));
  float rings = ln(r / (uR * 0.25), 2.0) * step(r, uR * 1.01) + (1.0 - smoothstep(0.0, fwidth(r) * 2.0, abs(r - 9.0))) + (1.0 - smoothstep(0.0, fwidth(r) * 2.0, abs(r - 5.0)));
  vec3 V = normalize(vW - uCam); float fres = pow(1.0 - abs(V.y), 4.0);
  vec3 c = vec3(0.006, 0.012, 0.028);
  c += uTint * (fine * 0.16 * fadeF + major * 0.5 * fadeM) * (1.0 + pulse * 2.2);
  c += uTint * rings * 0.5 * fadeM;
  c += mix(vec3(0.04, 0.1, 0.24), uHor, 0.25) * fres * 0.5;
  fragColor = vec4(c, max(uOpaque, mix(0.72, 0.97, fres)));
}"""

    /**
     * A wall of light (arena barrier, track rails): brightest at the foot, with a brick pattern. Drawn additively.
     * Below the foot (v from 0 down to -1) it's the wall's light spilling over the floor, fading out.
     */
    const val BARRIER_FS = """
in vec2 vUv;
uniform vec3 uTint; uniform float uTime, uWarn;
void main() {
  float y = vUv.y; vec2 g = vec2(vUv.x * 0.5, y * 5.0); g.x += step(1.0, mod(g.y, 2.0)) * 0.5; vec2 f = abs(fract(g) - 0.5);
  float cell = smoothstep(0.42, 0.5, max(f.x, f.y));
  float a = pow(1.0 - y, 2.0) * 0.5 + cell * 0.28 * (1.0 - y) + smoothstep(0.06, 0.0, y) * 1.3 + smoothstep(0.97, 1.0, y) * 0.5;
  if (y < 0.0) a = (1.0 + y) * (1.0 + y) * 0.9;
  a *= 0.8 + 0.2 * sin(vUv.x * 0.3 - uTime * 3.0);
  vec3 c = mix(uTint, vec3(1.0, 0.32, 0.08), uWarn);
  fragColor = vec4(c * a * (0.55 + uWarn * 0.8), 1.0);
}"""

    /**
     * The stadium stands: tiers of twinkling crowd lights, pillars and banner panels.
     *
     * The stands are far away, so their lines and lights are often thinner than a pixel. Drawn as they are,
     * a thin line breaks into dashes that crawl as the camera moves. So each one is checked against the size
     * of a pixel (fwidth): a line is never drawn thinner than a pixel and a half, only fainter, and crowd
     * lights too small to tell apart fade into an even glow.
     */
    const val STADIUM_FS = """
in vec2 vUv;
uniform vec3 uTint; uniform float uTime;
float h(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
// a line [w] wide at distance [d] from its middle, where one pixel covers [px]
float line(float d, float w, float px) { float t = max(w, px * 1.5); return smoothstep(t, 0.0, d) * w / t; }
void main() {
  float y = vUv.y; vec3 c = mix(vec3(0.01, 0.02, 0.045), vec3(0.004, 0.008, 0.02), y);
  float tier = fract(y * 4.0), rows = step(0.16, tier) * step(tier, 0.9);
  vec2 g = vec2(vUv.x * 760.0, y * 44.0); vec2 id = floor(g); float rnd = h(id);
  float dotm = smoothstep(0.38, 0.12, length(fract(g) - 0.5)) * step(0.7, rnd);
  vec3 lights = mix(uTint, vec3(0.92, 0.97, 1.0), rnd * rnd) * dotm * (0.35 + 0.65 * sin(uTime * (0.6 + rnd * 2.5) + rnd * 50.0));
  float tiny = smoothstep(0.4, 1.0, max(fwidth(g.x), fwidth(g.y)));   // 1 when a pixel covers a whole light or more
  c += mix(lights, mix(uTint, vec3(0.92, 0.97, 1.0), 0.3) * 0.02, tiny) * rows * 0.42;
  c += uTint * line(tier, 0.045, fwidth(y * 4.0)) * 0.6;
  float pil = line(abs(fract(vUv.x * 32.0) - 0.5), 0.012, fwidth(vUv.x * 32.0)); c += uTint * pil * 0.1;
  float scr = step(0.5, fract(vUv.x * 8.0 + 0.25)) * step(0.78, y) * step(y, 0.93);
  c += uTint * scr * (0.10 + 0.08 * sin(vUv.x * 900.0 + uTime * 2.0));
  c *= smoothstep(0.0, 0.04, y);
  fragColor = vec4(c, 1.0);
}"""

    /** Searchlight beams above the stadium, fading upward. Additive. */
    const val BEAM_FS = """
in vec2 vUv;
uniform vec3 uTint;
void main() { fragColor = vec4(uTint * pow(1.0 - vUv.y, 2.5) * 0.07, 1.0); }"""

    /** Arena launch pads: orange rings rippling outward. Additive. */
    const val LAUNCH_FS = """
in vec2 vUv;
uniform float uTime;
void main() { vec2 d = vUv - 0.5; float r = length(d) * 2.0; float w = fract(r * 3.0 + uTime * 1.2);
  float a = (smoothstep(0.55, 0.8, w) * (1.0 - smoothstep(0.85, 1.0, w)) * 0.8 + 0.15) * step(r, 1.0) + smoothstep(0.08, 0.0, abs(r - 0.96));
  fragColor = vec4(vec3(1.0, 0.5, 0.12) * a, 1.0); }"""

    /** Track boost pads: chevrons sliding forward. Additive. */
    const val BOOST_FS = """
in vec2 vUv;
uniform float uTime;
void main() { float c = fract(vUv.y * 3.0 - abs(vUv.x - 0.5) * 1.6 - uTime * 2.0); float a = smoothstep(0.6, 0.75, c) * (1.0 - smoothstep(0.9, 1.0, c));
  fragColor = vec4(vec3(0.2, 0.85, 1.0) * (a + 0.15), 1.0); }"""

    /** The skyway road: dark glassy surface, cross-hatch near the camera, lanes, bright edges, a chequered start line. */
    const val ROAD_FS = """
in vec2 vUv; in vec3 vW;
uniform float uTime, uLen; uniform vec3 uTint, uCam;
void main() { float x = vUv.x, d = vUv.y; float dist = length(vW - uCam);
  vec3 V = (vW - uCam) / dist; float fres = pow(1.0 - abs(V.y), 3.0);
  vec3 c = vec3(0.007, 0.013, 0.03) + vec3(0.03, 0.1, 0.24) * fres * 0.8;
  float near = 1.0 - smoothstep(50.0, 170.0, dist);
  float u1 = fract((vW.x + vW.z) / 9.0), u2 = fract((vW.x - vW.z) / 9.0); float wl = fwidth((vW.x + vW.z) / 9.0) * 1.2;
  c += uTint * 0.09 * max(1.0 - smoothstep(0.0, wl, min(u1, 1.0 - u1)), 1.0 - smoothstep(0.0, wl, min(u2, 1.0 - u2))) * near;
  c += vec3(0.9, 0.97, 1.0) * (smoothstep(0.035, 0.0, x) + smoothstep(0.965, 1.0, x)) * 0.75
    + uTint * (smoothstep(0.07, 0.035, x) * step(0.035, x) + smoothstep(0.93, 0.965, x) * step(x, 0.965)) * 0.5;
  float lane = min(abs(x - 0.3333), abs(x - 0.6667)); c += uTint * 0.3 * (1.0 - smoothstep(0.004, 0.008, lane)) * step(0.5, fract(d * 0.08));
  c += uTint * 0.16 * (1.0 - smoothstep(0.003, 0.006, abs(x - 0.5)));
  float chev = fract(d * 0.05 - abs(x - 0.5) * 0.9 + uTime * 0.4); c += uTint * 0.05 * smoothstep(0.85, 1.0, chev);
  float st = step(d, 6.0) + step(uLen - 0.5, d);
  float chk = mod(floor(x * 12.0) + floor(d * 0.5), 2.0);
  c = mix(c, mix(vec3(0.05, 0.08, 0.12), vec3(0.92, 0.97, 1.0), chk), st * 0.85);
  fragColor = vec4(c, 1.0); }"""

    /** Towers of the city below the skyway, with lit windows. Position and normal. */
    const val CITY_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
uniform mat4 uViewProj;
out vec3 vW; out vec3 vN;
void main() { vW = aPos; vN = aNrm; gl_Position = uViewProj * vec4(aPos, 1.0); }"""
    const val CITY_FS = """
in vec3 vW; in vec3 vN;
uniform vec3 uCam;
float h(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
void main() { vec2 g = vec2((abs(vN.x) > 0.5 ? vW.z : vW.x) * 0.2, vW.y * 0.15); float r = h(floor(g));
  float win = step(0.25, fract(g.x)) * step(0.3, fract(g.y)) * step(0.7, r) * step(abs(vN.y), 0.5);
  vec3 lit = r > 0.95 ? vec3(1.0, 0.5, 0.1) : (r > 0.85 ? vec3(0.9, 0.96, 1.0) : vec3(0.15, 0.7, 1.0));
  vec3 c = vec3(0.005, 0.011, 0.026) + lit * win * 0.5 + vec3(0.0, 0.03, 0.07) * step(0.5, vN.y);
  c = mix(c, vec3(0.02, 0.09, 0.22), smoothstep(350.0, 1500.0, length(vW - uCam)) * 0.75);
  fragColor = vec4(c, 1.0); }"""

    /** The cloud deck far below: banded noise drifting slowly, fading to the horizon colour with distance. */
    const val CLOUD_FS = """
in vec3 vW;
uniform float uTime; uniform sampler2D uNoise; uniform vec3 uHor, uDeep, uLit, uCam;
void main() { vec2 p = vW.xz * 0.000875 + vec2(uTime * 0.0015, uTime * 0.00075);
  float d = texture(uNoise, p).r * 0.7 + texture(uNoise, p * 2.7 - vec2(uTime * 0.0025, 0.0)).r * 0.3;
  vec3 c = uDeep; c = mix(c, mix(uDeep, uLit, 0.5), step(0.47, d)); c = mix(c, uLit, step(0.58, d)); c = mix(c, mix(uLit, uHor, 0.55), step(0.68, d));
  float dist = length(vW.xz - uCam.xz);
  c = mix(c, uHor * 0.55, floor(smoothstep(900.0, 5200.0, dist) * 5.0) / 5.0);
  fragColor = vec4(c, 1.0); }"""

    /**
     * Paints the sky for one direction. Used once, to bake the sky into a cube map; after that the
     * sky costs one texture read per pixel. Holds the gradient, sun, moon, stars and city skyline.
     */
    const val SKY_PAINT = """
uniform vec3 zen, mid, hor, low, sun; uniform vec3 sunDir;
float h21(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }
vec3 skyColour(vec3 d) { float y = d.y; vec3 c;
  float wob = sin(atan(d.z, d.x) * 3.0) * 0.012;
  float t = clamp((y + wob) / 0.5, 0.0, 1.0); t = floor(pow(t, 0.6) * 7.0) / 7.0;
  if (y > -wob) { c = t < 0.3 ? mix(hor, mid, t / 0.3) : mix(mid, zen, (t - 0.3) / 0.7); } else { c = low; }
  vec3 sdir = normalize(vec3(-sunDir.x, sunDir.y * 0.4, -sunDir.z));
  float s = max(dot(d, sdir), 0.0);
  c = mix(c, sun, step(0.9993, s)); c = mix(c, mix(c, sun, 0.35), step(0.997, s));
  vec2 sp = d.xz / (1.0 + d.y) * 64.0; float sr = h21(floor(sp));
  float st = step(0.972, sr) * step(length(fract(sp) - 0.5), 0.1 + 0.12 * fract(sr * 31.0)) * step(0.14, y) * (0.6 + 0.4 * sin(sr * 40.0));
  c += vec3(st) * 1.1;
  vec3 md = normalize(vec3(0.5, 0.42, 0.75)); float mdot = dot(d, md);
  c = mix(c, vec3(0.86, 0.93, 1.0), step(0.9990, mdot)); c = mix(c, mix(c, vec3(0.3, 0.75, 1.0), 0.25), step(0.9975, mdot) * (1.0 - step(0.9990, mdot)));
  float u = atan(d.z, d.x) / 6.28318 + 0.5;
  float idF = floor(u * 170.0), hF = 0.025 + 0.07 * h21(vec2(idF, 3.0));
  if (y < hF) c = mix(vec3(0.02, 0.06, 0.16), hor, 0.22);
  float idN = floor(u * 76.0), fx = fract(u * 76.0), rN = h21(vec2(idN, 9.0)), hN = 0.03 + 0.15 * rN * rN + 0.02 * step(0.8, rN);
  if (y < hN && fx > 0.06) {
    c = vec3(0.012, 0.024, 0.06);
    vec2 wc = vec2(floor(fx * 6.0), floor(y * 260.0)); float wr = h21(wc + idN * 7.0);
    vec3 neon = wr > 0.9 ? vec3(1.0, 0.5, 0.1) : (wr > 0.8 ? vec3(0.2, 0.85, 1.0) : vec3(0.9, 0.96, 1.0));
    c = mix(c, neon, step(0.74, wr) * step(0.2, fract(fx * 6.0)) * step(0.25, fract(y * 260.0)));
    if (rN > 0.86 && abs(fx - 0.5) < 0.07 && y > hN * 0.35) c = rN > 0.93 ? vec3(0.2, 0.85, 1.0) : vec3(1.0, 0.5, 0.1);
  }
  if (y < 0.0) c = low;
  return c; }"""

    /** Bakes one cube face: a full-screen triangle whose corners map to that face's directions. */
    const val SKY_BAKE_VS = """
layout(location = 0) in vec2 aPos;
uniform vec3 uRight, uUp, uFwd;
out vec3 vDir;
void main() { vDir = uFwd + aPos.x * uRight + aPos.y * uUp; gl_Position = vec4(aPos, 0.0, 1.0); }"""
    const val SKY_BAKE_FS = SKY_PAINT + """
in vec3 vDir;
void main() { fragColor = vec4(skyColour(normalize(vDir)), 1.0); }"""

    /** Draws the baked sky behind everything: a full-screen triangle at the far plane looking up the cube map. */
    const val SKY_VS = """
layout(location = 0) in vec2 aPos;
uniform mat4 uInvViewProj;
out vec3 vDir;
void main() {
  vec4 a = uInvViewProj * vec4(aPos, -1.0, 1.0); vec4 b = uInvViewProj * vec4(aPos, 1.0, 1.0);
  vDir = b.xyz / b.w - a.xyz / a.w;
  gl_Position = vec4(aPos, 1.0, 1.0);
}"""
    const val SKY_FS = """
in vec3 vDir;
uniform samplerCube uSky;
void main() { fragColor = vec4(texture(uSky, vDir).rgb, 1.0); }"""

    /**
     * Soft glows (lamps, the underglow of an arena, cycle exhaust): camera-facing quads, one per
     * instance, each with its own centre, size, colour and strength. Additive.
     */
    const val GLOW_VS = """
layout(location = 0) in vec2 aCorner;
layout(location = 4) in vec4 aCentre;   // xyz centre, w size in metres
layout(location = 5) in vec4 aCol;      // rgb colour, a strength
uniform mat4 uView, uProj; uniform float uMaxPx, uPxPerUnit;
out vec2 vUv; out vec3 vC;
void main() {
  vec4 mv = uView * vec4(aCentre.xyz, 1.0);
  float size = aCentre.w;
  // keep a glow from filling the screen when the camera passes right by it
  float px = size * uPxPerUnit / max(-mv.z, 0.01);
  if (px > uMaxPx) size *= uMaxPx / px;
  mv.xy += aCorner * size * 0.5;
  vUv = aCorner * 0.5 + 0.5; vC = aCol.rgb * aCol.a;
  gl_Position = uProj * mv;
}"""
    const val GLOW_FS = """
in vec2 vUv; in vec3 vC;
void main() { float r = length(vUv - 0.5) * 2.0;
  // the web version's radial gradient: 1 at the centre, 0.55 a quarter of the way out, 0 at the edge
  float a = r < 0.25 ? mix(1.0, 0.55, r / 0.25) : mix(0.55, 0.0, clamp((r - 0.25) / 0.75, 0.0, 1.0));
  fragColor = vec4(vC * a, 1.0); }"""
}
