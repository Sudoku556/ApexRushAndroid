in vec2 vUV;
out vec4 fragColor;
uniform sampler2D uScene;
uniform sampler2D uBloom;
uniform float uBloomAmt;
uniform float uExposure;
uniform vec3 uLook;
uniform vec3 uTint;
uniform float uVignette;
uniform float uTime;
vec3 aces(vec3 x) {
    const float a = 2.51, b = 0.03, c = 2.43, d = 0.59, e = 0.14;
    return clamp((x * (a * x + b)) / (x * (c * x + d) + e), 0.0, 1.0);
}
void main() {
    vec3 hdr = texture(uScene, vUV).rgb * uExposure + texture(uBloom, vUV).rgb * (uBloomAmt * 0.70);
    hdr *= uLook.x;
    vec3 c = pow(aces(hdr), vec3(1.0 / 2.2));
    c = (c - 0.5) * 1.12 + 0.5;
    float l = dot(c, vec3(0.299, 0.587, 0.114));
    c = mix(vec3(l), c, 1.18);
    vec2 d = vUV - 0.5;
    c *= 1.0 - 0.28 * dot(d, d) * 2.0;
    float n = fract(sin(dot(vUV * 1000.0 + uTime, vec2(12.9898, 78.233))) * 43758.5453);
    c += (n - 0.5) / 255.0;
    fragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
