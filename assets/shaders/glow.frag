in vec2 vUV;
in float vI;
out vec4 fragColor;
uniform vec3 uColor;
uniform float uStrength;
void main() {
    float d = length(vUV);
    float a = pow(max(1.0 - d, 0.0), 2.2);
    fragColor = vec4(uColor * uStrength * vI * a, 1.0);
}
