/*
 * Weave Racer - gl/Shaders.kt
 * Every GLSL source of the game: ground, bark, crowns, orbs (ORB_FS), sprites, sky, black holes, the shadow and the
 * post pass. Shared snippets (terrain height, fog) are spliced in as constants.
 */
package com.weaveracer.game.gl

import com.weaveracer.game.sim.TUBE_R
import com.weaveracer.game.sim.SHORE_JUMP
import com.weaveracer.game.sim.SHORE_WIDE
import com.weaveracer.game.sim.FUNNEL_LEN
import com.weaveracer.game.sim.FUNNEL_HALF
import com.weaveracer.game.sim.FUNNEL_FLARE
import com.weaveracer.game.sim.TUBE_AXIS
import com.weaveracer.game.sim.PolarGround
import com.weaveracer.game.sim.ReliefPiece
import com.weaveracer.game.sim.LAKE_DEPTH
import com.weaveracer.game.sim.LAKE_BANK
import com.weaveracer.game.sim.RAMP_EDGE
import com.weaveracer.game.sim.RAMP_H
import com.weaveracer.game.sim.RAMP_HALF
import com.weaveracer.game.sim.RAMP_LEN

object Shaders {
    /** A list of doubles as GLSL float literals ("1.0, 2.5"). */
    private fun glslList(a: DoubleArray) = a.joinToString(", ") { it.toString() }

    // The ground's height: the runner's small bumps, the open world's hills, and the ramps and lake basins near the player (uniforms,
    // filled from World.rampsNear / lakesNear). The same formulas as sim/World.kt (hillHeight, rampRise, lakeBasin): keep them so.
    private val GROUND_FN = """
uniform vec4 uRamp[16];   // foot x, z, rise direction x, z (0, 0: none)
uniform vec4 uChA[3], uChB[3];   // the ravines under the side bridges: middle x, z, direction; length, bow, S wave, depth (0: none)
uniform vec4 uLake[4];    // middle x, z, radius (0: none), water level
uniform vec4 uTube[4];
uniform vec2 uLakeShape;    // depth, S amplitude    // that lake's tube: direction x, z, 1 if it has one
uniform float uCourseOn;  // 1 in the course race: its own hills and gorges (sim/Courses.kt, ReliefPiece: keep them the same)
uniform vec4 uRelA[${ReliefPiece.MAX}];   // a piece: middle x, z, direction dx, dz
uniform vec4 uRelB[${ReliefPiece.MAX}];   // half length (0: none), height, 1 for a gorge, 0 for a hill
uniform float uPolarOn;   // 1 on a curved course: its hills and gorges follow the curve (sim/Courses.kt, PolarGround: keep them the same)
uniform vec4 uCrAmp;      // the curve's radius: r = R0 (1 + sum amp sin(k t + phase)), up to four waves
uniform vec4 uCrK;
uniform vec4 uCrPh;
uniform float uCrR0;
uniform float uCrBank;    // banked corners (m at the outer side; 0: none)
uniform vec4 uCrF[${PolarGround.MAX_FEATURES}];   // the features: angle of the middle, half length (m), height (m), kind (1 gorge; a hill: its sideways offset / 100, within +-0.38; -1 none)
float polarRise(float x, float z) {
  float t = atan(z, x);
  vec4 arg = uCrK * t + uCrPh;
  float r = uCrR0 * (1.0 + dot(uCrAmp, sin(arg)));
  float rp = uCrR0 * dot(uCrAmp * uCrK, cos(arg));
  float q = sqrt(r * r + rp * rp);
  float side = (length(vec2(x, z)) - r) * r / q;
  float al = abs(side);
  if (al > ${ReliefPiece.RELIEF_REACH}) return 0.0;
  float g = 0.0;
  if (uCrBank > 0.0) {
    float r2 = -uCrR0 * dot(uCrAmp * uCrK * uCrK, sin(arg));
    float w = clamp((r * r + 2.0 * rp * rp - r * r2) / (q * q * q) * 120.0, -1.0, 1.0);
    float o = w < 0.0 ? -side : side;
    g += uCrBank * abs(w) * smoothstep(-18.0, 22.0, o) * (1.0 - smoothstep(40.0, 80.0, o)) * smoothstep(90.0, 170.0, abs(t) * q);
  }
  for (int k = 0; k < ${PolarGround.MAX_FEATURES}; k++) {
    vec4 f = uCrF[k];
    if (f.w < -0.5) continue;
    float dt = t - f.x;
    dt -= 6.28318530718 * floor((dt + 3.14159265359) / 6.28318530718);
    float a = abs(dt) * q;
    float len = f.y;
    if (a >= len) continue;
    if (f.w < 0.5) g += f.z * (1.0 - smoothstep(${ReliefPiece.HILL_CREST} * len, len, a)) * (1.0 - smoothstep(${ReliefPiece.HILL_FLAT}, ${ReliefPiece.HILL_WIDE}, abs(side - f.w * 100.0)));
    else g += f.z * (f.w > 1.5 ? 0.85 + 0.15 * cos(dt * 9.0) : 1.0) * (1.0 - smoothstep((f.w > 1.5 ? 0.8 : ${ReliefPiece.GORGE_CREST}) * len, len, a)) * smoothstep(${ReliefPiece.BANK_FROM}, ${ReliefPiece.BANK_TO}, al) * (1.0 - smoothstep(${ReliefPiece.BANK_DOWN}, ${ReliefPiece.BANK_END}, al));
  }
  return g;
}
float courseRise(float x, float z) {
  float g = 0.0;
  for (int k = 0; k < ${ReliefPiece.MAX}; k++) {
    vec4 a = uRelA[k]; vec4 b = uRelB[k];
    if (b.x <= 0.0) continue;
    float qx = x - a.x; float qz = z - a.y;
    float u = abs(qx * a.z + qz * a.w);
    if (u >= b.x) continue;
    float l = abs(qx * a.w - qz * a.z);
    if (l >= ${ReliefPiece.RELIEF_REACH}) continue;
    if (b.z < 0.5) g += b.y * (1.0 - smoothstep(${ReliefPiece.HILL_CREST} * b.x, b.x, u)) * (1.0 - smoothstep(${ReliefPiece.HILL_FLAT}, ${ReliefPiece.HILL_WIDE}, l));
    else g += b.y * (1.0 - smoothstep(${ReliefPiece.GORGE_CREST} * b.x, b.x, u)) * smoothstep(${ReliefPiece.BANK_FROM}, ${ReliefPiece.BANK_TO}, l) * (1.0 - smoothstep(${ReliefPiece.BANK_DOWN}, ${ReliefPiece.BANK_END}, l));
  }
  return g;
}
float gh(float x, float z) {
  float w1 = sin(x * 0.11 + sin(z * 0.07) * 2.4) * cos(z * 0.09 + sin(x * 0.05) * 2.1);
  float w2 = sin(z * 0.23 - sin(x * 0.16) * 1.8) * cos(x * 0.19 + sin(z * 0.12) * 1.4);
  float w3 = sin((x + z) * 0.47 + sin(x * 0.3) * 1.2);
  float g = (w1 * 1.15 + w2 * 0.55 + w3 * 0.35) * 0.3;
  g += 6.5 * sin(x * 0.0105 + 1.3 * sin(z * 0.0071)) * cos(z * 0.0093 + 1.1 * sin(x * 0.0063)) + 2.6 * sin((x - z) * 0.0187 + 0.7);
  for (int i = 0; i < 16; i++) {
    vec4 r = uRamp[i];
    if (r.z == 0.0 && r.w == 0.0) continue;
    vec2 p = vec2(x, z) - r.xy;
    float u = dot(p, r.zw);
    float l = abs(p.x * r.w - p.y * r.z);
    if (u <= 0.0 || u >= ${RAMP_LEN} || l >= ${RAMP_HALF}) continue;
    float side = clamp((${RAMP_HALF} - l) / ${RAMP_EDGE}, 0.0, 1.0);
    g += ${RAMP_H} * pow(u / ${RAMP_LEN}, 1.25) * side * side * (3.0 - 2.0 * side);
  }
  if (uCourseOn > 0.5) { g += courseRise(x, z); if (uPolarOn > 0.5) g += polarRise(x, z); }
  float ravine = 0.0;
  for (int i = 0; i < 3; i++) {
    vec4 a = uChA[i], b = uChB[i];
    if (b.w < 0.5) continue;
    vec2 p = vec2(x, z) - a.xy;
    float u = dot(p, a.zw);
    if (abs(u) >= b.x * 0.42) continue;
    float s = 2.0 * u / b.x;
    float l = abs(p.y * a.z - p.x * a.w - b.y * max(0.0, 1.0 - s * s) - b.z * sin(3.14159265 * s));
    ravine = max(ravine, b.w * (1.0 - smoothstep(b.x * 0.1, b.x * 0.42, abs(u))) * (1.0 - smoothstep(6.0, 16.0, l)));
  }
  g -= ravine;
  for (int i = 0; i < 4; i++) {
    vec4 k = uLake[i];
    if (k.z <= 0.0) continue;
    // (2.2.0) the pad the tube lies on: the ground is brought to the water's level in a strip along the tube (World.flattenTube: keep them the same)
    vec4 d = uTube[i];
    if (d.z > 0.5) {
      vec2 q = vec2(x, z) - k.xy;
      float tu = abs(q.x * d.x + q.y * d.y);
      float su = q.x * d.x + q.y * d.y;
      float tl = abs(q.x * d.y - q.y * d.x - uLakeShape.y * (abs(su) < 0.75 * k.z ? sin(3.14159265 * su / (0.75 * k.z)) * (1.0 + cos(3.14159265 * su / (0.75 * k.z))) / 1.3 : 0.0));
      float fw = (1.0 - smoothstep(${TUBE_R} + 4.0, ${TUBE_R} + 24.0, tl)) * (1.0 - smoothstep(d.w + 4.0, d.w + 28.0, tu));
      g += (k.w - g) * fw;
    }
    float u = length(vec2(x, z) - k.xy) / k.z;
    if (u >= 1.0) continue;
    float t = clamp((1.0 - u) / ${LAKE_BANK}, 0.0, 1.0);
    float bowl = t * t * (3.0 - 2.0 * t);
    float dunes = uLakeShape.y > 0.0 ? 5.0 * sin(x * .07) * sin(z * .09) + 1.8 * sin(x * .21 + z * .13) : 0.0;
    g -= (g - (k.w - uLakeShape.x)) * bowl - dunes * bowl;
  }
  for (int i = 0; i < 4; i++) {
    vec4 k = uLake[i];
    vec4 d = uTube[i];
    if (k.z <= 0.0 || d.z < 0.5 || uLakeShape.y <= 0.0) continue;
    vec2 q = vec2(x, z) - k.xy;
    float tu = q.x * d.x + q.y * d.y;
    float h = 0.75 * k.z;
    float a = 3.14159265 * tu / h;
    float l = abs(q.x * d.y - q.y * d.x - (abs(tu) < h ? uLakeShape.y * sin(a) * (1.0 + cos(a)) / 1.3 : 0.0));
    if (abs(tu) > d.w || l >= ${TUBE_R} + 14.0) continue;
    float t = clamp((1.0 - abs(tu) / k.z) / ${LAKE_BANK}, 0.0, 1.0);
    float ay = k.w - uLakeShape.x * t * t * (3.0 - 2.0 * t) + ${TUBE_AXIS};
    float gr = uLakeShape.x * 6.0 * t * (1.0 - t) / (${LAKE_BANK} * k.z);
    float fl = ay - ${TUBE_R} * sqrt(1.0 + gr * gr) - 1.2;
    if (g > fl) g = mix(g, fl, 1.0 - smoothstep(${TUBE_R} + 1.0, ${TUBE_R} + 14.0, l));
  }
  for (int i = 0; i < 4; i++) {   // the shore's lip (World.shore)
    vec4 k = uLake[i];
    vec4 d = uTube[i];
    if (k.z <= 0.0 || d.z < 0.5 || uLakeShape.y <= 0.0) continue;
    vec2 q = vec2(x, z) - k.xy;
    float e = abs(length(q) - k.z) / ${SHORE_WIDE};
    if (e >= 1.0) continue;
    float tu = q.x * d.x + q.y * d.y;
    float h = 0.75 * k.z;
    float a = 3.14159265 * tu / h;
    float l = abs(q.x * d.y - q.y * d.x - (abs(tu) < h ? uLakeShape.y * sin(a) * (1.0 + cos(a)) / 1.3 : 0.0));
    g += ${SHORE_JUMP} * (1.0 - smoothstep(0.0, 1.0, e)) * smoothstep(32.0, 50.0, l);
  }
  for (int i = 0; i < 4; i++) {   // the banks at the mouths (World.bank)
    vec4 k = uLake[i];
    vec4 d = uTube[i];
    if (k.z <= 0.0 || d.z < 0.5 || uLakeShape.y <= 0.0) continue;
    vec2 q = vec2(x, z) - k.xy;
    float out_ = abs(q.x * d.x + q.y * d.y) - d.w;
    if (out_ <= 0.0 || out_ >= ${FUNNEL_LEN}) continue;
    float c = (abs(q.x * d.y - q.y * d.x) - ${FUNNEL_HALF} - ${FUNNEL_FLARE} * out_) / 18.0;
    if (c <= 0.0 || c >= 1.0) continue;
    float w = sin(3.14159265 * c);
    g += 3.0 * w * w * smoothstep(0.0, 1.0, out_ / 12.0) * (1.0 - smoothstep(0.0, 1.0, out_ / ${FUNNEL_LEN}));
  }
  return g;
}
"""


    /**
     * The canopy as a light filter, a fixed property of the WORLD: a function of world position and the light direction only,
     * never of the camera, the heading, what is loaded or what the shadow map holds. Light and shadow are handled apart:
     * the shadow map holds only the solid parts (trunks, roots, branches); how much the foliage lets through is this field.
     * A ray from point p towards the light crosses the canopy layer at a place q; if there is an opening in the foliage at
     * q the sun reaches p, otherwise (almost) not. So a beam is a slanting column below an opening, a pool of light on the
     * ground is where such a column ends, and both are in the same place from every side, out to any distance, exactly as
     * if the forest had been generated that way. Points above the canopy are never shaded by it.
     */
    private const val SUN_GAP_FN = """
float canopyOpen(vec2 p) {
  float a = sin(p.x * 0.21 + sin(p.y * 0.13) * 1.7);
  float b = sin(p.y * 0.19 + sin(p.x * 0.15) * 1.5);
  return a * b;
}
// Where the ray from p towards the light crosses the canopy layer: the field value there (1 = middle of an opening).
float sunField(vec3 p, vec3 L) {
  float t = max(15.0 - p.y, 0.0) / max(L.y, 0.12);
  return canopyOpen(p.xz + L.xz * t);
}
// Light pool profile of one opening: a bright core that fades smoothly outwards to nothing at the rim (no flat plateau).
// x = core (strong middle), y = halo (wide soft skirt).
vec2 sunPool(float field) {
  float halo = smoothstep(-0.05, 0.62, field);
  float core = smoothstep(0.38, 0.96, field);
  return vec2(core * core * (3.0 - 2.0 * core), halo * halo);
}
float sunGap(vec3 p, vec3 L, float lowest) {
  float t = max(15.0 - p.y, 0.0) / max(L.y, 0.12);
  vec2 q = p.xz + L.xz * t;
  float opening = smoothstep(0.0, 0.65, canopyOpen(q));
  float passes = mix(lowest, 1.0, opening);
  return mix(passes, 1.0, smoothstep(15.0, 23.0, p.y));
}
"""

    /** Wind (High tier): the whole tree leans with a gust. A smooth field in world space, so branches and crowns stay attached. */
    private const val WIND_FN = """
uniform float uTime;
uniform vec3 uSway;   // x: sway of a tree top (metres); y, z unused
vec4 placeVertex(mat4 m, vec3 p) {
  vec4 w = m * vec4(p, 1.0);
  if (uSway.x > 0.0) {
    float h = smoothstep(1.5, 15.0, w.y);
    float ph = uTime * 1.25 + w.x * 0.21 + w.z * 0.17;
    float gust = sin(ph) + 0.5 * sin(ph * 2.3 + 1.7) + 0.25 * sin(uTime * 0.37 + w.x * 0.05);
    w.xz += vec2(0.82, 0.57) * gust * uSway.x * h;
  }
  return w;
}
"""

    val LIT_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNor;
layout(location=2) in vec2 aUv;
layout(location=3) in vec4 iA;
layout(location=4) in vec4 iB;
layout(location=5) in vec4 iC;
layout(location=6) in vec4 iD;
uniform mat4 uVP;
out vec3 vN; out vec3 vW; out vec2 vUv; out float vLY;
$WIND_FN
void main() {
  mat4 m = mat4(iA, iB, iC, iD);
  vLY = aPos.y;
  vec4 w = placeVertex(m, aPos);
  vec3 s2 = vec3(dot(m[0].xyz, m[0].xyz), dot(m[1].xyz, m[1].xyz), dot(m[2].xyz, m[2].xyz));
  vN = mat3(m) * (aNor / max(s2, vec3(1e-6)));
  vW = w.xyz; vUv = aUv;
  gl_Position = uVP * w;
}
"""

    val GROUND_VS = """#version 300 es
layout(location=0) in vec2 aXZ;
uniform mat4 uVP; uniform vec2 uOff;
out vec3 vN; out vec3 vW; out vec2 vUv; out float vLY;
$GROUND_FN
void main() {
  vLY = 0.0;
  vec2 w = aXZ + uOff;
  float h = gh(w.x, w.y);
  // Forward differences off the height already computed: 3 height evaluations per vertex instead of 5.
  float e = 0.4;
  float hx = gh(w.x + e, w.y) - h;
  float hz = gh(w.x, w.y + e) - h;
  vN = normalize(vec3(-hx / e, 1.0, -hz / e));
  vW = vec3(w.x, h, w.y);
  vUv = w / 4.5;
  gl_Position = uVP * vec4(vW, 1.0);
}
"""

    /** The lit fragment shader; [litFs] adds the quality defines (Q_ENV, Q_SHADOW). */
    fun litFs(defines: String) = LIT_FS.replace("//DEFINES", defines)

    val LIT_FS = """#version 300 es
precision highp float;
precision highp sampler2DShadow;
//DEFINES
in vec3 vN; in vec3 vW; in vec2 vUv; in float vLY;
uniform vec3 uColor, uEmissive, uFog, uCam, uFwd, uSky, uGroundC, uMoonDir, uMoon, uLampPos, uLampCol, uRedPos, uRedCol, uFloodDir, uFloodCol, uRedRim;
uniform vec4 uLocalPos[4]; // xyz = light position, w = intensity
uniform vec4 uOcc[30];      // trunks that can block a light: xz, radius (6 per light; slots 0..3 pickups, 4 the lamp)
uniform float uLodBias;
uniform vec4 uLocalColor[4]; // rgb = light colour, w = radius
uniform float uLampSoft;
uniform float uAlpha, uMaps, uFogNear, uFogFar, uHemi, uLampI, uRedI, uNormalScale, uRough, uLights, uRed, uFogOn, uEncode, uMetal, uSnow;
uniform int uMode;
uniform vec2 uUvScale;
uniform vec2 uTreeFade;   // radial distances: trees are fully solid up to x and fully dissolved at y

uniform sampler2D uTex, uNorm, uRoughTex;
uniform float uTime;
// Day gate: the real round hole in the ground. uHole = (x, z, radius, mode): mode > 0 shows the other world (uPortal, rendered from a second
// camera with the same projection, so a screen-space lookup is perspective-correct), mode < 0 only cuts the hole (the pass that renders that world).
uniform vec4 uHole; uniform vec2 uScreen; uniform sampler2D uPortal;
uniform vec3 uHoleLens;   // the membrane's lens: the middle of the hole on screen (0..1) and the strength
// The other world exists only below the ground plane: while it is drawn (uClip.x > 0) everything of it that would come up above the plane
// (what is below uClip.y before it is mirrored) is dropped.
uniform vec2 uClip;
// The cave (CaveLight): the sun reaches under the rock only through the openings (and at the mouths).
uniform vec4 uCaveA[20], uCaveB[20], uHoleA[3], uHoleB[3];
uniform vec4 uCaveC;     // middle x, z, radius, the highest ceiling
uniform int uCaveN;      // segments in use
uniform vec4 uWater[4];   // the lakes: middle x, z, radius (0: none), water level
uniform vec2 uLakeShape;
uniform vec4 uWaterDir[4];   // that lake's tube: direction x, z, 1 if it has one, half its length
uniform vec4 uOrbClear;      // the orb (xyz), 1 while the pipe's rings are drawn: they open where they would cover it
uniform float uPipeCut;      // 1 while the water's surface is drawn: it is not drawn inside a tube (2.2.0: the tube is dry)
// Is the point p inside the glass of the tube of the lake w (d: its direction, ...), [pad] m past the glass? The same axis as World.tubeAxisY.
bool inPipe(vec3 p, vec4 w, vec4 d, float pad) {
  if (w.z <= 0.0 || d.z < 0.5) return false;
  vec2 q = p.xz - w.xy;
  float tu = q.x * d.x + q.y * d.y;
  float tl = q.x * d.y - q.y * d.x;
  float rr = ${TUBE_R} + pad;
  if (abs(tu) > d.w + rr || abs(tl) > rr + uLakeShape.y) return false;
  float s = tu;
  float dist = 1e6;
  for (int i = 0; i < 5; i++) {
    float v = abs(s) / w.z;
    float t = clamp((1.0 - v) / ${LAKE_BANK}, 0.0, 1.0);
    float ay = w.w - uLakeShape.x * t * t * (3.0 - 2.0 * t) + ${TUBE_AXIS};
    float g = uLakeShape.x * 6.0 * t * (1.0 - t) / (${LAKE_BANK} * w.z) * sign(s);
    float h = 0.75 * w.z;
    float a = 3.14159265 * s / h;
    bool bent = abs(s) < h;
    float b = bent ? uLakeShape.y * sin(a) * (1.0 + cos(a)) / 1.3 : 0.0;
    float sl = bent ? uLakeShape.y * 3.14159265 / h * (cos(a) + cos(2.0 * a)) / 1.3 : 0.0;
    vec3 e = vec3(tu - s, p.y - ay, tl - b);
    dist = length(e);
    s += dot(e, vec3(1.0, g, sl)) / (1.0 + g * g + sl * sl);
  }
  return abs(s) <= d.w && dist < rr;
}
// x: how far under the rock (0..1), y: the share of the sun that gets in
vec2 caveSun(vec3 p, vec3 L) {
  vec2 oc = p.xz - uCaveC.xy;
  if (uCaveC.z <= 0.0 || p.y > uCaveC.w || dot(oc, oc) > uCaveC.z * uCaveC.z) return vec2(0.0, 1.0);
  float under = 0.0;
  for (int i = 0; i < uCaveN; i++) {
    vec4 a = uCaveA[i], b = uCaveB[i];
    if (a.z <= 0.0 || p.y > a.w) continue;
    vec2 d = b.xy - a.xy;
    float t = clamp(dot(p.xz - a.xy, d) / max(dot(d, d), 0.001), 0.0, 1.0);
    vec2 off = p.xz - a.xy - d * t;
    float d2 = dot(off, off), far = a.z + 0.5;
    if (d2 >= far * far) continue;
    float in_ = 1.0 - smoothstep(a.z - 1.0, far, sqrt(d2));
    under = max(under, in_ * (1.0 - mix(b.z, b.w, t)));
    if (under > 0.99) break;
  }
  if (under <= 0.0) return vec2(0.0, 1.0);
  float vis = 0.0;
  for (int i = 0; i < 3; i++) {
    vec4 h = uHoleA[i], f = uHoleB[i];
    if (h.w <= 0.0 || p.y > h.z) continue;
    vec2 q = p.xz + L.xz * ((h.z - p.y) / max(L.y, 0.2)) - h.xy;
    vec2 e = vec2(dot(q, f.xy) / h.w, dot(q, vec2(-f.y, f.x)) / f.z);
    if (dot(e, e) > 2.25) continue;   // outside the widest the contour gets
    float an = atan(e.y, e.x + 1e-5);
    float r = 1.0 + 0.12 * sin(3.0 * an) + 0.07 * sin(5.0 * an + 1.0);
    vis = max(vis, 1.0 - smoothstep(r - 0.18, r + 0.12, length(e)));
  }
  return vec2(under, mix(1.0, vis, under));
}
$SUN_GAP_FN
#ifndef Q_SHADOW
uniform float uShadowOn, uShadowK;   // no shadow map: they only gate the canopy light (pools, dimming under the foliage)
#endif
#ifdef Q_SHADOW
uniform float uShadowOn, uShadowK;
uniform mat4 uLightVP0;
uniform sampler2DShadow uShadow0;
uniform float uShadowTexel;
float pcf3(sampler2DShadow s, vec3 c, float tx) {
  // Four taps, each already a bilinear compare in hardware: about the same soft edge as nine point taps.
  // Keep the 1024 map's penumbra tight enough to retain thin branch silhouettes (~18 cm).
  float o = 0.50 * tx;
  return 0.25 * (texture(s, vec3(c.xy + vec2(-o, -o), c.z)) + texture(s, vec3(c.xy + vec2(o, -o), c.z)) +
                 texture(s, vec3(c.xy + vec2(-o, o), c.z)) + texture(s, vec3(c.xy + vec2(o, o), c.z)));
}
float shadowRaw(vec3 wp, vec3 n) {
  if (uShadowOn < 0.5) return 1.0;
  vec3 p = wp + n * 0.06;
  vec4 l0 = uLightVP0 * vec4(p, 1.0);
  vec3 s0 = l0.xyz / l0.w * 0.5 + 0.5;
  if (s0.x > 0.01 && s0.x < 0.99 && s0.y > 0.01 && s0.y < 0.99 && s0.z < 1.0)
    return pcf3(uShadow0, vec3(s0.xy, s0.z - 0.0008), uShadowTexel);
  return 1.0;
}
float shadowAt(vec3 wp, vec3 n) { return mix(1.0, shadowRaw(wp, n), uShadowK); }
#endif
out vec4 o;
const float PI = 3.14159265;
vec3 srgbToLinear(vec3 c) {
  vec3 lo = c / 12.92;
  vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));
  return vec3(
    c.r <= 0.04045 ? lo.r : hi.r,
    c.g <= 0.04045 ? lo.g : hi.g,
    c.b <= 0.04045 ? lo.b : hi.b
  );
}
vec3 linearToSrgb(vec3 c) {
  c = max(c, vec3(0.0));
  vec3 lo = c * 12.92;
  vec3 hi = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
  return vec3(
    c.r <= 0.0031308 ? lo.r : hi.r,
    c.g <= 0.0031308 ? lo.g : hi.g,
    c.b <= 0.0031308 ? lo.b : hi.b
  );
}
float falloff(float d, float cutoff) { float r = d / cutoff; return pow(clamp(1.0 - r * r * r * r, 0.0, 1.0), 2.0); }
// Analytic shadow of the nearby trunks (vertical cylinders) for a point light: the ray from the light to the shaded
// point must clear every listed trunk. Soft edges; a point on the trunk itself is never blocked by its own trunk.
float trunkShadow(int slot, vec3 lp, vec3 p) {
  vec2 a = lp.xz; vec2 ab = p.xz - a;
  float len2 = max(dot(ab, ab), 1e-4);
  float s = 1.0;
  for (int j = 0; j < 6; j++) {
    vec4 t = uOcc[slot * 6 + j];
    if (t.z <= 0.0) break;
    vec2 ac = t.xy - a;
    float h = clamp(dot(ac, ab) / len2, 0.0, 1.0);
    float dd = length(ac - ab * h);
    float self = smoothstep(t.z * 1.05, t.z * 1.5, length(p.xz - t.xy));
    s *= mix(1.0, smoothstep(t.z * 0.75, t.z * 1.35, dd), self);
  }
  return s;
}
float vGGX(float a, float nl, float nv) {
  float a2 = a * a;
  float gv = nl * sqrt(a2 + (1.0 - a2) * nv * nv);
  float gl = nv * sqrt(a2 + (1.0 - a2) * nl * nl);
  return 0.5 / max(gv + gl, 1e-6);
}
float dGGX(float a, float nh) { float a2 = a * a; float d = nh * nh * (a2 - 1.0) + 1.0; return a2 / (PI * d * d); }
// Diffuse + GGX specular for one light, the way three.js's standard material shades it.
vec3 light(vec3 n, vec3 v, vec3 l, vec3 irradiance, vec3 albedo, float alpha) {
  float nl = max(dot(n, l), 0.0);
  if (nl <= 0.0) return vec3(0.0);
  vec3 h = normalize(l + v);
  float nv = max(abs(dot(n, v)), 1e-4), nh = max(dot(n, h), 0.0), vh = max(dot(v, h), 0.0);
  // MeshStandardMaterial: diffuse fades with metalness, the specular colour turns towards the albedo.
  vec3 f0 = mix(vec3(0.04), albedo, uMetal);
  vec3 F = f0 + (vec3(1.0) - f0) * pow(1.0 - vh, 5.0);
  return (albedo * (1.0 - uMetal) / PI + F * vGGX(alpha, nl, nv) * dGGX(alpha, nh)) * irradiance * nl;
}
vec3 perturb(vec3 n, vec3 pos, vec2 uv, vec3 m) {
  vec3 q0 = dFdx(pos), q1 = dFdy(pos);
  vec2 s0 = dFdx(uv), s1 = dFdy(uv);
  vec3 q1p = cross(q1, n), q0p = cross(n, q0);
  vec3 T = q1p * s0.x + q0p * s1.x;
  vec3 B = q1p * s0.y + q0p * s1.y;
  float det = max(dot(T, T), dot(B, B));
  float sc = det == 0.0 ? 0.0 : inversesqrt(det);
  return normalize(T * (m.x * sc) + B * (m.y * sc) + n * m.z);
}
// Extra fog for trees at the far edge of the draw range (see main): fully fogged by the time they start to dissolve.
float gTreeFog = 0.0;
// three.js Fog is smoothstep(near, far, depth) on the view-space depth (not the radial distance).
vec3 finish(vec3 col, float depth) {
  float f = max(smoothstep(uFogNear, uFogFar, depth), gTreeFog) * uFogOn;
  col = mix(col, uFog, f);
  // Everything under a lake's surface is blue: more with depth below it and with distance, all blue far down.
  for (int i = 0; i < 4; i++) {
    vec4 w = uWater[i];
    float below = w.w - vW.y;
    if (w.z <= 0.0 || below <= 0.05 || distance(vW.xz, w.xy) > w.z) continue;
    if (inPipe(vW, w, uWaterDir[i], 0.35)) continue;   // (2.2.0) the tube is dry inside
    float k = mix(0.3, 0.92, smoothstep(4.0, 30.0, distance(vW, uCam))) * smoothstep(0.05, 2.0, below);
    col = mix(col, vec3(0.003, 0.068, 0.202), max(k, smoothstep(36.0, 66.0, below)));   // (2.1.0: the lake is three times as deep: all blue far further down)
  }
  // Linear HDR target: keep highlights above 1 (the effect pass encodes). Fallback RGBA8 target: encode here.
  if (uEncode > 0.5) return linearToSrgb(clamp(col, 0.0, 1.0));
  return clamp(col, vec3(0.0), vec3(60000.0));
}
void main() {
  vec3 toCam = uCam - vW;
  float dist = length(toCam);
  vec3 v = toCam / max(dist, 1e-4);
  float depth = dot(vW - uCam, uFwd);
  // Trunks (4) and crowns (5) dissolve into the fog at the far edge of the draw range with a screen-door
  // dither instead of popping in as solid fog-coloured shapes that suddenly hide the distant lights behind them.
  // The whole trunk and crown thins out together; the holes close up as the tree comes nearer.
  if (uMode == 4 || uMode == 5) {
    // The screen-door holes must show fog-coloured trees against fog: a tree that is still only partly fogged (the fog is
    // measured on the forward depth, so one at the side of the view is nearer to full fog than it looks) shows as a dark mesh of dots
    // on the bright haze. So the fog is pushed to full over the 10 m before the dissolve starts, by the radial distance.
    gTreeFog = smoothstep(uTreeFade.x - 10.0, uTreeFade.x, dist);
    float cover = 1.0 - smoothstep(uTreeFade.x, uTreeFade.y, dist);
    if (cover < 1.0 && cover <= fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))))) discard;
  }
  if (uOrbClear.w > 0.5) {
    vec3 a = uOrbClear.xyz - uCam; vec3 b = vW - uCam;
    float la = length(a); float lb = length(b);
    if (lb < la + 1.5) {
      float keep = smoothstep(0.11, 0.22, acos(clamp(dot(a, b) / max(la * lb, 1e-4), -1.0, 1.0)));
      if (keep < 1.0 && keep <= fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))))) discard;
    }
  }
  if (uPipeCut > 0.5) { for (int i = 0; i < 4; i++) if (inPipe(vW, uWater[i], uWaterDir[i], 0.0)) discard; }   // (2.2.0) no water inside a tube
  if (uMode == 1) { o = vec4(finish(uColor, depth), texture(uTex, vUv).a * uAlpha); return; }
  if (uClip.x > 0.0 && vW.y < uClip.y) discard;
  if (uMode == 2) { o = vec4(finish(uColor, depth), uAlpha); return; }
  if (uMode == 3 && uHole.w != 0.0) {
    float hd = length(vW.xz - uHole.xy);
    if (hd < uHole.z) {
      if (uHole.w < 0.0) discard;
      // The same lens as inside the survive gate, on the membrane itself: the middle is magnified and the effect dies out at the rim.
      float rr2 = hd * hd / (uHole.z * uHole.z);
      float lensK = 1.0 - uHoleLens.z * (1.0 - rr2) * (1.0 - rr2 * 0.35);
      vec3 pc = texture(uPortal, uHoleLens.xy + (gl_FragCoord.xy / uScreen - uHoleLens.xy) * lensK).rgb;
      float deep = 1.0 - hd / uHole.z;                        // 0 at the rim, 1 in the middle: the deeper, the colder
      pc = mix(pc, pc * vec3(0.78, 0.84, 1.12), deep * 0.35);
      float lip = smoothstep(uHole.z - 0.3, uHole.z, hd);     // the lip of the hole is darker, as if it had depth ...
      float glow = smoothstep(uHole.z - 0.6, uHole.z - 0.08, hd) * (1.0 - smoothstep(uHole.z - 0.08, uHole.z, hd));   // ... with a soft glow just inside it
      o = vec4(pc * (1.0 - 0.45 * lip) + vec3(0.42, 0.34, 0.80) * glow * 0.35, 1.0);
      return;
    }
  }
  // Ground that the fog already covers completely: it is fog colour whatever the light does, so skip all of its lighting.
  if (uMode == 3 && uFogOn > 0.5 && depth >= uFogFar) { o = vec4(finish(vec3(0.0), depth), uAlpha); return; }
  vec3 n = normalize(vN);
  if (!gl_FrontFacing) n = -n;
  // Specular anti-aliasing like three.js: rougher where the geometric normal changes quickly.
  vec3 dxy = max(abs(dFdx(n)), abs(dFdy(n)));
  float geometryRoughness = max(max(dxy.x, dxy.y), dxy.z);
  vec3 albedo = uColor;
  float rough = uRough;
  // Negative U marks branch vertices in the merged tree-body mesh. Decode the marker while
  // preserving their original bark UVs; this keeps the old branch shading in one draw.
  bool barkSurface = (uMode == 4);
  bool branchSurface = barkSurface && vUv.x < 0.0;
  // Ground and other mapped surfaces use their own full texture UVs.
  // Only tree bodies decode the three species tiles packed into the bark atlas.
  vec2 tuv = vec2(vUv.x * uUvScale.x, (1.0 - vUv.y) * uUvScale.y);   // where the maps are sampled
  vec2 cuv = tuv;                                                     // continuous coordinate (no fract): gradients, tangent frame
  vec2 puv = tuv;
  if (barkSurface) {
    float barkU = branchSurface ? (-vUv.x - 1.0) : vUv.x;
    float barkTile = clamp(floor(barkU * 3.0), 0.0, 2.0);
    float barkLocalU = clamp(barkU * 3.0 - barkTile, 0.0, 1.0);
    // Whole repeats around the stem (oak 2, pine 1, ancient 2; keep in sync with TREE_BARK_REPEAT in Meshes): the bark closes
    // without a seam, at about the same texel density across and along the stem. (1.5 left a seam down the back of every trunk.)
    float barkRep = barkTile < 0.5 ? 2.0 : (barkTile < 1.5 ? 1.0 : 2.0);
    cuv = vec2(barkLocalU * barkRep, tuv.y);
    // The sample stays inside the species' padded tile (no cross-species bleed in the mips).
    tuv.x = (barkTile + mix(0.017, 0.983, fract(cuv.x))) / 3.0;
    puv = vec2((barkTile + 0.017 + 0.966 * cuv.x) / 3.0, tuv.y);
  }
  if (uMaps > 0.5) {
    // fract() jumps at every repeat; with plain texture() the hardware then picks a tiny mip along that line (a thin blurred
    // streak) and the tangent frame flips there. Sample with gradients from the continuous coordinate instead.
    vec2 gx = dFdx(cuv), gy = dFdy(cuv);
    if (barkSurface) { gx.x *= 0.322; gy.x *= 0.322; }   // 0.966 / 3: atlas width covered by one repeat
    float lodK = exp2(uLodBias);
    gx *= lodK; gy *= lodK;
    // The colour maps are SRGB8_ALPHA8 textures: the sampler already returns filtered linear light.
    albedo *= textureGrad(uTex, tuv, gx, gy).rgb;
    rough *= textureGrad(uRoughTex, tuv, gx, gy).g;
    // Ground: the normal map fades out with distance (it is lost in the fog anyway) and is not even sampled once gone.
    float nw = uMode == 3 ? 1.0 - smoothstep(18.0, 34.0, dist) : 1.0;
    if (nw > 0.001) {
      vec3 mn = textureGrad(uNorm, tuv, gx, gy).xyz * 2.0 - 1.0;
      mn.xy *= uNormalScale * nw;
      n = perturb(n, vW, vec2(puv.x, -puv.y), mn);
    }
  }
  vec3 emissive = uEmissive;
  float outA = uAlpha;
  if (uMode == 3) {
#ifdef Q_ENV
    // Puddles: dark, glassy, flat water that mirrors the sky.
    float pn = sin(vW.x * .37 + sin(vW.z * .29) * 2.3) * sin(vW.z * .33 - sin(vW.x * .21) * 1.9) + .5 * sin(vW.x * 1.7 + vW.z * 1.3) * sin(vW.z * 1.9 - vW.x * 1.1);
    float pud = smoothstep(.55, .85, pn);
    albedo *= 1. - pud * .55;
    float wet = pud * .95;
    // Wet ground darkens slightly and tightens the GGX highlight; puddles flatten their normal.
    albedo *= 1.0 - wet * .16;
    rough = mix(rough, max(.055, rough * .30), wet);
    n = normalize(mix(n, vec3(0., 1., 0.), pud * .92));
#endif
  } else if (uMode == 4 && !branchSurface) {
    // Contact darkening and moss at the trunk foot, plus a soft wet-bark rim glint near the runner.
    float foot = 1. - smoothstep(.72, 2.8, vLY);
    float rootCrease = foot * (0.5 + 0.5 * sin(vW.x * 3.7 + vW.z * 2.9));
    albedo = mix(albedo, albedo * vec3(.70, 1.08, .68), foot * .48);
    albedo *= 1.0 - rootCrease * .12;
    albedo *= mix(.52, 1., smoothstep(.72, 2.4, vLY)) * mix(1., .72, smoothstep(10., 18., vLY));
    float near = 1. - smoothstep(4., 14., dist);
    float rim = pow(1. - abs(dot(n, v)), 3.);
    vec3 tint = mix(vec3(.18, .55, .35), vec3(.42, .26, .62), smoothstep(-.3, .3, sin(vLY * .35)));
    emissive += mix(tint, uRedRim, uRed) * rim * near * .22 * smoothstep(.6, 2., vLY) * mix(uLights, .8, uRed);
  } else if (uMode == 5) {
    // Purple-green shards of light catching the leaf undersides.
    float under = 1.0 - smoothstep(-.75, .15, n.y);
    float shard = .55 + .45 * sin(vW.x * .8 + sin(vW.z * .6) * 2.2) * sin(vW.z * .7 - sin(vW.x * .5) * 1.8);
    vec3 glowTint = mix(vec3(.16, .5, .3), vec3(.42, .25, .62), .5 + .5 * sin(vW.x * .23 + vW.z * .31));
    emissive += mix(glowTint, uRedRim, uRed) * under * shard * .3 * mix(uLights, .8, uRed);
  } else if (uMode == 6) {
    // Bushes: a soft silhouette rim so undergrowth reads against the dark floor.
    float prim = pow(1. - abs(dot(n, v)), 2.4);
    float pfar = smoothstep(3., 9., dist) * (1. - smoothstep(26., 40., dist));
    vec3 pTint = mix(vec3(.2, .55, .34), vec3(.5, .32, .7), .5 + .5 * sin(vW.x * .27 + vW.z * .19));
    emissive += mix(pTint, uRedRim, uRed) * prim * (.18 + .3 * pfar) * mix(uLights, .8, uRed);
  }
  // Christmas: snow on everything that faces up (the whole ground, the tops of the crowns, bushes and branches).
  if (uSnow > 0.001 && (uMode == 3 || uMode == 4 || uMode == 5 || uMode == 6)) {
    float up = uMode == 3 ? .86 : smoothstep(.12, .55, n.y) * (uMode == 4 ? .7 : .92);
    up *= uSnow;
    albedo = mix(albedo, vec3(.88, .93, 1.), up);
    rough = mix(rough, .7, up);
    emissive *= 1. - up * .7;
  }
  float alpha = pow(min(max(rough, 0.0525) + geometryRoughness, 1.0), 2.0);
  vec3 col = albedo / PI * (mix(uGroundC, uSky, n.y * 0.5 + 0.5) * uHemi);
  float sh = 1.0;
  vec3 keyL = normalize(uMoonDir);
  float poolCore = 0.0, poolHalo = 0.0, shSolid = 1.0;
#ifdef Q_SHADOW
  // Canopy blobs overlap by design, so they sample the shadow map from a point well above their own surface (outside
  // their own blob): they then only see shadows cast by other crowns and trunks, never self-shadow acne.
  // Foliage takes no map shadow: the crowns are the canopy top and stay in the light (saves the shadow lookups on the most overdrawn surface).
  if (uMode == 5) sh = 1.0;
  else sh = shadowAt(vW, n);
  shSolid = sh;
#endif
  // The foliage as a filter (see SUN_GAP_FN): world-fixed openings let the sun reach ground, trunks, bushes and the runner.
  // The crowns themselves are the canopy top and stay in the sun.
  // Trunks, bushes and rocks only dim a little under the foliage, so what you run past stays lit.
  // Ground: every beam ends in a light pool with a strong core that fades outwards; between the pools the floor is clearly dimmer.
  if (uMode == 3) {
    vec2 pl = sunPool(sunField(vW, keyL));
    float on = uShadowK * step(0.5, uShadowOn);
    poolCore = pl.x * on; poolHalo = pl.y * on;
    sh *= mix(1.0, mix(0.20, 1.0, pl.y) * (1.0 + 1.1 * pl.x), on);
  }
  else if (uMode != 5) sh *= mix(1.0, sunGap(vW, keyL, 0.30), 0.35 * uShadowK * step(0.5, uShadowOn));
  // Dappled, drifting light: patches of sun / moonlight wander over trunks, ground, bushes and leaves.
  float dapA = sin(vW.x * 0.9 + sin(vW.z * 0.7) * 1.6);   // static dapple: the light pools stay fixed in the world
  float dapB = sin(vW.z * 0.8 + sin(vW.x * 0.6) * 1.4);
  float dap = smoothstep(-0.55, 0.65, dapA * dapB);
  // Ground receives a stronger, broader dapple so the incoming key light reads as soft pools
  // between the trees. Keep foliage contrast unchanged to avoid washing out the canopy.
  if (uMode == 3) sh *= mix(0.90, 1.10, dap);
  else sh *= mix(0.6, 1.3, dap) * (uMode == 5 ? 0.7 : 1.0) + (uMode == 5 ? 0.3 : 0.0);
  if (uMode != 5) {
    vec2 cv = caveSun(vW, keyL);
    float lit = cv.y;
#ifdef Q_SHADOW
    // where the shadow map reaches, the roof's real geometry casts the light through its openings; the computed one is for beyond it
    vec4 cl = uLightVP0 * vec4(vW, 1.0);
    vec3 cq = cl.xyz / cl.w * 0.5 + 0.5;
    if (uShadowOn > 0.5 && cq.x > 0.01 && cq.x < 0.99 && cq.y > 0.01 && cq.y < 0.99 && cq.z < 1.0) lit = mix(lit, 1.0, uShadowK);
#endif
    sh *= lit; poolCore *= cv.y; poolHalo *= cv.y;
    albedo *= 1.0 - 0.45 * cv.x * (1.0 - cv.y);   // the deep parts are darker
  }
  if (uMode == 5) {
    // Foliage is translucent: wrapped diffuse on the lit side, and the light shining through leaves seen against it.
    vec3 leaf = albedo + vec3(.10, .22, .07) * 1.4;
    float knl = dot(n, keyL);
    float wrapD = clamp((knl + 0.45) / 1.45, 0.0, 1.0);
    float back = pow(clamp(dot(-v, keyL), 0.0, 1.0), 1.6) * clamp(0.65 - knl * 0.5, 0.0, 1.0);
    col += leaf / PI * uMoon * sh * (wrapD * 0.9 + back * 1.6);
  } else {
    // A modest ground-only irradiance lift makes sun/moon pools visible on the forest floor
    // without raising exposure or bleaching trunks and leaves.
    float keyBoost = (uMode == 3) ? 1.12 : 1.0;
    col += light(n, v, keyL, uMoon * sh * keyBoost, albedo, alpha);
    if (uMode == 3) {
      // Pool glow: strongest in the middle, fading to nothing at the rim; trunk / bush shadows (shSolid) still cut into it.
      float up = clamp(dot(n, keyL) * 0.5 + 0.5, 0.0, 1.0);
      col += albedo * uMoon * shSolid * (0.55 * poolHalo + 1.35 * poolCore) * (0.6 + 0.4 * up);
    }
  }
  vec3 tl = uLampPos - vW; float d = length(tl);
  // Medium and High soften the very near field, so a trunk next to the lamp no longer burns out to white.
  // (falloff() is exactly 0 beyond its cutoff, and the lamp is dark away from the start: the whole lighting model is skipped then, same picture)
  if (uLampI > 0.0 && d < 27.0) {
    vec3 lampIrr = uLampCol * (uLampI / max(pow(d, 1.6) + uLampSoft, 0.01)) * falloff(d, 27.0) * trunkShadow(4, uLampPos, vW);
    col += light(n, v, tl / max(d, 1e-3), lampIrr, albedo, alpha);
  }
  // A small, quality-tiered set of nearby pickups contributes coloured local illumination.
  // The fixed compile-time loop keeps GLES 3.0 work predictable; inactive slots have zero intensity.
  for (int i = 0; i < LOCAL_LIGHT_COUNT; ++i) {
    tl = uLocalPos[i].xyz - vW;
    d = length(tl);
    if (uLocalPos[i].w > 0.001 && d < uLocalColor[i].w) {   // (beyond its radius the light and its pool are exactly 0)
      float localAtten = (uLocalPos[i].w / max(d * d * 0.22 + 0.8, 0.01)) * falloff(d, uLocalColor[i].w);
      // Light stays low and is blocked by trunks: it no longer glows through a tree or lights the crowns far above.
      float gate = trunkShadow(i, uLocalPos[i].xyz, vW) * (1.0 - smoothstep(3.5, 8.5, vW.y - uLocalPos[i].y));
      localAtten *= gate;
      col += light(n, v, tl / max(d, 1e-3), uLocalColor[i].rgb * localAtten, albedo, alpha);
      if (uMode == 3) {
        // Ground pool under the light, like the beams of the sun: a bright core right below it that fades smoothly outwards.
        float hr = length(tl.xz) / max(uLocalColor[i].w * 0.62, 0.1);
        float halo = 1.0 - smoothstep(0.0, 1.0, hr); halo *= halo;
        float core = 1.0 - smoothstep(0.0, 0.42, hr); core *= core;
        col += albedo * uLocalColor[i].rgb * uLocalPos[i].w * gate * (0.30 * halo + 0.95 * core) * 0.45;
      }
    }
  }
#ifdef Q_ENV
  {
    // Cheap image-based specular: the sky/ground gradient mirrored by the surface (wet bark, puddles, leaves).
    vec3 rv = reflect(-v, n);
    vec3 env = mix(uGroundC, uSky, clamp(rv.y * 0.5 + 0.5, 0.0, 1.0)) * uHemi;
    float fr = pow(1.0 - clamp(dot(n, v), 0.0, 1.0), 5.0);
    float sm = 1.0 - min(rough + geometryRoughness * .65, 1.0);
    // Fresnel-weighted, roughness-filtered environment reflection. The sky/ground gradient
    // gives puddles a broad reflection while bark keeps a narrow, restrained wet glint.
    float envF = mix(.035, .72, fr);
    float envGain = sm * sm * (0.18 + 1.05 * fr);
    col += env * envF * envGain * 1.35;
  }
#endif
  // The pursuer light and the flood light are off almost all the time: skip their whole lighting model then.
  if (uRedI > 0.001) {
    tl = uRedPos - vW; d = length(tl);
    col += light(n, v, tl / max(d, 1e-3), uRedCol * (uRedI / max(pow(d, 1.1), 0.01)) * falloff(d, 70.0), albedo, alpha);
  }
  if (dot(uFloodCol, vec3(1.0)) > 0.001) col += light(n, v, normalize(uFloodDir), uFloodCol, albedo, alpha);
  o = vec4(finish(col + emissive, depth), outA);
}
"""

    val SHADOW_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=3) in vec4 iA;
layout(location=4) in vec4 iB;
layout(location=5) in vec4 iC;
layout(location=6) in vec4 iD;
uniform mat4 uLightVP;
uniform vec2 uCamXZ, uFade;
$WIND_FN
void main() {
  mat4 m = mat4(iA, iB, iC, iD);
  // Casters far from the runner shrink smoothly to nothing (about their own origin), so the finite edge of the generated
  // forest never makes a shadow, and with it a light beam, pop in or out; the light streams in over the edge instead.
  float f = 1.0 - smoothstep(uFade.x, uFade.y, distance(m[3].xz, uCamXZ));
  gl_Position = uLightVP * placeVertex(m, aPos * f);
}
"""

    val SHADOW_FS = """#version 300 es
precision mediump float;
void main() {}
"""

    /** The other world's sky, a full-screen triangle drawn first in the portal pass: gradient, the light's glow and disc, stars at night. */
    val PORTAL_SKY_VS = """#version 300 es
out vec2 vP;
void main() {
  vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
  vP = p * 2.0 - 1.0;
  gl_Position = vec4(vP, 1.0, 1.0);
}
"""
    val PORTAL_SKY_FS = """#version 300 es
precision highp float;
in vec2 vP;
uniform mat4 uInvVp; uniform vec3 uEye, uHorizon, uZenith, uLight, uLightCol;
uniform float uNight;
out vec4 o;
void main() {
  vec4 w = uInvVp * vec4(vP, 1.0, 1.0);
  vec3 d = normalize(w.xyz / w.w - uEye);
  d.y = -d.y;                                               // the other world is the ground-plane mirror of this one: its sky is below
  float h = d.y;                                            // the world's own up: this camera looks at it from below
  vec3 col = mix(uHorizon, uZenith, pow(clamp(h * 1.5, 0.0, 1.0), 0.55));
  float c = max(dot(d, normalize(uLight)), 0.0);
  col += uLightCol * (pow(c, 18.0) * 0.45 + pow(c, 220.0) * 0.8 + smoothstep(0.9985, 0.9996, c) * 1.6);
  vec3 sd = floor(d * 170.0);
  float star = step(0.9965, fract(sin(dot(sd, vec3(12.9898, 78.233, 37.719))) * 43758.5453));
  col += vec3(star) * uNight * smoothstep(0.05, 0.4, h);
  o = vec4(col, 1.0);
}
"""

    val SPRITE_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec2 aSize;
layout(location=2) in vec4 aCol;
layout(location=3) in float aGround;   // height of the centre above the ground (0 = no ground fade)
uniform mat4 uVP; uniform vec3 uRight, uUp, uCam, uFwd;
uniform float uFlat;   // 1: the sprite lies flat on the ground (horizontal quad) instead of facing the camera
out vec2 vUv; out vec4 vCol; out float vDepth; out float vFade; out float vWY; out float vGY; out float vSoft;
void main() {
  vec2 c = vec2(float(gl_VertexID & 1) * 2.0 - 1.0, float(gl_VertexID >> 1) * 2.0 - 1.0);
  vec3 w = uFlat > 0.5 ? aPos + vec3(c.x * aSize.x * 0.5, 0.0, c.y * aSize.y * 0.5)
                       : aPos + uRight * c.x * aSize.x * 0.5 + uUp * c.y * aSize.y * 0.5;
  vUv = vec2(c.x * 0.5 + 0.5, 0.5 - c.y * 0.5); vCol = aCol;
  // three.js sprites fog on the view depth of their centre.
  vDepth = dot(aPos - uCam, uFwd);
  // Passing through a light must not flash or pop: a sprite dissolves over its whole radius as the camera enters it
  // (and returns the same way on the far side).
  float nearR = uFlat > 0.5 ? 0.6 : clamp(aSize.x * 0.5, 0.3, 18.0);   // a patch on the ground does not dissolve as you run over it
  float nt = clamp((distance(uCam, aPos) - nearR * 0.12) / (nearR * 0.88), 0.0, 1.0);
  vFade = nt * nt * nt * (nt * (nt * 6.0 - 15.0) + 10.0);
  // Glows that reach into the ground fade out softly towards it instead of ending in a hard edge.
  vWY = w.y;
  vGY = aGround > 0.0 ? aPos.y - aGround : -1000.0;
  vSoft = clamp(aSize.x * 0.08, 0.25, 2.5);
  gl_Position = uVP * vec4(w, 1.0);
}
"""

    val SPRITE_FS = """#version 300 es
precision highp float;
in vec2 vUv; in vec4 vCol; in float vDepth; in float vFade; in float vWY; in float vGY; in float vSoft;
uniform sampler2D uTex;
uniform vec3 uFog;
uniform float uFogNear, uFogFar, uFogOn, uEncode;
out vec4 o;
// Fragment shaders are compiled independently: keep the sRGB encoder local to this shader.
vec3 linearToSrgb(vec3 c) {
  c = max(c, vec3(0.0));
  vec3 lo = c * 12.92;
  vec3 hi = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
  return vec3(
    c.r <= 0.0031308 ? lo.r : hi.r,
    c.g <= 0.0031308 ? lo.g : hi.g,
    c.b <= 0.0031308 ? lo.b : hi.b
  );
}
void main() {
  float a = texture(uTex, vUv).a * vCol.a * vFade * smoothstep(0.0, vSoft, vWY - vGY);
  vec3 col = vCol.rgb;
  // SpriteMaterial fogs by default; the glow clusters, spores and black-hole halos switch it off.
  col = mix(col, uFog, smoothstep(uFogNear, uFogFar, vDepth) * uFogOn);
  o = vec4(uEncode > 0.5 ? linearToSrgb(clamp(col, 0.0, 1.0)) : col, a);
}
"""

    /** The power-up sphere: a glass shell with slowly morphing, rippling veils inside (a few ray steps through the ball, no real particles). */
    val ORB_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNor;
layout(location=2) in vec2 aUv;
layout(location=3) in vec4 iA;
layout(location=4) in vec4 iB;
layout(location=5) in vec4 iC;
layout(location=6) in vec4 iD;
uniform mat4 uVP;
out vec3 vW; out vec3 vC; out float vR;
void main() {
  mat4 m = mat4(iA, iB, iC, iD);
  vec4 w = m * vec4(aPos, 1.0);
  vW = w.xyz; vC = m[3].xyz; vR = length(m[0].xyz);
  gl_Position = uVP * w;
}
"""

    val ORB_FS = """#version 300 es
precision highp float;
in vec3 vW; in vec3 vC; in float vR;
uniform vec3 uColor, uVeil, uCam, uFog;   // uColor: the glass; uVeil: the ripples inside it (one pair per orb, see Palette)
uniform float uT, uSteps, uGlow, uAlpha, uFade, uFogNear, uFogFar, uEncode;
uniform float uInk;   // 0 = the ripples only (the power-up orbs); 1 = black ink flows inside as well (the Follow orb)
out vec4 o;
vec3 linearToSrgb(vec3 c) {
  c = max(c, vec3(0.0));
  vec3 lo = c * 12.92;
  vec3 hi = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
  return vec3(c.r <= 0.0031308 ? lo.r : hi.r, c.g <= 0.0031308 ? lo.g : hi.g, c.b <= 0.0031308 ? lo.b : hi.b);
}
// A thin, rippling sheet: where a doubly domain-warped field crosses zero. The warp is what makes it flow and morph.
float veil(vec3 p, float t) {
  vec3 q = p * 1.8 + vec3(0.0, t * 0.35, t * 0.2);        // a steady drift on top, so the inside never stands still
  q += 0.7 * sin(q.yzx * 1.7 + vec3(t * 0.7, t * 0.5, t * 0.6));
  q += 0.5 * sin(q.zxy * 2.9 - vec3(t * 0.9, t * 0.6, t * 0.8));
  if (uSteps > 4.5) q += 0.22 * sin(q.xyz * 4.3 + vec3(t * 1.1, -t * 0.8, t * 0.9));   // a third, finer swirl: the veils get busier and cloudier (not on Low)
  float n = sin(q.x * 2.1 + sin(q.y * 1.9 + t * 0.4)) + sin(q.z * 2.3 + sin(q.x * 1.7 - t * 0.35));
  return exp(-n * n * 3.6);   // thin sheets with dark space between them, but wide enough for the few ray steps not to miss them
}
void main() {
  vec3 rd = normalize(vW - uCam);
  vec3 oc = uCam - vC;
  float b = dot(oc, rd);
  float disc = max(b * b - (dot(oc, oc) - vR * vR), 0.0);
  float sq = sqrt(disc);
  float t0 = max(-b - sq, 0.0), t1 = -b + sq;
  vec3 nrm = normalize(vW - vC);
  float t = (uT + dot(vC.xz, vec2(0.37, 0.61))) * 1.71;   // every sphere ripples out of step with the others; the whole flow runs ~1.7x faster
  float acc = 0.0;
  float accK = 0.0;   // the black ink: a second set of ripples, flowing with the first (only when uInk > 0)
  float n = max(uSteps, 1.0);
  // Each pixel starts its ray a little off the middle of the first step, so the few steps do not stack into visible layers.
  float jit = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) - 0.5;
  for (int i = 0; i < 8; i++) {
    if (float(i) >= n) break;
    vec3 p = (uCam + rd * (t0 + (float(i) + 0.5 + jit * 0.7) / n * (t1 - t0)) - vC) / vR;
    float r2 = dot(p, p);
    vec3 fixedP = p;                                          // the speckle is tied to the ball, not to the turning inside
    float c = cos(t * 0.26), s = sin(t * 0.26);
    p = vec3(c * p.x - s * p.z, p.y, s * p.x + c * p.z);   // the whole inside turns
    float c2 = cos(t * 0.17), s2 = sin(t * 0.17);
    p = vec3(p.x, c2 * p.y - s2 * p.z, s2 * p.y + c2 * p.z);   // and tumbles slowly around a second axis
    float g = fract(sin(dot(floor(fixedP * 14.0), vec3(12.9898, 78.233, 37.719))) * 43758.5453);
    float grain = mix(0.6, 1.4, g * g) * (0.8 + 0.2 * sin(t * 2.5 + g * 6.2832));   // each speck twinkles on its own beat, without sparkling from the turning
    float inside = 1.0 - smoothstep(0.55, 1.0, r2);
    acc += veil(p, t) * grain * inside;
    if (uInk > 0.0) accK += veil(p + vec3(3.7, 1.3, -2.1), t * 0.8 + 4.0) * inside;   // (no speckle: the ink's edge stays clean)
  }
  acc = clamp(acc / n * 3.2, 0.0, 1.0);
  float ink = uInk * smoothstep(0.30, 0.62, clamp(accK / n * 1.5, 0.0, 1.0));   // a soft ramp: feathered smoke edges, a solid black core
  float fr = pow(1.0 - abs(dot(nrm, -rd)), 2.5);
  // The ribbons: the orb's ripple colour (uVeil, neon lemon-yellow by default) where they are thin, going to white where they are dense.
  // A dark ripple colour (down to black) must stay dark: it does not go to white where dense, it is not lifted by the glass tint, and it absorbs light
  // (dk: 0 for a bright colour such as the lemon default, so those look exactly as before; 1 for black).
  float lum = max(uVeil.r, max(uVeil.g, uVeil.b));
  float dk = 1.0 - clamp(lum, 0.0, 1.0);
  vec3 veilCol = mix(uVeil, vec3(1.0), smoothstep(0.25, 0.9, acc) * lum);
  // The glass is filled with a richer, more saturated version of the orb's colour; the fill dims where a ribbon crosses it,
  // and the ribbons themselves stay bright (a little tinted), so the flow reads clearly against the colour.
  vec3 base = clamp(mix(vec3(dot(uColor, vec3(0.299, 0.587, 0.114))), uColor, 1.45), 0.0, 1.0);
  veilCol = mix(veilCol, mix(base, vec3(1.0), 0.55), 0.3 * lum);
  vec3 body = base * 0.5 * (1.0 - 0.6 * acc) * (1.0 - 0.95 * dk * acc);
  vec3 emit = (veilCol * acc * 1.6 + body + mix(base, vec3(1.0), 0.15) * fr * 0.9) * uGlow;
  float a = clamp(uAlpha * 0.9 + fr * 0.3 + acc * 0.2 + dk * acc * 0.6, 0.0, 0.97);   // a darker glass body, so the ribbons stand out of it
  emit *= 1.0 - ink; a = mix(a, 1.0, ink);                            // the ink is black and opaque
  emit *= uFade; a *= uFade;                                          // a picked-up orb fades out (premultiplied: both go down together)
  vec3 col = emit + base * 0.04 * a * (1.0 - ink);
  float f = smoothstep(uFogNear, uFogFar, distance(vW, uCam));
  col = mix(col, uFog * a, f);
  o = vec4(uEncode > 0.5 ? linearToSrgb(clamp(col, 0.0, 1.0)) : col, a);
}
"""

    val POST_VS = """#version 300 es
out vec2 vUv;
void main() {
  vec2 c = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
  vUv = c;
  gl_Position = vec4(c * 2.0 - 1.0, 0.0, 1.0);
}
"""

    /**
     * Port of the web build's ForestEffects pass (blur, glitch, lens, frost, shockwave rings, wormhole,
     * black hole, hue) plus what the browser did around it: the OutputPass (sRGB encode, here with a
     * triangular dither so the dark fog gradients never band) and the CSS glass panels (backdrop blur,
     * saturate, tint, drop shadow).
     */
    fun postFs(rings: Int, gap: Double, speed: Double, defines: String = ""): String {
        fun f(v: Double) = String.format(java.util.Locale.US, "%.3f", v)
        return """#version 300 es
precision highp float;
precision highp int;
#define RINGS $rings
#define GAP ${f(gap)}
#define WSPEED ${f(speed)}
#define RING_GLOW 0.28
$defines
precision highp sampler2D;
precision highp sampler2DShadow;
in vec2 vUv;
uniform sampler2D tDiffuse;
uniform sampler2D uBackdrop;
uniform float blur, glitch, frost, lens, wave, waveT, warp, flash, hue, time;
uniform float uBoostFx;   // the Boost orb's effect, 0..1: a sharp circle in the middle, a gently glitching edge (see below)
uniform float uSrcSrgb;
uniform float uSharpen;
uniform vec4 hole;
uniform vec4 gate;     // the survive gate: screen centre, radius, strength
uniform float gateSx;  // horizontal squash of the ring seen at an angle
uniform float reach[RINGS];
uniform vec2 resolution;
// Glass panels, in dp with the origin at the bottom left of the screen.
uniform vec2 uRootDp;
uniform vec4 uGlassRect[2];
uniform vec4 uGlassParam[2];   // x blur sigma (dp), y saturate, z shadow (0/1), w opacity
uniform float uGlassCount;
#ifdef Q_FULL
uniform sampler2D uBloom;
uniform float uTone, uExposure, uBloomK, uGrain, uChroma;
#endif
#ifdef Q_DEPTH
uniform sampler2D uDepth, uAO;
uniform vec2 uNF, uTanAspect;
uniform mat4 uInvVP, uVP;
uniform vec3 uCamPos, uMoonDir, uMoonCol;
uniform float uAoK, uShaftSteps, uShaftMax, uFogDens, uDofK, uFocus, uMotion;
// The beams are marched into a small target (a quarter of the pixels), filtered, and composited from it: uShaftTex holds the
// in-scattered light in rgb and the transmittance in a; uShaftLow is 1 when it holds this frame's beams.
uniform sampler2D uShaftTex;
uniform sampler2D uShaftZ;   // per beam texel: the (capped, linear) depth its beam was marched to
uniform vec2 uShaftTexel;
uniform float uShaftLow;
// Temporal accumulation of the beams: every frame marches with a different start offset (uShaftJit), and the result is blended
// with last frame's beams (uShaftHist, with the depth each texel belonged to in uShaftHistZ) reprojected through uPrevVP.
uniform sampler2D uShaftHist, uShaftHistZ;
uniform mat4 uPrevVP;
uniform float uShaftMode, uShaftHistOn, uShaftTemporal, uShaftJit;
#ifdef Q_SHAFTS
uniform mat4 uLightVP0;
uniform sampler2DShadow uShadowC0;
#endif
#endif
layout(location = 0) out vec4 o;
#if defined(Q_SHAFTBLUR) || defined(Q_SHAFTMARCH)
layout(location = 1) out vec4 oZ;   // the march and the resolve pass also write the depth their beams belong to
#endif
vec3 srgbToLinear(vec3 c) {
  vec3 lo = c / 12.92;
  vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));
  return vec3(
    c.r <= 0.04045 ? lo.r : hi.r,
    c.g <= 0.04045 ? lo.g : hi.g,
    c.b <= 0.04045 ? lo.b : hi.b
  );
}
vec3 linearToSrgb(vec3 c) {
  c = max(c, vec3(0.0));
  vec3 lo = c * 12.92;
  vec3 hi = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
  return vec3(
    c.r <= 0.0031308 ? lo.r : hi.r,
    c.g <= 0.0031308 ? lo.g : hi.g,
    c.b <= 0.0031308 ? lo.b : hi.b
  );
}
// The scene is linear HDR (or, on the RGBA8 fallback, gamma encoded); all effect maths runs in linear light.
vec3 tap(vec2 uv) {
  vec3 c = textureLod(tDiffuse, uv, 0.0).rgb;
  return uSrcSrgb > 0.5 ? srgbToLinear(c) : c;
}
vec3 sampleBlur(vec2 uv, float bl) {
  vec2 d = vec2(bl * 8.0) / resolution;
  return (tap(uv) * 4.0 + tap(uv + d) + tap(uv - d) + tap(uv + vec2(d.x, -d.y)) + tap(uv + vec2(-d.x, d.y))) / 8.0;
}
// Interleaved gradient noise: cheap, blue-ish, no visible pattern.
// Interleaved gradient noise: smooth and nearly invisible, fine for the +-1/255 final dither and the grain.
float ign(vec2 p) { return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715)))); }
// Per-pixel noise for the taps that AO, depth of field and the light shafts rotate: a plain 4x4 Bayer matrix. It is
// ordered, so it has no random part and no low-frequency clumps (a random shift per tile made visible grain), and all its
// energy sits at 4 px or finer, far from the long diagonal lattice of ign() that the lens warp bent into curved lines.
int bayer2(int x, int y) { return (2 * x) ^ (3 * y); }
float hpn(vec2 p) {
  ivec2 q = ivec2(floor(p));
  int cx = q.x & 3; int cy = q.y & 3;
  float b = float(4 * bayer2(cx & 1, cy & 1) + bayer2((cx >> 1) & 1, (cy >> 1) & 1));
  return (b + 0.5) / 16.0;
}
#ifdef Q_FULL
vec3 acesFit(vec3 x) { return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0); }
// Gentle highlight roll-off: bright lights bend towards white instead of clipping into flat blobs.
vec3 softShoulder(vec3 x) {
  vec3 over = max(x - 0.7, vec3(0.0));
  return min(x, vec3(0.7)) + 0.3 * (1.0 - exp(-over / 0.3));
}
#endif
#ifdef Q_DEPTH
float linZ(float d) { float z = d * 2.0 - 1.0; return 2.0 * uNF.x * uNF.y / ((uNF.y + uNF.x) - z * (uNF.y - uNF.x)); }
vec3 worldAt(vec2 uv, float d) { vec4 p = uInvVP * vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0); return p.xyz / p.w; }
// Circle of confusion: the far field blurs fully, the near field only gently (near canopy and bushes used to smear
// into ghost copies and stripes).
float cocOf(float z) {
  float c = abs(z - uFocus) / max(z, 0.5) * uDofK;
  if (z < uFocus) c *= 0.35;
  return clamp(c, 0.0, 1.0);
}
vec3 dofGather(vec2 uv, vec3 c0) {
  float asp = resolution.x / resolution.y;
  float z = linZ(texture(uDepth, uv).r);
  float coc = max(cocOf(z) - 0.05, 0.0);
  if (coc < 0.01) return c0;
  float rad = coc * 0.011;
  // The tap spiral is rotated per pixel: fixed taps echo bright and dark edges as regular copies and horizontal stripes,
  // a rotated spiral turns that into fine noise that the dither hides.
  float rot = hpn(gl_FragCoord.xy) * 6.2831853;
  vec3 acc = c0; float ws = 1.0;
  for (int i = 0; i < 12; i++) {
    float fi = (float(i) + 0.5) / 12.0;
    float a = float(i) * 2.39996323 + rot;
    vec2 suv = uv + vec2(cos(a), sin(a)) * sqrt(fi) * rad * vec2(1.0 / asp, 1.0);
    float sz = linZ(texture(uDepth, suv).r);
    float sc = cocOf(sz);
    float w = clamp(sc / max(coc, 0.01), 0.0, 1.0);
    acc += tap(suv) * w; ws += w;
  }
  return acc / ws;
}
#if defined(Q_SHAFTS) || defined(Q_SHAFTS_LITE)
$SUN_GAP_FN
float shadowMarch(vec3 wp) {
#ifdef Q_SHAFTS
  vec4 l = uLightVP0 * vec4(wp, 1.0);
  vec3 s = l.xyz / l.w * 0.5 + 0.5;
  // Fade the shadow pattern out towards its mean near the map's border, so the edge of the map never shows as a
  // moving line of light; beyond the border the beams are a steady average.
  vec2 e2 = min(s.xy, 1.0 - s.xy);
  float edge = smoothstep(0.0, 0.18, min(e2.x, e2.y));
  float v = (s.z < 1.0) ? texture(uShadowC0, vec3(clamp(s.xy, 0.0, 1.0), s.z)) : 1.0;
  // The solid parts shade through the map; the foliage lets the light in only through its world-fixed openings.
  float baseVis = mix(0.62, v, edge);
#else
  // No shadow map (Low, Medium): the beams are shaped by the world-fixed canopy openings alone, at a steady mean visibility
  // (LITE_VIS: tuning constant, the average the High beams settle to; trunks no longer cut into the beams).
  float baseVis = 0.80;
#endif
  // Keep the original shaft energy: the world-fixed canopy only modulates contrast around neutral,
  // instead of multiplying the whole beam by a dark foliage mask.
  float gap = sunGap(wp, normalize(uMoonDir), 0.08);
  // Soft, feathered beam edges; a stronger luminous core inside canopy openings.
  float beamCore = smoothstep(0.16, 0.82, gap);
  float foliage = mix(0.82, 1.52, beamCore);
  return baseVis * foliage;
}
// Light shafts: march the view ray through height fog, asking the shadow map where the moon reaches.
vec4 shaftTerm(vec2 uv, float d) {
  vec3 ro = uCamPos;
  vec3 rd = worldAt(uv, d) - ro;
  float len = length(rd);
  rd /= max(len, 1e-3);
  len = min(len, uShaftMax);
  int N = int(uShaftSteps);
  // The samples sit on planes that are fixed in the WORLD (equal spacing, anchored to the world, not to the camera), so as
  // the runner moves the sample points do not slide through the beams. Sliding samples are what made thin beams flicker,
  // swim and jump: with the old spacing (a function of the scene depth behind each pixel) every step moved every beam.
  float dtFix = uShaftMax / float(N);
  // Temporal mode: the offset changes every frame instead (and is averaged over frames), so no fixed layers are left in the beams.
  float ph = uShaftTemporal > 0.5 ? uShaftJit : fract(-dot(ro, rd) / dtFix);
  float j = hpn(gl_FragCoord.xy);   // static per-pixel offset over a whole step: the world anchor stays, the banding (dashed lines) goes
  float cosT = dot(rd, uMoonDir);
  float g = 0.64;   // tighter source lobe: clearer light origin, without turning shafts into hard cones
  float phase = (1.0 - g * g) / (12.566 * pow(max(1.0 + g * g - 2.0 * g * cosT, 0.12), 1.5));
  // The light is low and often off to the side: keep a floor under the forward lobe so the beams still glow when it is not dead ahead.
  phase = phase * 0.72 + 0.075;
  // Loop-invariant tint, computed once instead of in every step.
  vec3 shaftLum = vec3(dot(uMoonCol, vec3(0.2126, 0.7152, 0.0722)));
  vec3 shaftTint = mix(shaftLum, uMoonCol, 1.4);
  float T = 1.0; vec3 sc = vec3(0.0);
  for (int i = 0; i < 48; i++) {
    if (i >= N) break;
    float t = (float(i) + fract(ph + j)) * dtFix;
    if (t >= len) break;
    float seg = min(dtFix, len - t);
    vec3 p = ro + rd * t;
    float heightFog = exp(-max(p.y, 0.0) * 0.105);
    // The beams are static in the world: the canopy density does not move with time.
    float canopy = 0.8 + 0.2 * sin(p.x * 0.31 + p.z * 0.23) * sin(p.z * 0.27 - p.x * 0.17)
                 + 0.12 * sin(p.x * 0.9) * sin(p.z * 0.8);
    float dens = uFogDens * heightFog * canopy;
    float vis = shadowMarch(p);
    // A small ambient term keeps the beam visible at soft shadow edges without flattening contrast.
    // Saturate the time-of-day tint without simply washing the atmosphere brighter.
    vec3 inscatter = shaftTint * (phase * vis + 0.032) * dens * seg;
    sc += inscatter * T;
    T *= exp(-dens * seg * 0.58);
  }
  // Lift the integrated scattering rather than hardening the shadow mask: beams read clearly,
  // while their edges and distance still dissolve naturally into the forest fog.
  return vec4(sc * 1.82, T);
}
vec3 shafts(vec3 c, vec2 uv, float d) {
  vec4 s = shaftTerm(uv, d);
  return c * s.a + s.rgb;
}
#endif
// ---- Beams at a quarter of the pixels -------------------------------------------------------------------------------
// The march gives every pixel a different start offset from a 4x4 Bayer matrix (hpn), so over any 4x4 block all 16 offsets occur.
// Left as it is, that matrix shows as a fine lattice; averaged over exactly one 4x4 block it cancels, and what is left is the
// beam sampled 16 times as finely, with no lattice and no grain. The average is weighted by depth, so beams do not bleed over
// the edges of trunks. Depth is capped: beyond the beam length every distance looks the same.
float shaftZ(float d) { return min(linZ(d), 48.0); }
// The farthest raw depth in the scene pixels that one beam texel covers.
float shaftFarDepth(ivec2 pc) {
  ivec2 sd = textureSize(uDepth, 0);
  ivec2 b = ivec2(floor(vec2(pc) * vec2(sd) * uShaftTexel));
  ivec2 m = sd - 1;
  float a = texelFetch(uDepth, min(b, m), 0).r;
  float c = texelFetch(uDepth, min(b + ivec2(1, 0), m), 0).r;
  float d = texelFetch(uDepth, min(b + ivec2(0, 1), m), 0).r;
  float e = texelFetch(uDepth, min(b + ivec2(1, 1), m), 0).r;
  return max(max(a, c), max(d, e));
}
// How alike two depths are, by ratio (so a thin distant tree and the fog behind it, 20 m apart, still count as neighbours).
float shaftWeight(float za, float zb) { return exp(-2.5 * abs(log(za / zb))); }
// Re-expresses a beam value (rgb = in-scattered light, a = transmittance) measured for a ray that ends at depth zt as one for
// a ray that ends at depth zc along nearly the same direction: the optical depth scales with the length (T' = T^(zc/zt)) and the
// scattered light with the fog in front (1 - T). This is what lets a texel that belongs to the fog behind a thin trunk
// give the trunk its own, shorter beam, instead of the trunk being fogged with the wrong amount (dark, speckled).
vec4 shaftAtDepth(vec4 v, float zt, float zc) {
  float a = min(zt, uShaftMax); float b = min(zc, uShaftMax);
  float fogT = 1.0 - v.a;
  if (fogT < 0.02 || abs(a - b) < 0.04 * a) return v;
  float Tn = pow(max(v.a, 1e-3), clamp(b / a, 0.1, 8.0));
  return vec4(v.rgb * ((1.0 - Tn) / fogT), Tn);
}
// Pass 2 (target-sized): the depth-weighted 4x4 average of the marched beams.
vec4 shaftBlur() {
  ivec2 sz = textureSize(uShaftTex, 0);
  ivec2 pc = ivec2(gl_FragCoord.xy);
  float zc = texelFetch(uShaftZ, pc, 0).r;
  vec4 acc = vec4(0.0); float ws = 0.0;
  for (int j = -2; j <= 1; j++) {
    for (int i = -2; i <= 1; i++) {
      ivec2 p = clamp(pc + ivec2(i, j), ivec2(0), sz - 1);
      float zt = texelFetch(uShaftZ, p, 0).r;
      float w = shaftWeight(zt, zc) + 1e-4;
      acc += shaftAtDepth(texelFetch(uShaftTex, p, 0), zt, zc) * w; ws += w;
    }
  }
  return acc / ws;
}
// Pass 3 (target-sized): blend with last frame's beams. The previous frame's texel is found by projecting this texel's world
// point through last frame's matrix; it is used only if it saw a surface at about the same depth (so it never smears over
// edges that were hidden), and less the further it had to move (fast turns keep fewer old frames).
#ifdef Q_SHAFTBLUR
void shaftResolve() {
  ivec2 pc = ivec2(gl_FragCoord.xy);
  vec2 uv = (vec2(pc) + 0.5) * uShaftTexel;
  float dRaw = shaftFarDepth(pc);
  float zNow = texelFetch(uShaftZ, pc, 0).r;
  vec4 res = texelFetch(uShaftTex, pc, 0);
  if (uShaftHistOn > 0.5) {
    vec4 pcl = uPrevVP * vec4(worldAt(uv, dRaw), 1.0);
    if (pcl.w > 0.01) {
      vec2 puv = pcl.xy / pcl.w * 0.5 + 0.5;
      if (puv.x > 0.0 && puv.y > 0.0 && puv.x < 1.0 && puv.y < 1.0) {
        float zh = texture(uShaftHistZ, puv).r;
        float ok = shaftWeight(zh, min(pcl.w, 48.0));
        float disp = length(puv - uv) / uShaftTexel.x;
        float a = 0.9 * ok * ok / (1.0 + 0.12 * disp);
        res = mix(res, shaftAtDepth(texture(uShaftHist, puv), zh, zNow), a);
      }
    }
  }
  o = res;
  oZ = vec4(shaftZ(dRaw), 0.0, 0.0, 1.0);
}
#endif   // Q_SHAFTBLUR: oZ exists only in that program
// Pass 4 (scene resolution): bilinear upsample of the filtered beams, each of the four neighbours weighted by how close its
// depth is to this pixel's depth.
vec4 shaftUp(vec2 uv, float d) {
  ivec2 sz = textureSize(uShaftTex, 0);
  vec2 st = uv / uShaftTexel - 0.5;
  ivec2 p0 = ivec2(floor(st));
  vec2 f = st - vec2(p0);
  float zc = shaftZ(d);
  vec4 acc = vec4(0.0); float ws = 0.0;
  for (int j = 0; j < 2; j++) {
    for (int i = 0; i < 2; i++) {
      ivec2 p = clamp(p0 + ivec2(i, j), ivec2(0), sz - 1);
      float zt = texelFetch(uShaftZ, p, 0).r;
      float wb = (i == 0 ? 1.0 - f.x : f.x) * (j == 0 ? 1.0 - f.y : f.y);
      float w = wb * shaftWeight(zt, zc) + 1e-4;
      acc += shaftAtDepth(texelFetch(uShaftTex, p, 0), zt, zc) * w; ws += w;
    }
  }
  return acc / ws;
}
#endif
float sdRoundBox(vec2 p, vec2 half_, float r) {
  vec2 q = abs(p) - half_ + r;
  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}
// Gaussian-ish backdrop blur: golden-angle taps over a pre-filtered mip level.
vec3 backdrop(vec2 uv, float sigmaDp) {
  float ppd = resolution.y / uRootDp.y;                 // rendered pixels per dp
  float lod = max(0.0, log2(max(1.0, sigmaDp * ppd * 0.5)));
  vec2 sg = vec2(sigmaDp) / uRootDp;
  vec3 acc = vec3(0.0); float wsum = 0.0;
  for (int i = 0; i < 20; i++) {
    float fi = float(i) + 0.5;
    float r = sqrt(fi / 20.0) * 2.2;                    // in sigmas
    float a = fi * 2.39996323;
    vec2 off = vec2(cos(a), sin(a)) * r * sg;
    float w = exp(-0.5 * r * r);
    vec3 c = textureLod(uBackdrop, clamp(uv + off, vec2(0.002), vec2(0.998)), lod).rgb;
    acc += (uSrcSrgb > 0.5 ? srgbToLinear(c) : c) * w; wsum += w;
  }
  return acc / wsum;
}
void main() {
#if defined(Q_SHAFTMARCH) && (defined(Q_SHAFTS) || defined(Q_SHAFTS_LITE))
  {
    // Pass 1: the march, into the small target, to the FARTHEST depth under the texel. The beam of a nearer pixel in the same
    // texel (the edge of a thin trunk) is then a prefix of this one and can be scaled down from it (shaftAtDepth); the other way
    // round, the part of the beam behind the trunk would be missing and the background there would show through dark.
    ivec2 pc = ivec2(gl_FragCoord.xy);
    float dFar = shaftFarDepth(pc);
    o = shaftTerm((vec2(pc) + 0.5) * uShaftTexel, dFar);
    oZ = vec4(shaftZ(dFar), 0.0, 0.0, 1.0);
    return;
  }
#endif
#if defined(Q_SHAFTBLUR) && defined(Q_DEPTH)
  if (uShaftMode > 0.5) shaftResolve(); else o = shaftBlur();
  return;
#endif
  vec2 d = vUv - 0.5;
  float asp = resolution.x / resolution.y;
  vec2 q = d * vec2(asp, 1.0);
  float r = length(q);
  if (warp > 0.001) {
    vec2 sway = vec2(sin(q.y * 4.2 + time * 1.1) + 0.6 * sin(q.y * 9.0 + time * 1.9 + q.x * 3.0), cos(q.x * 3.6 - time * 0.9) + 0.6 * cos(q.x * 8.0 + time * 1.6 - q.y * 2.5));
    q += sway * warp * 0.011;
    q *= 1.0 + warp * 0.025 * sin(time * 1.3);
    d = vec2(q.x / asp, q.y);
  }
  float hring = 0.0;
  if (hole.w > 0.001) {
    vec2 hq = (hole.xy - 0.5) * vec2(asp, 1.0);
    vec2 dh = q - hq;
    float rh = max(length(dh), 0.0001);
    float rs = hole.z;
    float pull = hole.w * 1.15 * rs * pow(rs / rh, 1.5);
    float tw = hole.w * 1.1 * exp(-rh / (rs * 2.6));
    vec2 dd = mat2(cos(tw), -sin(tw), sin(tw), cos(tw)) * dh;
    vec2 src = hq + dd * max(0.0, 1.0 - pull / rh);
    q = src; d = vec2(q.x / asp, q.y);
    hring = exp(-pow((rh - rs * 1.15) / (rs * 0.3), 2.0)) * hole.w;
  }
  // Lens inside the survive gate: the middle of the ring is magnified, and the effect dies out smoothly at the ring itself,
  // so nothing outside the ring moves and there is no seam.
  if (gate.w > 0.001) {
    vec2 gq = (gate.xy - 0.5) * vec2(asp, 1.0);
    vec2 dg = q - gq;
    vec2 pg = vec2(dg.x / max(gateSx, 0.05), dg.y) / gate.z;
    float rr2 = dot(pg, pg);
    if (rr2 < 1.0) {
      float k = 1.0 - gate.w * (1.0 - rr2) * (1.0 - rr2 * 0.35);
      q = gq + dg * k;
      d = vec2(q.x / asp, q.y);
    }
  }
  // The elastic fisheye zooms in towards the middle instead of pulling in what lies outside the picture (no edge smear).
  float lensEdge = (asp * 0.5) * (asp * 0.5) + 0.25;
  float lensK = (1.0 + lens * dot(q, q) * 1.6) / max(1.0, 1.0 + lens * lensEdge * 1.6);
  vec2 base = 0.5 + d * lensK;
  float w = 0.0;
  for (int i = 0; i < RINGS; i++) {
    float a = waveT - float(i) * GAP;
    float rc = reach[i];
    float life = rc / WSPEED;
    if (a > 0.0 && a < life) {
      float p = a / life;
      float r0 = 1.25 * 3.0 / (3.0 + p * rc);
      float e = (r - r0) / (0.03 + 0.11 * r0);
      w += exp(-e * e * 0.7) * smoothstep(0.0, 0.1, p) * (1.0 - smoothstep(0.6, 1.0, p));
    }
  }
  w = min(1.0, w) * wave;
  base += q / max(r, 0.001) * w * 0.008 * vec2(1.0 / asp, 1.0);
  vec2 uv = base;
  // The Boost orb: the middle of the screen (a regular circle, BOOST_R0 screen heights across at its sharpest) stays sharp and clear, and the
  // glitch's colour split and a trace of blur come in from there to the screen's edge. Nothing is computed while the effect is off.
  float gl = glitch, bl = blur;
  if (uBoostFx > 0.001) {
    float edgeK = uBoostFx * smoothstep(0.20, 0.50, length(vec2((vUv.x - 0.5) * asp, vUv.y - 0.5)));
    gl += edgeK * 1.6; bl += edgeK * 0.14;   // the very glitch of a tree hit (the purple/green colour split below, no wave), at the edge, at ~90 % of a hit's peak (1.8)
  }
  vec3 c;
  if (bl < 0.001 && gl < 0.001) {
    c = tap(uv);
  } else {
    c = sampleBlur(uv, bl);
    if (gl >= 0.001) {
      // Colour split: a purple copy to one side, a green copy to the other, taken from the sharp picture (not the blur, which
      // used to smear the split away). Smooth offset only - no row tearing / pixel glitch.
      float gk = min(gl, 1.8);
      vec2 sp = vec2(gk * 0.022, gk * 0.004);
      vec3 pu = tap(uv + sp), gr = tap(uv - sp);
      vec3 sharp = vec3(pu.r, gr.g, pu.b);
      c = mix(c, sharp, min(gk * 0.9, 0.9));
      c += (vec3(0.55, 0.12, 0.85) * max(pu.r - c.r, 0.0) + vec3(0.1, 0.8, 0.35) * max(gr.g - c.g, 0.0)) * min(gk, 1.5) * 0.6;
    }
  }
#ifdef Q_FULL
  if (uChroma > 0.0 && blur < 0.001 && glitch < 0.001) {
    vec2 off = (uv - 0.5) * uChroma * dot(q, q) * 2.0;
    c.r = tap(uv + off).r; c.b = tap(uv - off).b;
  }
#endif
#ifdef Q_PREPASS
  // Run the expensive depth-of-field gather and volumetric ray march at scene resolution.
  if (uDofK > 0.001) c = dofGather(uv, c);
  float preDepth = texture(uDepth, uv).r;
  if (uShaftLow > 0.5) {
    vec4 s = shaftUp(uv, preDepth);
    c = c * s.a + s.rgb;
  }
#if defined(Q_SHAFTS) || defined(Q_SHAFTS_LITE)
  else if (uShaftSteps > 0.5) c = shafts(c, uv, preDepth);   // fallback: march here, as before
#endif
  o = vec4(c, 1.0);
  return;
#else
#ifdef Q_DEPTH
  if (uMotion > 0.001) {
    vec3 acc = c;
    for (int i = 1; i < 6; i++) acc += tap(uv + (0.5 - uv) * uMotion * float(i) / 5.0);
    c = acc / 6.0;
  }
  if (uDofK > 0.001) c = dofGather(uv, c);
#endif
  if (uSharpen > 0.001) {
    // Detail recovery at one render pixel: bark, edges and leaves gain definition. The boost is capped relative to the
    // pixel, so bright lights get no halo, and it fades out while the menu blurs the picture.
    vec2 px = 1.0 / resolution;
    vec3 around = (tap(uv + vec2(px.x, 0.0)) + tap(uv - vec2(px.x, 0.0))
                 + tap(uv + vec2(0.0, px.y)) + tap(uv - vec2(0.0, px.y))) * 0.25;
    vec3 detail = clamp(c - around, -abs(c) * 0.4 - 0.03, abs(c) * 0.4 + 0.03);
    c = max(c + detail * uSharpen * (1.0 - clamp(blur, 0.0, 1.0)), vec3(0.0));
  }
  float vignette = 1.0 - smoothstep(0.28, 0.78, length(vUv - 0.5));
  c *= mix(0.46, 1.0, vignette);
  float cold = dot(c, vec3(0.3, 0.55, 0.15));
  c = mix(c, mix(vec3(cold), c, 0.55) * vec3(0.78, 0.95, 1.18), frost * 0.7);
  float rim = smoothstep(0.3, 0.8, length(vUv - 0.5));
  float crystal = pow(max(0.0, sin(vUv.x * 210.0 + time * 0.4) * sin(vUv.y * 190.0 - time * 0.3)), 14.0);
  c += vec3(0.55, 0.8, 1.0) * frost * (rim * 0.16 + rim * crystal * 0.5);
  c += (vec3(0.6, 0.25, 1.0) * w * 0.4 + vec3(0.85, 0.7, 1.0) * pow(w, 3.0) * 0.1) * RING_GLOW;
  c += vec3(0.78, 0.5, 1.0) * hring * 0.16;
#ifdef Q_DEPTH
  {
    float dd0 = texture(uDepth, uv).r;
    if (uAoK > 0.0) c *= mix(1.0, texture(uAO, vUv).r, uAoK);
#if defined(Q_SHAFTS) || defined(Q_SHAFTS_LITE)
    if (uShaftSteps > 0.5) c = shafts(c, uv, dd0);
#endif
  }
#endif
#ifdef Q_FULL
  c += texture(uBloom, vUv).rgb * uBloomK;
#endif
  c = mix(c, c * vec3(0.88, 0.78, 1.18) + vec3(0.0, 0.015, 0.04), warp * 0.3);
  c *= 1.0 - warp * 0.1 * (0.5 + 0.5 * sin(time * 2.0));
  if (abs(hue) > 0.001) {
    vec3 k = vec3(0.57735);
    float ch = cos(hue), sh = sin(hue);
    c = max(c * ch + cross(k, c) * sh + k * dot(k, c) * (1.0 - ch), vec3(0.0));
  }
  c += vec3(0.82, 0.64, 1.0) * flash;
#ifdef Q_FULL
  c = mix(softShoulder(c), acesFit(c * uExposure), uTone);
  // Restrained film grade: preserve natural greens while giving highlights a faint warmth
  // and keeping deep forest shadows slightly cool. Applied in linear light, before sRGB output.
  float gradeLum = dot(c, vec3(0.2126, 0.7152, 0.0722));
  float shadowGrade = 1.0 - smoothstep(0.08, 0.42, gradeLum);
  float highlightGrade = smoothstep(0.55, 0.95, gradeLum);
  c *= vec3(1.0 - 0.008 * shadowGrade + 0.012 * highlightGrade,
            1.0 + 0.002 * shadowGrade + 0.004 * highlightGrade,
            1.0 + 0.012 * shadowGrade - 0.010 * highlightGrade);
  float gradedLum = dot(c, vec3(0.2126, 0.7152, 0.0722));
  c = mix(vec3(gradedLum), c, 1.075);
  c = (c - 0.18) * 1.045 + 0.18;
#endif
  // OutputPass: linear -> sRGB. From here on the picture is gamma encoded, like the browser's compositor.
  vec3 outS = linearToSrgb(clamp(c, 0.0, 1.0));

  // CSS glass panels: backdrop-filter blur + saturate, translucent tint, 1px inset highlight, soft drop shadow.
  if (uGlassCount > 0.5) {
    vec2 dp = vUv * uRootDp;
    float vig = mix(0.46, 1.0, vignette);
    for (int i = 0; i < 2; i++) {
      if (float(i) >= uGlassCount) break;
      vec4 rc = uGlassRect[i]; vec4 pr = uGlassParam[i];
      vec2 ctr = (rc.xy + rc.zw) * 0.5; vec2 hs = (rc.zw - rc.xy) * 0.5;
      float sd = sdRoundBox(dp - ctr, hs, 10.0);
      float op = pr.w;
      if (pr.z > 0.5) {
        // box-shadow: 0 16px 70px oklch(0.12 0.01 290 / 0.35), only outside the box.
        float sds = sdRoundBox(dp - ctr + vec2(0.0, 16.0), hs, 10.0);
        float cov = 1.0 - smoothstep(-35.0, 35.0, sds);
        outS = mix(outS, vec3(0.022, 0.0207, 0.0347), 0.35 * cov * op * smoothstep(-0.5, 0.5, sd));
      }
      float inside = 1.0 - smoothstep(-0.5, 0.5, sd);
      if (inside > 0.0) {
        vec3 bl = backdrop(vUv, pr.x) * vig;
#ifdef Q_FULL
        bl = mix(softShoulder(bl), acesFit(bl * uExposure), uTone);
#endif
        vec3 bs = linearToSrgb(clamp(bl, 0.0, 1.0));
        float lum = dot(bs, vec3(0.213, 0.715, 0.072));
        bs = mix(vec3(lum), bs, pr.y);                                   // saturate()
        // One body colour for the whole surface, taken from what is on screen behind the panel (a wide blur of its surroundings, the same
        // for every pixel of the panel): the hue of the scene pulled down to a dark body. The picture shows through it, blurred, but
        // the light text on top always has the same contrast: the panel's luma is capped (about 7:1 for the text, 4.8:1 for the muted).
        vec3 mc = backdrop(ctr / uRootDp, 70.0) * vig;
#ifdef Q_FULL
        mc = mix(softShoulder(mc), acesFit(mc * uExposure), uTone);
#endif
        vec3 ms = linearToSrgb(clamp(mc, 0.0, 1.0));
        float ml = dot(ms, vec3(0.213, 0.715, 0.072));
        vec3 body = clamp(ms * (mix(0.11, 0.22, smoothstep(0.0, 0.7, ml)) / max(ml, 0.02)), 0.0, 1.0);
        bs = mix(bs, body, 0.68);
        float bodyLum = dot(bs, vec3(0.213, 0.715, 0.072));
        bs *= min(1.0, 0.25 / max(bodyLum, 1e-4));                       // readability: never brighter than this, whatever is behind
        float fromTop = (rc.w - dp.y);
        float line = smoothstep(0.5, 1.5, fromTop) * (1.0 - smoothstep(1.5, 2.5, fromTop));
        bs = mix(bs, vec3(1.0), 0.1 * line);                             // inset 0 1px 0 oklch(1 0 0 / 0.1)
        outS = mix(outS, bs, inside * op);
      }
    }
  }
  // Triangular-PDF dither, one 8-bit step: removes banding in the dark gradients.
  vec2 fc = gl_FragCoord.xy + vec2(fract(time * 7.13) * 31.0, fract(time * 3.77) * 17.0);
  float dn = (ign(fc) + ign(fc + vec2(5.3, 11.7)) - 1.0) / 255.0;
#ifdef Q_FULL
  dn += (ign(fc * 1.37 + vec2(time * 61.0, 0.0)) - 0.5) * uGrain;
#endif
  o = vec4(clamp(outS + dn, 0.0, 1.0), 1.0);
#endif
}
"""
    }

    /** Half-resolution screen-space ambient occlusion from the resolved depth. */
    const val SSAO_FS = """#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
uniform sampler2D uDepth;
uniform mat4 uProj;
uniform vec2 uNF, uTanAspect, uTexel;
uniform float uRadius;
out vec4 o;
// Interleaved gradient noise: smooth and nearly invisible, fine for the +-1/255 final dither and the grain.
float ign(vec2 p) { return fract(52.9829189 * fract(dot(p, vec2(0.06711056, 0.00583715)))); }
// Per-pixel noise for the taps that AO, depth of field and the light shafts rotate: a plain 4x4 Bayer matrix. It is
// ordered, so it has no random part and no low-frequency clumps (a random shift per tile made visible grain), and all its
// energy sits at 4 px or finer, far from the long diagonal lattice of ign() that the lens warp bent into curved lines.
int bayer2(int x, int y) { return (2 * x) ^ (3 * y); }
float hpn(vec2 p) {
  ivec2 q = ivec2(floor(p));
  int cx = q.x & 3; int cy = q.y & 3;
  float b = float(4 * bayer2(cx & 1, cy & 1) + bayer2((cx >> 1) & 1, (cy >> 1) & 1));
  return (b + 0.5) / 16.0;
}
float linZ(float d) { float z = d * 2.0 - 1.0; return 2.0 * uNF.x * uNF.y / ((uNF.y + uNF.x) - z * (uNF.y - uNF.x)); }
vec3 vpos(vec2 uv) { float z = linZ(texture(uDepth, uv).r); return vec3((uv * 2.0 - 1.0) * uTanAspect * z, -z); }
void main() {
  vec3 p = vpos(vUv);
  if (-p.z > 70.0) { o = vec4(1.0); return; }
  vec3 px = vpos(vUv + vec2(uTexel.x, 0.0)), nx = vpos(vUv - vec2(uTexel.x, 0.0));
  vec3 py = vpos(vUv + vec2(0.0, uTexel.y)), ny = vpos(vUv - vec2(0.0, uTexel.y));
  vec3 dx = abs(px.z - p.z) < abs(nx.z - p.z) ? px - p : p - nx;
  vec3 dy = abs(py.z - p.z) < abs(ny.z - p.z) ? py - p : p - ny;
  vec3 n = normalize(cross(dx, dy));
  if (dot(n, -p) < 0.0) n = -n;
  vec3 tn = normalize(abs(n.x) > 0.9 ? cross(n, vec3(0.0, 1.0, 0.0)) : cross(n, vec3(1.0, 0.0, 0.0)));
  vec3 bn = cross(n, tn);
  float ang = hpn(gl_FragCoord.xy) * 6.2831853;
  float occ = 0.0;
  for (int i = 0; i < SSAO_N; i++) {
    float fi = (float(i) + 0.5) / float(SSAO_N);
    float a = ang + float(i) * 2.399963;
    float zz = fi; float rr = sqrt(1.0 - zz * zz);
    vec3 d = tn * (cos(a) * rr) + bn * (sin(a) * rr) + n * zz;
    // Even radial spacing avoids clustering taps into narrow concentric bands.
    // Same 8 samples and texture-fetch count; removes the extra radial multiply.
    vec3 sp = p + d * (uRadius * mix(0.2, 1.0, fi));
    vec4 pp = uProj * vec4(sp, 1.0);
    vec2 suv = pp.xy / pp.w * 0.5 + 0.5;
    float sd = vpos(suv).z;
    float range = smoothstep(0.0, 1.0, uRadius / max(abs(p.z - sd), 1e-3));
    float hit = sd >= sp.z + 0.025 ? 1.0 : 0.0;
    // Bias the kernel toward short distances: roots, stones and ground contacts get
    // a readable local crease, while broad distant forms remain softly lit.
    occ += hit * range * mix(1.18, 0.78, fi);
  }
  float ao = 1.0 - occ / float(SSAO_N);
  // Surfaces seen at a grazing angle (flat canopy undersides, the ground far away) have a noisy depth-derived normal:
  // the hemisphere then flips from row to row and prints horizontal stripes. Fade the occlusion out there.
  float facing = abs(dot(n, normalize(-p)));
  ao = mix(1.0, ao, smoothstep(0.1, 0.35, facing));
  o = vec4(vec3(pow(clamp(ao, 0.0, 1.0), 1.78)), 1.0);
}
"""

    /** Depth-aware blur of the raw occlusion. */
    const val AO_BLUR_FS = """#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
uniform sampler2D uAoIn, uDepth;
uniform vec2 uTexel;
out vec4 o;
void main() {
  float d0 = texture(uDepth, vUv).r;
  float sum = 0.0, ws = 0.0;
  for (int i = -2; i <= 2; i++) for (int j = -2; j <= 2; j++) {
    vec2 uv = vUv + vec2(float(i), float(j)) * uTexel;
    // Compare depths relatively (1 - d is proportional to 1/z). The old fixed threshold on the non-linear depth blurred
    // only along rows wherever the depth changes from row to row (canopy undersides, the ground at a grazing angle),
    // so the row-to-row noise of the occlusion survived as horizontal stripes. Now such surfaces blur in every direction
    // and only real depth edges stop the blur.
    float di = texture(uDepth, uv).r;
    float w = exp(-abs(log(max(1.0 - di, 1e-6) / max(1.0 - d0, 1e-6))) * 12.0);
    sum += texture(uAoIn, uv).r * w; ws += w;
  }
  o = vec4(vec3(sum / max(ws, 1e-4)), 1.0);
}
"""

    /** Bloom downsample (first level also thresholds with a soft knee and a Karis average). */
    const val BLOOM_DOWN_FS = """#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
uniform sampler2D uSrc;
uniform vec2 uTexel;
uniform float uPre, uThreshold;
out vec4 o;
vec3 s(vec2 uv) { return textureLod(uSrc, uv, 0.0).rgb; }
void main() {
  vec2 t = uTexel;
  vec3 a = s(vUv + t * vec2(-1.0, -1.0)), b = s(vUv + t * vec2(1.0, -1.0));
  vec3 c = s(vUv + t * vec2(-1.0, 1.0)), d = s(vUv + t * vec2(1.0, 1.0));
  vec3 r;
  if (uPre > 0.5) {
    float wa = 1.0 / (1.0 + dot(a, vec3(0.3, 0.55, 0.15))), wb = 1.0 / (1.0 + dot(b, vec3(0.3, 0.55, 0.15)));
    float wc = 1.0 / (1.0 + dot(c, vec3(0.3, 0.55, 0.15))), wd = 1.0 / (1.0 + dot(d, vec3(0.3, 0.55, 0.15)));
    r = (a * wa + b * wb + c * wc + d * wd) / (wa + wb + wc + wd);
    float br = max(r.r, max(r.g, r.b));
    float knee = uThreshold * 0.5;
    float soft = clamp(br - uThreshold + knee, 0.0, 2.0 * knee);
    soft = soft * soft / (4.0 * knee + 1e-4);
    r *= max(soft, br - uThreshold) / max(br, 1e-4);
  } else {
    r = (a + b + c + d + s(vUv) * 4.0) / 8.0;
  }
  o = vec4(min(r, vec3(60000.0)), 1.0);
}
"""

    /** Bloom upsample: 9-tap tent, added onto the next larger level. */
    const val BLOOM_UP_FS = """#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
uniform sampler2D uSrc;
uniform vec2 uTexel;
out vec4 o;
vec3 s(vec2 uv) { return textureLod(uSrc, uv, 0.0).rgb; }
void main() {
  vec2 t = uTexel;
  vec3 r = s(vUv) * 4.0
    + (s(vUv + vec2(t.x, 0.0)) + s(vUv - vec2(t.x, 0.0)) + s(vUv + vec2(0.0, t.y)) + s(vUv - vec2(0.0, t.y))) * 2.0
    + s(vUv + t) + s(vUv - t) + s(vUv + vec2(t.x, -t.y)) + s(vUv + vec2(-t.x, t.y));
  o = vec4(r / 16.0 * 0.72, 1.0);
}
"""
}
