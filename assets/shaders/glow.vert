layout(location = 0) in vec4 aInst;    // x, z, radius, intensity
layout(location = 1) in vec4 aDir;     // dirx, dirz, lengthFactor, 0
uniform mat4 uVP;
out vec2 vUV;
out float vI;
void main() {
    vec2 c = vec2(float(gl_VertexID & 1), float((gl_VertexID >> 1) & 1)) * 2.0 - 1.0;
    vec2 f = normalize(aDir.xy + vec2(1e-5));
    vec2 s = vec2(f.y, -f.x);
    vec2 off = (s * c.x + f * c.y * aDir.z) * aInst.z;
    vUV = c;
    vI = aInst.w;
    gl_Position = uVP * vec4(aInst.x + off.x, 0.09, aInst.y + off.y, 1.0);
}
