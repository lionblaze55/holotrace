/*
 * GLSL ES 3.00 shader sources. Most were first written for the web version on three.js; they are
 * ported line for line, with three.js's built-in lighting written out in [LIGHT] so the
 * cel-shaded look is the same.
 *
 * Conventions: attribute locations are in [Attr]; every shader gets [Program.PRELUDE] first and
 * every fragment shader writes `fragColor`. Colours are used as is, with no gamma conversion,
 * exactly as the web version drew them.
 */
package io.github.lionblaze55.holotrace.core.gfx

object Shaders {
    /**
     * Lighting shared by shaded surfaces: three.js MeshToonMaterial with a four-step light ramp,
     * a hemisphere fill (cool sky, dark ground), a white key light and a blue rim light, and
     * linear fog. `toon(diffuse, n)` returns the lit colour for a surface normal.
     */
    const val LIGHT = """
const vec3 SUN_DIR = vec3(0.5162, 0.2816, 0.8086);     // towards the key light, normalize(55, 30, 83)
const vec3 RIM_DIR = vec3(-0.6396, 0.6396, -0.4264);   // towards the rim light, normalize(-60, 60, -40)
const vec3 SKY_C = vec3(0.839, 0.910, 1.0);            // hemisphere sky colour #d6e8ff
const vec3 GROUND_C = vec3(0.063, 0.141, 0.235);       // hemisphere ground colour #10243c
const vec3 RIM_C = vec3(0.435, 0.714, 1.0);            // rim light colour #6fb6ff
const vec3 FOG_C = vec3(0.024, 0.078, 0.157);          // fog colour #061428
const float FOG_NEAR = 300.0;
const float FOG_FAR = 1500.0;
// the cel ramp: light falls into four bands
float ramp(float d) { float c = clamp(d * 0.5 + 0.5, 0.0, 0.999); int i = int(c * 4.0); return i == 0 ? 0.2745 : i == 1 ? 0.5882 : i == 2 ? 0.8431 : 1.0; }
vec3 toon(vec3 diffuse, vec3 n) {
  vec3 hemi = mix(GROUND_C, SKY_C, 0.5 * n.y + 0.5) * 1.15;
  vec3 direct = vec3(1.9) * ramp(dot(n, SUN_DIR)) + RIM_C * 0.9 * ramp(dot(n, RIM_DIR));
  return diffuse * 0.3183099 * (hemi + direct);
}
vec3 fog(vec3 c, float depth) { return mix(c, FOG_C, smoothstep(FOG_NEAR, FOG_FAR, depth)); }
"""

    /** Cycle and rider meshes: colour comes from the design's palette by slot. */
    const val MODEL_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
layout(location = 2) in float aSlot;
uniform mat4 uModel, uViewProj;
uniform vec3 uPal[15];
out vec3 vN; out vec3 vW; out vec3 vC;
void main() {
  vec4 w = uModel * vec4(aPos, 1.0);
  vW = w.xyz; vN = mat3(uModel) * aNrm; vC = uPal[int(aSlot + 0.5)];
  gl_Position = uViewProj * w;
}"""

    /** Shaded model parts, with a hard band of cool rim light where faces turn away from the camera. */
    const val MODEL_LIT_FS = LIGHT + """
in vec3 vN; in vec3 vW; in vec3 vC;
uniform vec3 uCam; uniform float uAlpha;
void main() {
  vec3 n = normalize(vN) * (gl_FrontFacing ? 1.0 : -1.0);
  vec3 c = toon(vC, n);
  c += vec3(0.13, 0.24, 0.4) * step(0.7, 1.0 - max(dot(n, normalize(uCam - vW)), 0.0));
  fragColor = vec4(fog(c, length(uCam - vW)), uAlpha);
}"""

    /** Glowing model parts: full brightness, only fog. */
    const val MODEL_UNLIT_FS = LIGHT + """
in vec3 vN; in vec3 vW; in vec3 vC;
uniform vec3 uCam; uniform float uAlpha;
void main() { fragColor = vec4(fog(vC, length(uCam - vW)), uAlpha); }"""

    /**
     * Ink outline: the shape drawn again inside out, pushed outward along smoothed normals by an
     * amount that grows with distance, so the line stays visible far away.
     */
    const val INK_VS = """
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNrm;
uniform mat4 uModel, uView, uProj;
void main() {
  mat4 mv = uView * uModel;
  vec4 p = mv * vec4(aPos, 1.0);
  float w = clamp(0.014 + -p.z * 0.0024, 0.014, 0.2);
  p.xyz += normalize(mat3(mv) * aNrm) * w;
  gl_Position = uProj * p;
}"""
    const val INK_FS = """
uniform float uAlpha;
void main() { fragColor = vec4(0.0235, 0.0196, 0.0549, uAlpha); }"""
}
