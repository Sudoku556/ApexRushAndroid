in vec2 vUV;
out vec4 fragColor;
uniform sampler2D uTex;
uniform vec2 uTexel;
uniform float uThresh;
uniform float uExposure;
void main() {
    vec3 c = texture(uTex, vUV + uTexel * vec2(-0.5, -0.5)).rgb + texture(uTex, vUV + uTexel * vec2(0.5, -0.5)).rgb
           + texture(uTex, vUV + uTexel * vec2(-0.5, 0.5)).rgb + texture(uTex, vUV + uTexel * vec2(0.5, 0.5)).rgb;
    c *= 0.25 * uExposure;
    float br = max(max(c.r, c.g), c.b);
    float w = clamp((br - uThresh) / max(br, 1e-4), 0.0, 1.0);
    fragColor = vec4(c * w, 1.0);
}
