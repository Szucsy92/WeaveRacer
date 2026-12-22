/*
 * Weave Racer - gl/CourseShaders.kt
 * The Visual Environment System's shaders: the ground and the solids share ONE material (so rock runs on from a hillside into a cave's vault without a seam),
 * the sky, the water and the falls, the glass, the marks on the way, the crystals and the far trees. The ground's height comes from the baked grid
 * itself ([com.weaveracer.game.world.Terrain]) as a texture, texel by texel: there is no height formula in any shader.
 */
package com.weaveracer.game.gl

object CourseShaders {
    /** The ground's vertices: a chunk of the grid per instance, its heights fetched from the grid. A skirt hangs from its edges, so neighbours of another detail never gape. */
    const val CHUNK_HEAD = """#version 300 es
precision highp float; precision highp sampler2D;
layout(location=0) in vec3 aNode;    // steps along x, along z; 1 on the skirt
layout(location=1) in vec4 iChunk;   // the chunk's first node (x, z), how many nodes a step takes, 0
uniform mat4 uVP;
uniform sampler2D uHeight; uniform sampler2D uLook;
uniform vec4 uGrid;                  // where node (0, 0) is, the step (m), 0
uniform vec2 uNodes;                 // how many nodes there are
float hAt(ivec2 p) { return texelFetch(uHeight, clamp(p, ivec2(0), ivec2(uNodes) - 1), 0).r; }
"""
    val TERRAIN_VS = CHUNK_HEAD + """
centroid out vec3 vN; centroid out vec3 vW; centroid out vec4 vLook; centroid out float vAlong;
void main() {
  ivec2 p = ivec2(iChunk.xy + aNode.xy * iChunk.z + 0.5); int d = int(iChunk.z);
  float h = hAt(p);
  vN = normalize(vec3(hAt(p - ivec2(d, 0)) - hAt(p + ivec2(d, 0)), 2.0 * uGrid.z * iChunk.z, hAt(p - ivec2(0, d)) - hAt(p + ivec2(0, d))));
  vW = vec3(uGrid.x + float(p.x) * uGrid.z, h - aNode.z * 4.0 * iChunk.z, uGrid.y + float(p.y) * uGrid.z);
  vLook = texelFetch(uLook, clamp(p, ivec2(0), ivec2(uNodes) - 1), 0); vLook.x *= 2.0; vAlong = 0.0;
  gl_Position = uVP * vec4(vW, 1.0);
}
"""
    /** The same ground for the element viewer's lit shader (Shaders.LIT_FS, mode 3). */
    val VIEWER_VS = CHUNK_HEAD + """
out vec3 vN; out vec3 vW; out vec2 vUv; out float vLY;
void main() {
  ivec2 p = ivec2(iChunk.xy + aNode.xy * iChunk.z + 0.5); int d = int(iChunk.z);
  vN = normalize(vec3(hAt(p - ivec2(d, 0)) - hAt(p + ivec2(d, 0)), 2.0 * uGrid.z * iChunk.z, hAt(p - ivec2(0, d)) - hAt(p + ivec2(0, d))));
  vW = vec3(uGrid.x + float(p.x) * uGrid.z, hAt(p) - aNode.z * 4.0 * iChunk.z, uGrid.y + float(p.y) * uGrid.z);
  vUv = vW.xz / 4.5; vLY = 0.0;
  gl_Position = uVP * vec4(vW, 1.0);
}
"""
    val SOLID_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNor;
layout(location=2) in vec3 aData;   // across the way (1 = its edge), along it (m), how dark
uniform mat4 uVP;
centroid out vec3 vN; centroid out vec3 vW; centroid out vec4 vLook; centroid out float vAlong;
void main() {
  vN = aNor; vW = aPos; vLook = vec4(aData.x, aData.z, 1.0 - smoothstep(0.55, 1.25, aData.x), 0.35); vAlong = aData.y;
  gl_Position = uVP * vec4(aPos, 1.0);
}
"""

    /** What every course shader shares: the light, the air. */
    private const val COMMON = """
uniform vec3 uCam, uFog, uSky, uGroundC, uMoonDir, uMoon, uLampPos, uLampCol, uSunGlow;
uniform float uFogNear, uFogFar, uHemi, uLampI, uTime, uEncode, uLights;
uniform vec4 uWater;      // a lake: middle x, z, radius, level (radius 0: none)
vec3 linearToSrgb(vec3 c) { c = max(c, vec3(0.0)); return mix(c * 12.92, 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c)); }
// How far (m) the look from the eye to w goes through the lake. (A pipe's inside is dry, but what is behind its glass is not.)
float wetWay(vec3 w) {
  if (uWater.z <= 0.0) return 0.0;
  float a = uWater.w - uCam.y, b = uWater.w - w.y;               // over 0: under the surface
  if (a <= 0.0 && b <= 0.0) return 0.0;
  if (min(distance(w.xz, uWater.xy), distance(uCam.xz, uWater.xy)) > uWater.z) return 0.0;
  float part = a > 0.0 && b > 0.0 ? 1.0 : max(a, b) / (abs(a) + abs(b));
  return min(distance(w, uCam) * part, 240.0);
}
vec3 lakeCol() { return (vec3(0.006, 0.105, 0.135) + uSky * vec3(0.02, 0.10, 0.10)) * (0.16 + uHemi * 0.80); }
// The air: clear near, then the horizon's colour, warmer towards the sun, thicker down in the valleys. Under a lake it is the water.
vec3 air(vec3 col, vec3 w) {
  vec3 d = w - uCam; float r = length(d); d /= max(r, 1e-3);
  float f = smoothstep(uFogNear, uFogFar, r); f = f * (0.55 + 0.45 * f);
  float glow = pow(max(dot(d, normalize(uMoonDir)), 0.0), 7.0);
  col = mix(col, uFog + uSunGlow * glow, f);
  float k = 1.0 - exp(-wetWay(w) * 0.024);
  col = mix(col, lakeCol(), k);
  return col;
}
vec3 dry(vec3 col, vec3 w) { vec3 d = w - uCam; float r = length(d); float f = smoothstep(uFogNear, uFogFar, r); return mix(col, uFog, f * (0.55 + 0.45 * f)); }
vec4 show(vec3 col, float a) { return vec4(uEncode > 0.5 ? linearToSrgb(clamp(col, 0.0, 1.0)) : clamp(col, vec3(0.0), vec3(200.0)), a); }
"""

    /** Ground and solids. DEFINES: Q_SHADOW, Q_ENV, LOCAL_LIGHT_COUNT (as Shaders.litFs), SOLID. */
    fun groundFs(defines: String) = """#version 300 es
precision highp float; precision highp sampler2D; precision highp sampler2DShadow;
$defines
centroid in vec3 vN; centroid in vec3 vW; centroid in vec4 vLook; centroid in float vAlong;
$COMMON
uniform sampler2D uSoil, uRock;   // rg: the bumps' slope, b: how light
uniform vec3 uCSoil, uCGrow, uCPath, uCRock, uCDark, uEdge;
uniform vec4 uKind;               // x: 0 ground, 1 rock, 2 ribbon; y: the soil's scale (1/m), z: the snow line (m), w: how strata show
uniform vec4 uLocalPos[4], uLocalColor[4];
uniform float uLampSoft, uSnow, uPulse; uniform vec3 uCaveGlow, uVein;   // the light a cave has of itself: the crystals', the stone's
uniform float uShadowOn, uShadowK;
#ifdef Q_SHADOW
uniform mat4 uLightVP0; uniform sampler2DShadow uShadow0; uniform float uShadowTexel;
float shadowAt(vec3 wp, vec3 n) {
  if (uShadowOn < 0.5) return 1.0;
  vec4 l = uLightVP0 * vec4(wp + n * 0.10, 1.0); vec3 s = l.xyz / l.w * 0.5 + 0.5;
  vec2 e = min(s.xy, 1.0 - s.xy); if (min(e.x, e.y) < 0.004 || s.z > 1.0) return 1.0;
  float o = 0.6 * uShadowTexel, z = s.z - 0.0011;
  float v = 0.25 * (texture(uShadow0, vec3(s.xy + vec2(-o, -o), z)) + texture(uShadow0, vec3(s.xy + vec2(o, -o), z)) + texture(uShadow0, vec3(s.xy + vec2(-o, o), z)) + texture(uShadow0, vec3(s.xy + vec2(o, o), z)));
  return mix(1.0, v, uShadowK * smoothstep(0.004, 0.06, min(e.x, e.y)));
}
#endif
out vec4 o;
float onWay(float lat) { return 1.0 - smoothstep(0.95, 1.12, abs(lat)); }
float falloff(float d, float r) { float q = d / r; q *= q; float k = clamp(1.0 - q * q, 0.0, 1.0); return k * k; }
void main() {
  vec3 toCam = uCam - vW; float dist = length(toCam); vec3 v = toCam / max(dist, 1e-3);
  vec3 g = normalize(vN);
#ifdef SOLID
  if (dot(g, v) < 0.0 && uKind.x < 1.5) g = -g * step(0.5, uKind.x) + g * (1.0 - step(0.5, uKind.x));
#endif
  float near = 1.0 - smoothstep(60.0, 190.0, dist);
  // ---- the rock, from three sides (no stretching on a wall)
  vec3 w3 = pow(abs(g), vec3(5.0)); w3 /= w3.x + w3.y + w3.z;
  float steep = 1.0 - g.y;
  float rockAt = uKind.x > 0.5 ? 1.0 : smoothstep(0.10, 0.45, steep);
  vec2 bump = vec2(0.5); float lum = 0.5; vec3 n = g;
  vec4 big = texture(uRock, vW.xz * 0.013 + 0.37);
  vec3 rock = vec3(0.0); vec3 nr = g;
  if (rockAt > 0.0) {
    vec3 a = texture(uRock, vW.zy * 0.105).rgb, b = texture(uRock, vW.xz * 0.105).rgb, c = texture(uRock, vW.xy * 0.105).rgb;
    float l = dot(vec3(a.b, b.b, c.b), w3);
    vec3 t = vec3(0.0, a.g - 0.5, a.r - 0.5) * w3.x + vec3(b.r - 0.5, 0.0, b.g - 0.5) * w3.y + vec3(c.r - 0.5, c.g - 0.5, 0.0) * w3.z;
    nr = normalize(g + t * (1.9 * near + 0.5));
    // the layers it was laid down in
    float bed = vW.y * 0.42 + (big.b - 0.5) * 5.0 + (l - 0.5) * 0.9;
    float strata = 0.5 + 0.5 * sin(bed) * (0.6 + 0.4 * sin(bed * 2.7 + 1.0));
    rock = mix(uCDark, uCRock, clamp(0.18 + 0.95 * l + (big.b - 0.5) * 0.5, 0.0, 1.0));
    rock *= mix(1.0, 0.66 + 0.60 * strata, uKind.w);
    lum = l;
  }
  // ---- the soil: what grows on it, what is worn bare
  float worn = vLook.z, damp = vLook.w;
  vec3 s1 = texture(uSoil, vW.xz * uKind.y).rgb; vec3 s2 = texture(uSoil, vW.zx * uKind.y * 0.29 + 0.21).rgb;
  float sl = mix(s1.b, s2.b, 0.38);
  float grow = smoothstep(0.32, 0.72, big.b * 0.62 + s2.b * 0.42 + damp * 0.22 - worn * 0.62 - steep * 1.0 + 0.06);
  vec3 soil = mix(uCSoil, uCPath, worn * 0.85); soil = mix(soil, uCGrow, grow * 0.88);
  soil *= 0.52 + 0.98 * sl; soil *= 0.84 + 0.34 * big.b;
  vec3 ns = normalize(g + vec3(s1.r - 0.5, 0.0, s1.g - 0.5) * (1.15 * near) + vec3(s2.r - 0.5, 0.0, s2.g - 0.5) * 0.35);
  float r = uKind.x > 0.5 ? 1.0 : smoothstep(0.30, 0.62, steep * 1.55 + (lum - 0.5) * 0.5 + (0.5 - sl) * 0.25);
  vec3 albedo = mix(soil, rock, r); n = normalize(mix(ns, nr, r));
  float gloss = mix(0.05, 0.16, r) + damp * 0.10;
  // a deck's top is trodden too
  if (uKind.x > 0.5 && uKind.x < 1.5) albedo = mix(albedo, uCPath * (0.5 + 0.9 * sl), worn * step(0.6, g.y) * 0.75);
  // ---- snow
  float cold = max(smoothstep(uKind.z - 26.0, uKind.z + 16.0, vW.y + (big.b - 0.5) * 60.0), uSnow) * smoothstep(0.52, 0.74, n.y + (sl - 0.5) * 0.35) * (1.0 - 0.72 * worn) * (1.0 - vLook.y);
  if (uWater.z > 0.0 && distance(vW.xz, uWater.xy) < uWater.z) cold *= smoothstep(-0.2, 0.8, vW.y - uWater.w);   // (none lies under water)
  albedo = mix(albedo, vec3(0.50, 0.56, 0.66), cold); gloss = mix(gloss, 0.12, cold);
  vec3 glowing = vec3(0.0);
  if (uKind.x > 1.5) {   // the ribbon: dark, smooth, with light running along it
    albedo = mix(vec3(0.035, 0.032, 0.055), uCDark * 0.6, 0.35) * (0.7 + 0.6 * sl); gloss = 0.55; n = normalize(g + (n - g) * 0.15);
    float mid = 1.0 - smoothstep(0.0, 0.05 + fwidth(vLook.x), abs(vLook.x));
    float run = smoothstep(0.80, 1.0, sin(vAlong * 0.42 - uTime * 9.0));
    glowing += uEdge * (mid * (0.25 + 1.2 * run) + run * 0.10 * (1.0 - smoothstep(0.7, 1.0, vLook.x)));
    float bar = smoothstep(0.93, 1.0, sin(vAlong * 0.785)); glowing += uEdge * 0.22 * bar * (1.0 - smoothstep(0.85, 1.0, vLook.x));
    // its sides and its underside: a lighter shell with the same ribs, so a loop overhead reads as a thing and not as a hole in the sky
    float shell = smoothstep(1.02, 1.12, vLook.x); albedo += vec3(0.085, 0.075, 0.13) * shell; glowing += (uEdge * (0.05 + 0.24 * bar) + uSky * 0.035) * shell;
  }
  // ---- the light
  float dark = vLook.y;
  float open = clamp(1.12 - damp * 0.55, 0.45, 1.05);
  vec3 L = normalize(uMoonDir); float nl = max(dot(n, L), 0.0);
  float sh = 1.0 - smoothstep(0.02, 0.55, dark);
#ifdef Q_SHADOW
  if (nl > 0.0 && sh > 0.0 && dist < 70.0) sh *= shadowAt(vW, g);
#endif
  vec3 amb = mix(uGroundC, uSky, n.y * 0.5 + 0.5) * uHemi * mix(open * 0.86, 0.10, dark) + (uCaveGlow * (0.80 + 0.20 * n.y) + uSky * 0.05) * dark;
  vec3 col = albedo * (amb + uMoon * nl * sh * 0.42);
  // the lamp the orb carries, and the glows near it
  vec3 tl = uLampPos - vW; float d = length(tl);
  float reach = mix(27.0, 46.0, dark);
  if (uLampI > 0.0 && d < reach) { tl /= max(d, 1e-3); float k = uLampI * (1.0 + 1.6 * dark) / (pow(d, 1.6) + uLampSoft + 2.0) * falloff(d, reach); col += albedo * uLampCol * k * (0.25 + 0.75 * max(dot(n, tl), 0.0)) * 0.36; }
  for (int i = 0; i < LOCAL_LIGHT_COUNT; ++i) {
    if (uLocalPos[i].w <= 0.001) continue;
    tl = uLocalPos[i].xyz - vW; d = length(tl); if (d >= uLocalColor[i].w) continue; tl /= max(d, 1e-3);
    col += albedo * uLocalColor[i].rgb * uLocalPos[i].w / (0.9 + 0.10 * d * d) * falloff(d, uLocalColor[i].w) * (0.3 + 0.7 * max(dot(n, tl), 0.0));
  }
  // a sheen: wet rock in a cave, ice, the ribbon
  vec3 hv = normalize(v + L); float sp = pow(max(dot(n, hv), 0.0), mix(18.0, 90.0, gloss)) * gloss * sh; col += uMoon * sp * 0.30;
  float fr = pow(1.0 - max(dot(n, v), 0.0), 4.0); col += mix(uGroundC, uSky, 0.5 + 0.5 * reflect(-v, n).y) * uHemi * fr * gloss * mix(0.55, 0.12, dark);
  if (uWater.z > 0.0 && vW.y < uWater.w && distance(vW.xz, uWater.xy) < uWater.z) {   // the light the waves throw on the bed
    float c1 = texture(uRock, vW.xz * 0.050 + uTime * vec2(0.020, 0.013)).b, c2 = texture(uRock, vW.zx * 0.043 - uTime * vec2(0.012, 0.021)).b;
    float net = 1.0 - smoothstep(0.0, 0.13, abs(c1 + c2 - 1.0)); float down = uWater.w - vW.y;
    col *= 0.80 + (0.25 + 0.85 * net) * exp(-down * 0.055) * max(n.y, 0.0) * smoothstep(0.0, 1.5, down);
  }
  col = mix(vec3(dot(col, vec3(0.2126, 0.7152, 0.0722))), col, 0.80);   // (the film curve deepens every hue: stone and soil stay stone and soil)
  // in the dark, veins in the rock glow with the crystals' light
  if (dark > 0.05 && r > 0.02) {
    float q = texture(uRock, vec2(vW.x + vW.z, vW.y * 1.3 + vW.x * 0.35) * 0.021).b + (lum - 0.5) * 0.16;
    float vein = 1.0 - smoothstep(0.003, 0.022, abs(q - 0.50)); float soft = 1.0 - smoothstep(0.0, 0.11, abs(q - 0.50));
    float where = smoothstep(0.50, 0.68, texture(uRock, vec2(vW.x - vW.z, vW.y) * 0.0047 + 0.13).b);
    glowing += uVein * (vein * 0.24 + soft * 0.13) * where * r * smoothstep(0.05, 0.6, dark) * (0.8 + 0.2 * sin(uTime * 0.9 + vW.x * 0.11 + vW.z * 0.07)) * (1.0 - onWay(vLook.x));
  }
  // ---- the edge of the way, electric violet
  float lat = vLook.x; float fw = clamp(fwidth(lat), 0.0005, 0.25);
  float line = (1.0 - smoothstep(0.018, 0.018 + fw * 1.5, abs(lat - 0.965))) * min(1.0, 0.03 / fw + 0.35);
  float halo = exp(-abs(lat - 0.965) * 13.0) * (1.0 - smoothstep(1.35, 1.6, lat));
  glowing += uEdge * (line * (1.9 + 0.5 * uPulse) + halo * (0.16 + 0.16 * dark)) * (1.0 - smoothstep(uFogFar * 0.55, uFogFar, dist));
  col = mix(col, uEdge * 0.55, line * 0.85);   // (on snow and sand it is a painted line as well as a light)
  o = show(air(col + glowing, vW), 1.0);
}
"""

    val SKY_VS = """#version 300 es
out vec2 vP;
void main() { vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2)); vP = p * 2.0 - 1.0; gl_Position = vec4(vP, 1.0, 1.0); }
"""
    val SKY_FS = """#version 300 es
precision highp float; precision highp sampler2D;
in vec2 vP;
$COMMON
uniform mat4 uInvVp; uniform vec3 uZenith, uSunCol; uniform float uNight, uCloud; uniform sampler2D uRock;
out vec4 o;
void main() {
  vec4 q = uInvVp * vec4(vP, 1.0, 1.0); vec3 d = normalize(q.xyz / q.w - uCam);
  vec3 L = normalize(uMoonDir); float c = max(dot(d, L), 0.0);
  float h = max(d.y, 0.0);
  vec3 col = mix(uFog, uZenith, 1.0 - exp(-h * 3.4));
  col += uSunGlow * pow(c, 7.0) * exp(-h * 1.4);
  col += uSunCol * (pow(c, 60.0) * 0.16 + pow(c, 600.0) * 0.7 + smoothstep(0.99955, 0.9998, c) * 6.0);
  if (d.y > 0.015) {   // two slow sheets of cloud
    vec2 u = d.xz / (d.y + 0.10);
    float a = texture(uRock, u * 0.021 + vec2(uTime * 0.0006, 0.0)).b, b = texture(uRock, u * 0.057 + vec2(0.3, uTime * 0.0011)).b, e = texture(uRock, u * 0.16 - vec2(uTime * 0.0016, 0.1)).b;
    float m = a * 0.60 + b * 0.30 + e * 0.16;
    float k = smoothstep(0.52, 0.74, m) * smoothstep(0.015, 0.20, d.y) * uCloud;
    vec3 lit = mix(uFog * 1.12 + uSunCol * 0.10, uSunCol * 0.20 + uZenith * 0.75, smoothstep(0.55, 0.85, m)) + uSunCol * pow(c, 10.0) * 0.45 * (1.0 - k);
    col = mix(col, lit, k * 0.86);
  }
  vec3 s = floor(d * 190.0); float star = step(0.9972, fract(sin(dot(s, vec3(12.9898, 78.233, 37.719))) * 43758.5453));
  col += vec3(0.8, 0.85, 1.0) * star * uNight * smoothstep(0.05, 0.35, h);
if (uWater.z > 0.0 && uCam.y < uWater.w && distance(uCam.xz, uWater.xy) < uWater.z) col = mix(col, lakeCol(), 1.0 - exp(-min((uWater.w - uCam.y) / max(d.y, 0.004), 240.0) * 0.024));
  o = show(col, 1.0);
}
"""

    /** A plain vertex for the water, the falls and the marks: world positions and their data. */
    val SHEET_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNor;
layout(location=2) in vec3 aData;
uniform mat4 uVP;
out vec3 vW; out vec3 vN; out vec3 vD; flat out int vKind;
void main() { vW = aPos; vN = aNor; vD = aData; vKind = int(aData.z + 0.5); gl_Position = uVP * vec4(aPos, 1.0); }
"""
    val WATER_FS = """#version 300 es
precision highp float; precision highp sampler2D;
in vec3 vW; in vec3 vD; in vec3 vN;
$COMMON
uniform sampler2D uSoil, uHeight, uMask; uniform vec4 uGrid; uniform vec2 uNodes; uniform vec3 uSunCol, uMaskBox;
out vec4 o;
float bed(vec2 p) {
  vec2 q = clamp((p - uGrid.xy) / uGrid.z, vec2(0.0), uNodes - 1.001); ivec2 i = ivec2(q); vec2 f = q - vec2(i);
  return mix(mix(texelFetch(uHeight, i, 0).r, texelFetch(uHeight, i + ivec2(1, 0), 0).r, f.x), mix(texelFetch(uHeight, i + ivec2(0, 1), 0).r, texelFetch(uHeight, i + ivec2(1, 1), 0).r, f.x), f.y);
}
void main() {
  float glass = (texture(uMask, (vW.xz - uMaskBox.xy) * uMaskBox.z).r * 255.0 - 128.0) / 16.0; if (glass < 0.0) discard;   // (no water in the pipe)
  float deep = uWater.w - bed(vW.xz); if (deep < 0.0) discard;
  vec3 v = normalize(uCam - vW); float dist = distance(uCam, vW);
  vec2 a = texture(uSoil, vW.xz * 0.055 + uTime * vec2(0.012, 0.018)).rg - 0.5, b = texture(uSoil, vW.zx * 0.021 - uTime * vec2(0.009, 0.006)).rg - 0.5;
  vec3 n = normalize(vec3(a.x + b.x, 2.6, a.y + b.y));
  float round_ = (1.0 - smoothstep(0.0, 0.40, glass + (a.x - b.y) * 0.4)) * (1.0 - smoothstep(30.0, 90.0, dist)) * clamp(0.22 / max(fwidth(glass), 0.001), 0.0, 1.0);   // the water licks at the glass
  if (v.y < 0.0) {   // from below: a bright window straight up, and towards the sides a mirror of the deep
    float c = max(dot(-n, v), 0.0); float mirror = 1.0 - smoothstep(0.48, 0.80, c);
    float net = 1.0 - smoothstep(0.0, 0.10, abs(a.x + b.y + a.y));
    vec3 col = mix(uSky * (0.30 + 0.55 * uHemi) + uSunCol * 0.05 * net, lakeCol() * (1.25 + 0.7 * net), mirror) + round_ * 0.25 * uHemi;
    o = show(air(col, vW), clamp(mix(0.16, 0.86, mirror) + round_ * 0.3, 0.0, 0.92) * smoothstep(0.0, 0.7, deep)); return;
  }
  float fr = 0.02 + 0.98 * pow(1.0 - max(dot(n, v), 0.0), 5.0);
  vec3 r = reflect(-v, n); vec3 sky = mix(uFog, uSky, clamp(abs(r.y) * 1.6, 0.0, 1.0));
  float c = max(dot(r, normalize(uMoonDir)), 0.0);
  float shore = (1.0 - smoothstep(0.0, 0.5, deep + (a.x + b.y) * 1.1)) * 0.42 * (1.0 - smoothstep(50.0, 130.0, dist)) + round_ * 0.5;
  vec3 col = mix(lakeCol() * 1.15, sky, fr) + uSunCol * (pow(c, 220.0) * 1.8 + pow(c, 30.0) * 0.10) + shore * (0.35 + uHemi * 0.6);
  // The depth itself is in what lies under it (wetWay): the surface is only its shine, clear when looked into, a mirror when looked along; its edge runs out thin
  float thin = smoothstep(0.0, 0.9 + dist * 0.012, deep);
  o = show(air(col, vW + vec3(0.0, 0.2, 0.0)), clamp((0.14 + fr * 0.88) * thin + shore, 0.0, 0.96));
}
"""
    /** Falling water: vD = across (-1..1), metres fallen, 0. */
    val FALL_FS = """#version 300 es
precision highp float; precision highp sampler2D;
in vec3 vW; in vec3 vD; in vec3 vN;
$COMMON
uniform sampler2D uRock;
out vec4 o;
void main() {
  float m = vD.x * vD.z, y = vD.y; float free = 1.0 - smoothstep(0.35, 0.75, abs(vN.y));   // metres across, metres along; 1 where it falls, 0 where it still runs on the land
  float a = texture(uRock, vec2(m * 0.105, y * 0.0125 - uTime * 0.42)).b, b = texture(uRock, vec2(m * 0.27 + 0.4, y * 0.024 - uTime * 0.72)).b, c = texture(uRock, vec2(m * 0.62 + 0.2, y * 0.045 - uTime * 1.05)).b;
  float s = a * 0.46 + b * 0.36 + c * 0.26;
  float whole = mix(0.55, 1.0 - smoothstep(3.0, 20.0, y - 9.0), free);                      // a sheet at the lip, torn into strands further down
  float body = max(smoothstep(0.44, 0.66, s), whole * (0.55 + 0.45 * smoothstep(0.35, 0.6, s)));
  body *= 1.0 - smoothstep(0.66, 1.0, abs(vD.x) + (a - 0.5) * 0.55); body *= smoothstep(0.0, 5.0, y);
  float dist = distance(vW, uCam);
  vec3 col = mix(vec3(0.30, 0.52, 0.62), vec3(0.72, 0.86, 0.94), smoothstep(0.42, 0.70, s)) * (0.16 + uHemi * 0.42 + uLampI * 0.0016) * (0.75 + 0.6 * c) + uMoon * 0.05 * smoothstep(0.55, 0.75, s);
  o = show(air(col, vW), body * 0.80 * smoothstep(0.6, 5.0, dist));
}
"""
    /** The glass of a pipe: clear, its rim bright, a ring of light every twelve metres. */
    val GLASS_FS = """#version 300 es
precision highp float;
in vec3 vW; in vec3 vD; in vec3 vN;
$COMMON
uniform vec3 uEdge; uniform float uInside;
out vec4 o;
void main() {
  vec3 v = normalize(uCam - vW); vec3 n = normalize(vN); float f = 1.0 - abs(dot(n, v));
  float fr = pow(f, 3.0);
  float s = abs(fract(vD.y / 12.0) - 0.5) * 12.0; float fw = fwidth(vD.y) + 0.001;
  float ring = 1.0 - smoothstep(0.14, 0.14 + fw * 1.5, 6.0 - s); float halo = exp(-(6.0 - s) * 2.2);
  float run = smoothstep(0.90, 1.0, sin(vD.y * 0.10 - uTime * 5.0));
  vec3 col = mix(vec3(0.10, 0.34, 0.42), vec3(0.55, 0.85, 0.95), fr) * (0.25 + uHemi * 0.7) + uEdge * (ring * (1.1 + 1.6 * run) + halo * 0.22);
  o = show(uInside > 0.5 ? dry(col, vW) : air(col, vW), clamp(0.10 + 0.55 * fr + ring * 0.75 + halo * 0.12, 0.0, 0.95));
}
"""
    /** The marks on the way (MarkKind): u across (-1..1), v metres along, the kind. */
    val MARK_FS = """#version 300 es
precision highp float;
in vec3 vW; in vec3 vD; in vec3 vN; flat in int vKind;
$COMMON
uniform vec3 uEdge, uHigh, uLow, uCover, uPad;
out vec4 o;
float chevron(vec2 p, float every, float wide, float move) { float s = p.y + abs(p.x) * 1.6 - move; float q = abs(fract(s / every) - 0.5) * every; float fw = fwidth(s) + 0.02; return 1.0 - smoothstep(wide, wide + fw, q); }
void main() {
  float u = vD.x, y = vD.y; vec3 col = uEdge; float a = 0.0; float side = 1.0 - smoothstep(0.86, 1.0, abs(u));
  if (vKind == 0 || vKind == 1) {          // the start, the finish: a chequered band
    float c = step(0.5, fract(u * 5.0)) == step(0.5, fract(y / 1.75)) ? 1.0 : 0.0;
    col = mix(vec3(0.02), vec3(1.2), c); a = 0.85;
  } else if (vKind == 2) {                 // a boost pad
    float g = chevron(vec2(u * 2.2, -y), 3.0, 0.55, uTime * 7.0);
    col = uPad * (0.45 + 1.7 * g); a = side * (0.30 + 0.6 * g);
  } else if (vKind == 3) {                 // a lip: a bright violet bar, light running to its ends
    float run = 0.5 + 0.5 * sin(u * 34.0 + (u < 0.0 ? 1.0 : -1.0) * uTime * 9.0); col = mix(uEdge * 1.6, vec3(1.25, 1.1, 1.45), 0.35 + 0.65 * run); a = side * 0.92;
  } else if (vKind >= 4 && vKind <= 6) {   // where the way parts: arrows in the colour of where it goes
    col = vKind == 4 ? uHigh : vKind == 5 ? uLow : uCover;
    float g = chevron(vec2(u * 2.0, -y), 4.5, 0.75, uTime * 5.0); col *= 0.35 + 1.7 * g; a = side * (0.16 + 0.74 * g);
  } else {                                 // a sharp corner: arrows to the side it turns to
    float s = vKind == 8 ? 1.0 : -1.0; float q = u * 2.4 * s; float t = abs(y - 3.5) / 3.5;
    float g = fract((q + t * 1.1) / 1.4 - uTime * 1.2); g = smoothstep(0.50, 0.58, g) * (1.0 - smoothstep(0.92, 1.0, g));
    col = uEdge * 1.5; a = g * 0.75 * (1.0 - smoothstep(0.9, 1.0, t)) * side;
  }
  float dist = distance(vW, uCam);
  o = show(air(col, vW), a * (1.0 - smoothstep(uFogFar * 0.5, uFogFar * 0.9, dist)));
}
"""
    /** Crystals: facets lit from within. */
    val CRYSTAL_FS = """#version 300 es
precision highp float;
in vec3 vW; in vec3 vD; in vec3 vN;
$COMMON
uniform vec3 uCrystal;
out vec4 o;
void main() {
  vec3 n = normalize(cross(dFdx(vW), dFdy(vW))); vec3 v = normalize(uCam - vW);
  float f = abs(dot(n, v)); float beat = 0.85 + 0.15 * sin(uTime * 1.3 + vD.y * 0.7);
  vec3 col = uCrystal * (0.30 + 0.75 * pow(1.0 - f, 2.0) + 0.55 * pow(f, 6.0)) * beat + vec3(0.6) * pow(max(dot(reflect(-v, n), normalize(uLampPos - vW)), 0.0), 24.0);
  o = show(air(col, vW), 1.0);
}
"""

    /**
     * The trees too far to be drawn whole: the same trees in the same pose with a crown of fewer faces (Geo.farTree), one instance each. A tree never grows, shrinks or
     * sinks: where the whole one dissolves in a fine screen of dots, this one fills exactly the dots it leaves, and at the far end it dissolves into the air the same way.
     */
    val FAR_TREE_VS = """#version 300 es
layout(location=0) in vec4 aPos;     // the shape; w: 0 trunk, 1 crown
layout(location=1) in vec3 aNor;
layout(location=2) in vec4 iA;       // the crown's matrix, by rows of three: x axis + where x
layout(location=3) in vec4 iB;
layout(location=4) in vec4 iC;
layout(location=5) in vec2 iT;       // the trunk's girth against the crown's, its shade
uniform mat4 uVP; uniform vec3 uCam; uniform vec4 uRange;
out vec3 vN; out vec3 vW; out vec2 vC;
void main() {
  vec3 p = aPos.xyz; if (aPos.w < 0.5) p.xz *= iT.x;
  vW = vec3(dot(iA, vec4(p, 1.0)), dot(iB, vec4(p, 1.0)), dot(iC, vec4(p, 1.0)));
  vec3 ax = vec3(iA.x, iB.x, iC.x), ay = vec3(iA.y, iB.y, iC.y), az = vec3(iA.z, iB.z, iC.z);
  vN = ax * aNor.x / dot(ax, ax) + ay * aNor.y / dot(ay, ay) + az * aNor.z / dot(az, az);
  vC = vec2(aPos.w, iT.y);
  float d = distance(uCam, vec3(iA.w, iB.w, iC.w));
  gl_Position = d < uRange.x - 24.0 || d > uRange.w + 24.0 ? vec4(2.0, 2.0, 2.0, 1.0) : uVP * vec4(vW, 1.0);
}
"""
    val FAR_TREE_FS = """#version 300 es
precision highp float;
in vec3 vN; in vec3 vW; in vec2 vC;
$COMMON
uniform vec3 uCrown, uTrunk, uLeafCol; uniform float uSnow; uniform float uSnowLine; uniform vec4 uRange;   // it comes in from x to y, it goes out from z to w (m)
out vec4 o;
void main() {
  // (the same dots, the same distance and the same curve as the whole trees': Shaders.LIT_FS)
  float dist = distance(uCam, vW); float dots = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
  if (1.0 - smoothstep(uRange.x, uRange.y, dist) > dots) discard;
  if (1.0 - smoothstep(uRange.z, uRange.w, dist) <= dots) discard;
  vec3 v = (uCam - vW) / max(dist, 1e-3); vec3 n = normalize(vN); vec3 L = normalize(uMoonDir); float knl = dot(n, L);
  float up = max(uSnow, smoothstep(uSnowLine - 60.0, uSnowLine, vW.y) * 0.75) * smoothstep(0.12, 0.55, n.y);
  vec3 col;
  if (vC.x > 0.5) {
    vec3 albedo = mix(uCrown, vec3(0.88, 0.93, 1.0), up * 0.92);
    float wrapD = clamp((knl + 0.45) / 1.45, 0.0, 1.0), back = pow(clamp(dot(-v, L), 0.0, 1.0), 1.6) * clamp(0.65 - knl * 0.5, 0.0, 1.0);
    float dap = mix(0.60, 1.30, smoothstep(-0.55, 0.65, sin(vW.x * 0.9 + sin(vW.z * 0.7) * 1.6) * sin(vW.z * 0.8 + sin(vW.x * 0.6) * 1.4))) * 0.7 + 0.3;
    col = albedo / 3.14159 * mix(uGroundC, uSky, n.y * 0.5 + 0.5) * uHemi + (albedo + uLeafCol) / 3.14159 * uMoon * dap * (wrapD * 0.9 + back * 1.6);
  } else col = uTrunk * (mix(uGroundC, uSky, n.y * 0.5 + 0.5) * uHemi * 0.45 + uMoon * clamp((knl + 0.2) / 1.2, 0.0, 1.0) * 0.32);
  o = show(air(col, vW), 1.0);
}
"""

    /**
     * An orb's glow in the air round it: a ball of light, not a card. For every look through it: how much of the ball is passed before the ground that carries the orb
     * (whichever way that is up) is reached; so it runs out on the ground softly instead of being cut off by it. The card itself stands a ball's radius nearer, clear of the ground.
     */
    val GLOW_VS = """#version 300 es
uniform mat4 uVP; uniform vec3 uCam, uRight, uUp, uAt; uniform float uSize;
out vec2 vP; out vec3 vW;
void main() {
  vP = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0;
  vec3 to = uCam - uAt; float d = length(to); float near = min(uSize, d * 0.7);
  vW = uAt + to / max(d, 1e-3) * near + (uRight * vP.x + uUp * vP.y) * uSize * (d - near) / max(d, 1e-3);
  gl_Position = uVP * vec4(vW, 1.0);
}
"""
    val GLOW_FS = """#version 300 es
precision highp float;
in vec2 vP; in vec3 vW;
uniform vec3 uCam, uAt, uGround, uCol; uniform float uSize, uHigh, uAlpha, uEncode;
out vec4 o;
void main() {
  float r = length(vP); if (r >= 1.0) discard;
  vec3 d = normalize(vW - uCam); float mid = dot(uAt - uCam, d); float b = length(uAt - uCam - d * mid); float h = sqrt(max(uSize * uSize - b * b, 1e-4));
  float fall = dot(d, uGround); float seen = 1.0;
  if (fall < -1e-4) { float g = dot(uAt - uGround * uHigh - uCam, uGround) / fall; seen = clamp((g - (mid - h)) / (2.0 * h), 0.0, 1.0); seen = seen * seen * (3.0 - 2.0 * seen); }
  float s = r * r * (3.0 - 2.0 * r); float glow = 0.62 * pow(1.0 - s, 0.9) + 0.38 * exp(-(r / 0.12) * (r / 0.12));
  float a = glow * seen * uAlpha * smoothstep(uSize * 0.10, uSize, distance(uCam, uAt));
  vec3 c = uCol; if (uEncode > 0.5) c = mix(c * 12.92, 1.055 * pow(max(c, vec3(0.0)), vec3(1.0 / 2.4)) - 0.055, step(vec3(0.0031308), c));
  o = vec4(c, a);
}
"""

    /** The rush: motes that hang in the air of the world and are drawn as long as the eye takes to pass them. They stand still; only the speed makes streaks of them. */
    val RUSH_VS = """#version 300 es
uniform mat4 uVP; uniform vec3 uCam, uGo, uAhead; uniform float uLong, uK;
out float vA; out float vX;
float h1(float n) { return fract(sin(n * 91.3458) * 47453.5453); }
void main() {
  float i = float(gl_InstanceID); vec3 box = vec3(46.0, 20.0, 46.0); vec3 mid = uCam + uAhead * 13.0;
  vec3 p = mod(vec3(h1(i), h1(i + 311.7), h1(i + 74.7)) * box - mid, box) - box * 0.5 + mid;
  float end = float(gl_VertexID >> 1); vec3 q = p + uGo * uLong * (end - 0.5);
  vec4 a = uVP * vec4(p - uGo * uLong * 0.5, 1.0), b = uVP * vec4(p + uGo * uLong * 0.5, 1.0); vec4 c = uVP * vec4(q, 1.0);
  vec2 dir = b.xy / max(b.w, 0.1) - a.xy / max(a.w, 0.1); dir = length(dir) > 1e-5 ? normalize(dir) : vec2(0.0, 1.0);
  vX = float(gl_VertexID & 1) * 2.0 - 1.0; float d = distance(p, uCam);
  c.xy += vec2(-dir.y, dir.x) * vX * (0.013 + 0.010 * h1(i + 9.1)) * 1.6;
  vec3 e = abs(p - mid) / (box * 0.5);
  vA = uK * (1.0 - smoothstep(0.75, 1.0, max(e.x, max(e.y, e.z)))) * smoothstep(1.5, 5.0, d) * (0.35 + 0.65 * h1(i + 5.5));
  gl_Position = a.w < 0.3 || b.w < 0.3 ? vec4(2.0, 2.0, 2.0, 1.0) : c;
}
"""
    val RUSH_FS = """#version 300 es
precision highp float;
in float vA; in float vX; uniform vec3 uCol; uniform float uEncode; out vec4 o;
void main() { float e = 1.0 - abs(vX); vec3 c = uCol; if (uEncode > 0.5) c = pow(max(c, vec3(0.0)), vec3(1.0 / 2.2)); o = vec4(c, vA * e); }
"""
}
