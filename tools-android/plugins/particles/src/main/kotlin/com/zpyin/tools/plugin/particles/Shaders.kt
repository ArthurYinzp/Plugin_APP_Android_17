package com.zpyin.tools.plugin.particles

// GLSL ES 3.00 shaders (they also run unchanged in WebGL2, which the desktop test harness uses).
// The fluid part (advection, curl, vorticity confinement, divergence, Jacobi pressure, gradient
// subtraction, splats, bloom, sunrays, shading) follows Pavel Dobryakov's WebGL Fluid Simulation,
// https://github.com/PavelDoGreat/WebGL-Fluid-Simulation, used under the MIT License below. The notice
// is part of the first shader source, so it ships inside the plugin package.

internal const val NOTICE = """// Fluid simulation based on WebGL Fluid Simulation by Pavel Dobryakov.
// MIT License. Copyright (c) 2017 Pavel Dobryakov.
// Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
// associated documentation files (the "Software"), to deal in the Software without restriction,
// including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense,
// and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so,
// subject to the following conditions: The above copyright notice and this permission notice shall be
// included in all copies or substantial portions of the Software.
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT
// LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN
// NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
// WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
// SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
"""

/** Minimal full-screen quad for single-sample shaders (no unused neighbour varyings). */
internal const val UV_VS = """#version 300 es
precision highp float;
layout(location = 0) in vec2 aPosition;
out vec2 vUv;
void main() {
    vUv = aPosition * 0.5 + 0.5;
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

/** Full-screen quad; neighbours one texel away for the stencil shaders. */
internal const val BASE_VS = """#version 300 es
$NOTICE
precision highp float;
layout(location = 0) in vec2 aPosition;
uniform vec2 texelSize;
out vec2 vUv;
out vec2 vL;
out vec2 vR;
out vec2 vT;
out vec2 vB;
void main() {
    vUv = aPosition * 0.5 + 0.5;
    vL = vUv - vec2(texelSize.x, 0.0);
    vR = vUv + vec2(texelSize.x, 0.0);
    vT = vUv + vec2(0.0, texelSize.y);
    vB = vUv - vec2(0.0, texelSize.y);
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

/** Quad for the separable blur: two taps along [offset]. */
internal const val BLUR_VS = """#version 300 es
precision highp float;
layout(location = 0) in vec2 aPosition;
uniform vec2 offset;
out vec2 vUv;
out vec2 vL;
out vec2 vR;
void main() {
    vUv = aPosition * 0.5 + 0.5;
    vL = vUv - offset * 1.33333333;
    vR = vUv + offset * 1.33333333;
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

private const val FS_HEAD = """#version 300 es
precision highp float;
precision highp sampler2D;
in vec2 vUv;
out vec4 fragColor;
"""

internal const val BLUR_FS = FS_HEAD + """
in vec2 vL;
in vec2 vR;
uniform sampler2D uTexture;
void main() {
    fragColor = texture(uTexture, vUv) * 0.29411764 + (texture(uTexture, vL) + texture(uTexture, vR)) * 0.35294117;
}
"""

internal const val CLEAR_FS = FS_HEAD + """
uniform sampler2D uTexture;
uniform float value;
void main() { fragColor = value * texture(uTexture, vUv); }
"""

internal const val SPLAT_FS = FS_HEAD + """
uniform sampler2D uTarget;
uniform float aspectRatio;
uniform vec3 color;
uniform vec2 point;
uniform float radius;
void main() {
    vec2 p = vUv - point;
    p.x *= aspectRatio;
    vec3 splat = exp(-dot(p, p) / radius) * color;
    fragColor = vec4(texture(uTarget, vUv).xyz + splat, 1.0);
}
"""

/** Adds [color] wherever the clock mask is set (mask rows are top-down, hence the flip). */
internal const val MASK_FS = FS_HEAD + """
uniform sampler2D uTarget;
uniform sampler2D uMask;
uniform vec3 color;
void main() {
    float m = texture(uMask, vec2(vUv.x, 1.0 - vUv.y)).r;
    fragColor = vec4(texture(uTarget, vUv).rgb + m * color, 1.0);
}
"""

internal const val ADVECTION_FS = FS_HEAD + """
uniform sampler2D uVelocity;
uniform sampler2D uSource;
uniform vec2 texelSize;
uniform float dt;
uniform float dissipation;
void main() {
    vec2 coord = vUv - dt * texture(uVelocity, vUv).xy * texelSize;
    fragColor = texture(uSource, coord) / (1.0 + dissipation * dt);
}
"""

internal const val DIVERGENCE_FS = FS_HEAD + """
in vec2 vL;
in vec2 vR;
in vec2 vT;
in vec2 vB;
uniform sampler2D uVelocity;
void main() {
    float L = texture(uVelocity, vL).x;
    float R = texture(uVelocity, vR).x;
    float T = texture(uVelocity, vT).y;
    float B = texture(uVelocity, vB).y;
    vec2 C = texture(uVelocity, vUv).xy;
    if (vL.x < 0.0) { L = -C.x; }
    if (vR.x > 1.0) { R = -C.x; }
    if (vT.y > 1.0) { T = -C.y; }
    if (vB.y < 0.0) { B = -C.y; }
    fragColor = vec4(0.5 * (R - L + T - B), 0.0, 0.0, 1.0);
}
"""

internal const val CURL_FS = FS_HEAD + """
in vec2 vL;
in vec2 vR;
in vec2 vT;
in vec2 vB;
uniform sampler2D uVelocity;
void main() {
    float L = texture(uVelocity, vL).y;
    float R = texture(uVelocity, vR).y;
    float T = texture(uVelocity, vT).x;
    float B = texture(uVelocity, vB).x;
    fragColor = vec4(0.5 * (R - L - T + B), 0.0, 0.0, 1.0);
}
"""

internal const val VORTICITY_FS = FS_HEAD + """
in vec2 vL;
in vec2 vR;
in vec2 vT;
in vec2 vB;
uniform sampler2D uVelocity;
uniform sampler2D uCurl;
uniform float curl;
uniform float dt;
void main() {
    float L = texture(uCurl, vL).x;
    float R = texture(uCurl, vR).x;
    float T = texture(uCurl, vT).x;
    float B = texture(uCurl, vB).x;
    float C = texture(uCurl, vUv).x;
    vec2 force = 0.5 * vec2(abs(T) - abs(B), abs(R) - abs(L));
    force /= length(force) + 0.0001;
    force *= curl * C;
    force.y *= -1.0;
    vec2 velocity = texture(uVelocity, vUv).xy + force * dt;
    fragColor = vec4(clamp(velocity, -1000.0, 1000.0), 0.0, 1.0);
}
"""

internal const val PRESSURE_FS = FS_HEAD + """
in vec2 vL;
in vec2 vR;
in vec2 vT;
in vec2 vB;
uniform sampler2D uPressure;
uniform sampler2D uDivergence;
void main() {
    float L = texture(uPressure, vL).x;
    float R = texture(uPressure, vR).x;
    float T = texture(uPressure, vT).x;
    float B = texture(uPressure, vB).x;
    float divergence = texture(uDivergence, vUv).x;
    fragColor = vec4((L + R + B + T - divergence) * 0.25, 0.0, 0.0, 1.0);
}
"""

internal const val GRADIENT_SUBTRACT_FS = FS_HEAD + """
in vec2 vL;
in vec2 vR;
in vec2 vT;
in vec2 vB;
uniform sampler2D uPressure;
uniform sampler2D uVelocity;
void main() {
    float L = texture(uPressure, vL).x;
    float R = texture(uPressure, vR).x;
    float T = texture(uPressure, vT).x;
    float B = texture(uPressure, vB).x;
    vec2 velocity = texture(uVelocity, vUv).xy - vec2(R - L, T - B);
    fragColor = vec4(velocity, 0.0, 1.0);
}
"""

internal const val BLOOM_PREFILTER_FS = FS_HEAD + """
uniform sampler2D uTexture;
uniform vec3 curve;
uniform float threshold;
void main() {
    vec3 c = texture(uTexture, vUv).rgb;
    float br = max(c.r, max(c.g, c.b));
    float rq = clamp(br - curve.x, 0.0, curve.y);
    rq = curve.z * rq * rq;
    c *= max(rq, br - threshold) / max(br, 0.0001);
    fragColor = vec4(c, 0.0);
}
"""

internal const val BLOOM_BLUR_FS = FS_HEAD + """
in vec2 vL;
in vec2 vR;
in vec2 vT;
in vec2 vB;
uniform sampler2D uTexture;
uniform float intensity;
void main() {
    vec4 sum = texture(uTexture, vL) + texture(uTexture, vR) + texture(uTexture, vT) + texture(uTexture, vB);
    fragColor = sum * 0.25 * intensity;
}
"""

internal const val SUNRAYS_MASK_FS = FS_HEAD + """
uniform sampler2D uTexture;
void main() {
    vec4 c = texture(uTexture, vUv);
    float br = max(c.r, max(c.g, c.b));
    fragColor = vec4(1.0 - min(max(br * 20.0, 0.0), 0.8), 0.0, 0.0, 1.0);
}
"""

internal const val SUNRAYS_FS = FS_HEAD + """
uniform sampler2D uTexture;
uniform float weight;
void main() {
    float density = 0.3;
    float decay = 0.95;
    float exposure = 0.7;
    vec2 coord = vUv;
    vec2 dir = (vUv - 0.5) * (density / 16.0);
    float illumination = 1.0;
    float color = texture(uTexture, vUv).r;
    for (int i = 0; i < 16; i++) {
        coord -= dir;
        color += texture(uTexture, coord).r * illumination * weight;
        illumination *= decay;
    }
    fragColor = vec4(color * exposure, 0.0, 0.0, 1.0);
}
"""

/** Final image: shaded dye, sunrays, bloom, a little dither against banding on the dark gradients. */
internal const val DISPLAY_FS = FS_HEAD + """
in vec2 vL;
in vec2 vR;
in vec2 vT;
in vec2 vB;
uniform sampler2D uTexture;
uniform sampler2D uBloom;
uniform sampler2D uSunrays;
uniform vec2 texelSize;
vec3 linearToGamma(vec3 color) {
    color = max(color, vec3(0.0));
    return max(1.055 * pow(color, vec3(0.416666667)) - 0.055, vec3(0.0));
}
void main() {
    vec3 c = texture(uTexture, vUv).rgb;
    vec3 lc = texture(uTexture, vL).rgb;
    vec3 rc = texture(uTexture, vR).rgb;
    vec3 tc = texture(uTexture, vT).rgb;
    vec3 bc = texture(uTexture, vB).rgb;
    vec3 n = normalize(vec3(length(rc) - length(lc), length(tc) - length(bc), length(texelSize)));
    c *= clamp(n.z + 0.7, 0.7, 1.0);
    float sunrays = texture(uSunrays, vUv).r;
    c *= sunrays;
    vec3 bloom = linearToGamma(texture(uBloom, vUv).rgb * sunrays);
    uvec2 q = uvec2(gl_FragCoord.xy);
    uint h = q.x * 1973u + q.y * 9277u;
    h = (h ^ (h >> 15)) * 0x2c1b3c6du;
    h = (h ^ (h >> 12)) * 0x297a2d39u;
    float noise = float((h ^ (h >> 15)) >> 8) / 16777216.0 - 0.5;
    c += bloom + noise / 255.0;
    fragColor = vec4(max(c, vec3(0.0)), 1.0);
}
"""

/**
 * Particle update (transform feedback, rasterizer off): each particle rides the fluid velocity plus a
 * cheap curl-noise turbulence, with a little inertia; a few respawn at random places every second so
 * the density stays even. In clock mode a share of them drifts up the blurred digit mask.
 * State: xy = position in uv, zw = velocity in uv/s.
 */
internal const val PARTICLE_UPDATE_VS = """#version 300 es
precision highp float;
precision highp sampler2D;
layout(location = 0) in vec4 aState;
out vec4 vState;
uniform sampler2D uVelocity;
uniform sampler2D uMask;
uniform vec2 uSimTexel;
uniform float uDt;
uniform float uTime;
uniform float uAspect;
uniform float uClock;
uniform uint uFrame;
uint hash(uint x) {
    x ^= x >> 16; x *= 0x7feb352du;
    x ^= x >> 15; x *= 0x846ca68bu;
    x ^= x >> 16;
    return x;
}
float rnd(uint x) { return float(hash(x) >> 8) / 16777216.0; }
float mask(vec2 p) { return texture(uMask, vec2(p.x, 1.0 - p.y)).r; }
void main() {
    uint id = uint(gl_VertexID);
    vec2 p = aState.xy;
    vec2 v = aState.zw;
    vec2 q = vec2(p.x * uAspect, p.y);
    float t = uTime;
    // Curl of psi = sin(7y + .6t)/7 + sin(9x - .8t)/9 + sin(13(x + y) - t)/13 (aspect-correct x).
    float c3 = cos(13.0 * (q.x + q.y) - t);
    vec2 curl = vec2(cos(7.0 * q.y + 0.6 * t) + c3, -(cos(9.0 * q.x - 0.8 * t) + c3));
    vec2 target = texture(uVelocity, p).xy * uSimTexel + curl * vec2(0.012 / uAspect, 0.012);
    v = mix(v, target, 1.0 - exp(-6.0 * uDt));
    if (uClock > 0.0 && rnd(id * 7u + 3u) < 0.2) {
        float e = 0.004;
        vec2 g = vec2(mask(p + vec2(e, 0.0)) - mask(p - vec2(e, 0.0)), mask(p + vec2(0.0, e)) - mask(p - vec2(0.0, e)));
        v += g * (150.0 * uClock * uDt);
    }
    p += v * uDt;
    if (rnd(id ^ (uFrame * 2654435761u)) < 0.15 * uDt || any(lessThan(p, vec2(0.0))) || any(greaterThan(p, vec2(1.0)))) {
        p = vec2(rnd(id * 3u + uFrame * 977u), rnd(id * 5u + uFrame * 1013u));
        v = vec2(0.0);
    }
    vState = vec4(p, v);
}
"""

internal const val PARTICLE_FS_DUMMY = """#version 300 es
precision mediump float;
out vec4 fragColor;
void main() { fragColor = vec4(0.0); }
"""

/** Particles drawn as additive points, coloured by the dye under them and brighter when fast. */
internal const val PARTICLE_DRAW_VS = """#version 300 es
precision highp float;
precision highp sampler2D;
layout(location = 0) in vec4 aState;
uniform sampler2D uDye;
uniform float uPointSize;
uniform float uAspect;
out vec3 vColor;
void main() {
    vec3 dye = texture(uDye, aState.xy).rgb;
    float speed = length(aState.zw * vec2(uAspect, 1.0));
    vColor = (dye * 0.9 + vec3(0.004, 0.005, 0.008)) * (0.5 + 8.0 * min(speed, 0.1));
    gl_PointSize = uPointSize;
    gl_Position = vec4(aState.xy * 2.0 - 1.0, 0.0, 1.0);
}
"""

internal const val PARTICLE_DRAW_FS = """#version 300 es
precision mediump float;
in vec3 vColor;
out vec4 fragColor;
void main() { fragColor = vec4(vColor, 1.0); }
"""
