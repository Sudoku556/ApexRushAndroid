in vec3 vWorld;
in vec3 vN;
in vec4 vCol;
in vec2 vUV;
in vec4 vLS;
out vec4 fragColor;
uniform vec3 uCam;
uniform vec3 uLightDir;
uniform vec3 uLightCol;
uniform vec3 uAmbSky;
uniform vec3 uAmbGnd;
uniform vec3 uZenith;
uniform vec3 uHorizon;
uniform vec3 uPaint;
uniform float uFogDen;
uniform float uNight;
uniform float uTime;
uniform float uLit;
uniform float uWet;
uniform float uShadowOn;
uniform float uShadowRadius;
uniform vec2 uShadowTexel;
uniform vec3 uShadowCenter;
uniform sampler2DShadow uShadow;
float hash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}
float vnoise(vec2 p) {
    vec2 i = floor(p), f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash12(i), b = hash12(i + vec2(1.0, 0.0)), c = hash12(i + vec2(0.0, 1.0)), d = hash12(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}
vec3 skyEnv(vec3 d) {
    float h = clamp(d.y, 0.0, 1.0);
    vec3 top = mix(uZenith, vec3(0.03, 0.05, 0.12), uNight);
    vec3 hor = mix(uHorizon, vec3(0.14, 0.09, 0.18), uNight);
    vec3 c = mix(hor, top, pow(h, 0.55));
    if (d.y < 0.0) c *= 0.45;
    c += uLightCol * (0.12 * pow(max(dot(d, uLightDir), 0.0), 12.0));
    return c;
}
float shadowAt(float ndl) {
    if (uShadowOn < 0.5) return 1.0;
    vec3 ls = vLS.xyz / vLS.w * 0.5 + 0.5;
    if (ls.x < 0.0 || ls.x > 1.0 || ls.y < 0.0 || ls.y > 1.0 || ls.z > 1.0) return 1.0;
    float bias = 0.0006 + 0.0016 * (1.0 - ndl);
    float s = 0.0;
    for (int x = -1; x <= 1; x++)
        for (int y = -1; y <= 1; y++)
            s += texture(uShadow, vec3(ls.xy + vec2(float(x), float(y)) * uShadowTexel, ls.z - bias));
    return mix(s / 9.0, 1.0, smoothstep(uShadowRadius * 0.72, uShadowRadius, length(vWorld.xz - uShadowCenter.xz)));
}
vec3 shade(vec3 alb, vec3 N, vec3 V, float rough, vec3 F0, float shadow, float envAmt) {
    float ndl = max(dot(N, uLightDir), 0.0);
    vec3 hemi = mix(uAmbGnd, uAmbSky, N.y * 0.5 + 0.5);
    vec3 diff = alb * (uLightCol * ndl * shadow + hemi + vec3(0.05, 0.06, 0.09) * uNight);
    vec3 H = normalize(V + uLightDir);
    float r2 = rough * rough;
    float shin = clamp(2.0 / (r2 * r2 + 1e-4) - 2.0, 4.0, 1000.0);
    vec3 spec = uLightCol * shadow * ndl * pow(max(dot(N, H), 0.0), shin) * ((shin + 8.0) / 25.13);
    float ndv = max(dot(N, V), 0.0);
    vec3 F = F0 + (vec3(1.0) - F0) * pow(1.0 - ndv, 5.0);
    return diff * (vec3(1.0) - F) + skyEnv(reflect(-V, N)) * F * envAmt + spec * (F + 0.04);
}
void main() {
    vec3 V = normalize(uCam - vWorld);
    vec3 N = normalize(vN);
    if (dot(N, V) < 0.0) N = -N;
    int m = int(vCol.a * 255.0 + 0.5);
    vec3 alb = pow(vCol.rgb, vec3(2.2));
    float ndl = max(dot(N, uLightDir), 0.0);
    float sh = shadowAt(ndl);
    vec3 col;
#ifdef BUILDING
    vec2 g = vUV * 4.0;
    vec2 cell = floor(g);
    vec2 f = fract(g);
    float win = step(0.19, f.x) * step(f.x, 0.81) * step(0.22, f.y) * step(f.y, 0.78);
    float frame = win * (1.0 - step(0.25, f.x) * step(f.x, 0.75) * step(0.27, f.y) * step(f.y, 0.73));
    float hsh = hash12(cell + floor(vWorld.xz * 0.05));
    if (win > 0.5 && frame < 0.5) {
        if (hsh < min(max(uLit, 0.30), 0.42)) {
            float pick = hash12(cell * 1.9 + 5.0);
            vec3 lamp = pick < 0.62 ? vec3(1.0, 0.78, 0.46) : (pick < 0.82 ? vec3(0.20, 0.90, 0.95) : vec3(0.95, 0.25, 0.58));
            col = lamp * (0.72 + 0.72 * hash12(cell + 9.0));
        } else {
            col = shade(vec3(0.012, 0.016, 0.028), N, V, 0.06, vec3(0.05), sh, 0.95);
        }
    } else {
        vec3 wall = alb * mix(vec3(1.0), vec3(0.68), frame);
        col = shade(wall, N, V, 0.80, vec3(0.03), sh, 0.16);
    }
#else
    if (m >= 246) {
        col = shade(alb, N, V, 0.80, vec3(0.03), sh, 0.16);
    } else if (m >= 218) {
        vec3 p = alb * pow(uPaint, vec3(2.2));
        float ndv = max(dot(N, V), 0.0);
        float rim = pow(1.0 - ndv, 4.0);
        col = shade(p, N, V, 0.14, vec3(0.07), sh, 1.25) + vec3(0.18, 0.85, 0.95) * rim * 0.16 * max(uNight, 0.25);
    } else if (m >= 188) {
        vec2 p = vWorld.xz;
        float n = vnoise(p * 1.7) * 0.5 + vnoise(p * 8.0) * 0.3 + hash12(floor(p * 55.0)) * 0.2;
        float puddle = smoothstep(0.58, 0.78, vnoise(p * 0.09)) * (0.28 + 0.72 * uWet);
        vec3 a = alb * mix(0.75 + 0.42 * n, 0.42, puddle);
        col = shade(a, N, V, mix(0.72, 0.10, puddle), vec3(0.03 + 0.05 * puddle), sh, 0.28 + 1.15 * puddle);
    } else if (m >= 164) {
        col = shade(vec3(0.0), N, V, 0.16, alb, sh, 1.20);
    } else if (m >= 140) {
        col = shade(vec3(0.004, 0.007, 0.014), N, V, 0.04, vec3(0.06), sh, 1.15);
    } else if (m >= 100) {
        col = alb * (1.8 + uNight * 2.8);
    } else {
        vec2 p = vWorld.xz;
        float t = uTime;
        float nx = (vnoise(p * 0.30 + t * vec2(0.55, 0.32)) - 0.5) * 0.42 + (vnoise(p * 1.35 - t * vec2(0.32, 0.65)) - 0.5) * 0.16;
        float nz = (vnoise(p * 0.30 + t * vec2(-0.22, 0.54) + 17.0) - 0.5) * 0.42 + (vnoise(p * 1.35 + t * vec2(0.54, -0.44) + 5.0) - 0.5) * 0.16;
        vec3 wn = normalize(vec3(nx, 1.0, nz));
        float ndv = max(dot(wn, V), 0.0);
        float F = 0.03 + 0.97 * pow(1.0 - ndv, 4.5);
        vec3 refl = skyEnv(reflect(-V, wn));
        vec3 deep = vec3(0.01, 0.06, 0.11);
        vec3 R = reflect(-V, wn);
        float glint = pow(max(dot(R, uLightDir), 0.0), 400.0) * 10.0;
        col = mix(deep, refl, F) + uLightCol * glint;
    }
#endif
    float dist = length(vWorld - uCam);
    float fog = 1.0 - exp(-dist * uFogDen * 0.85);
    fog *= exp(-max(vWorld.y, 0.0) * 0.0045);
    vec3 fogc = mix(uHorizon, vec3(0.08, 0.05, 0.13), uNight);
    col = mix(col, fogc, clamp(fog, 0.0, 0.82));
    fragColor = vec4(col, 1.0);
}
