in vec2 vNdc;
out vec4 fragColor;
uniform mat4 uInvVP;
uniform vec3 uCam;
uniform vec3 uSunDir;
uniform vec3 uMoonDir;
uniform vec3 uLightCol;
uniform vec3 uZenith;
uniform vec3 uHorizon;
uniform vec3 uAmbSky;
uniform float uNight;
uniform float uTime;
float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
float hash13(vec3 p3) {
    p3 = fract(p3 * 0.1031);
    p3 += dot(p3, p3.zyx + 31.32);
    return fract((p3.x + p3.y) * p3.z);
}
float vnoise(vec2 p) {
    vec2 i = floor(p), f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash12(i), hash12(i + vec2(1.0, 0.0)), f.x), mix(hash12(i + vec2(0.0, 1.0)), hash12(i + vec2(1.0, 1.0)), f.x), f.y);
}
float fbm(vec2 p) {
    float a = 0.5, s = 0.0;
    for (int i = 0; i < 5; i++) { s += a * vnoise(p); p = p * 2.04 + 11.7; a *= 0.5; }
    return s;
}
void main() {
    vec4 w = uInvVP * vec4(vNdc, 1.0, 1.0);
    vec3 d = normalize(w.xyz / w.w - uCam);
    float h = max(d.y, 0.0);
    vec3 top = mix(uZenith, vec3(0.02, 0.03, 0.09), uNight);
    vec3 hor = mix(uHorizon, vec3(0.10, 0.06, 0.16), uNight);
    vec3 col = mix(hor, top, pow(h, 0.55));
    float lowSun = smoothstep(0.45, 0.05, max(uSunDir.y, 0.0));
    col += vec3(0.32, 0.10, 0.20) * exp(-abs(d.y) * 12.0) * max(uNight, lowSun * 0.65) * 0.42;
    if (d.y < 0.0) col = mix(hor, hor * 0.38, clamp(-d.y * 3.0, 0.0, 1.0));
    float sd = max(dot(d, uSunDir), 0.0);
    vec3 sunCol = uLightCol * (1.0 - uNight);
    col += sunCol * (pow(sd, 1200.0) * 20.0 + pow(sd, 14.0) * 0.28 + pow(sd, 3.0) * 0.06);
    float md = dot(d, uMoonDir);
    col += vec3(0.85, 0.92, 1.1) * smoothstep(0.99935, 0.99965, md) * uNight * 2.0;
    if (uNight > 0.01 && d.y > 0.0) {
        vec3 sp = d * 260.0;
        float r = hash13(floor(sp));
        float tw = 0.6 + 0.4 * sin(uTime * 2.5 + r * 60.0);
        col += vec3(0.9, 0.95, 1.0) * step(0.9965, r) * tw * uNight * smoothstep(0.02, 0.3, d.y) * 1.4;
    }
    if (d.y > 0.01) {
        vec2 cp = d.xz / (d.y + 0.10) * 0.55 + vec2(uTime * 0.012, uTime * 0.005);
        float c = fbm(cp * 1.7);
        c = smoothstep(0.46, 0.82, c) * smoothstep(0.01, 0.22, d.y);
        vec3 cc = mix(vec3(0.06, 0.07, 0.12), uAmbSky * 1.3 + sunCol * 0.18, 1.0 - uNight * 0.75);
        col = mix(col, cc, c * 0.78);
    }
    fragColor = vec4(col, 1.0);
}
