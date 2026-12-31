layout(location = 0) in vec3 aPos;
layout(location = 1) in vec4 aNrm;
layout(location = 2) in vec4 aCol;
layout(location = 3) in vec2 aUV;
#ifdef INSTANCED
layout(location = 4) in vec4 aInst;   // x, z, scale, rotation
#endif
uniform mat4 uVP;
uniform mat4 uModel;
uniform mat4 uLightVP;
uniform float uTime;
out vec3 vWorld;
out vec3 vN;
out vec4 vCol;
out vec2 vUV;
out vec4 vLS;
void main() {
    vec3 p = aPos;
    vec3 n = aNrm.xyz;
#ifdef INSTANCED
    float s = aInst.z;
    float c = cos(aInst.w), sn = sin(aInst.w);
    float sway = max(p.y - 2.0, 0.0) * 0.040;
    p.x += sin(uTime * 1.7 + aInst.x * 0.13) * sway;
    p.z += cos(uTime * 1.3 + aInst.y * 0.11) * sway * 0.7;
    p *= s;
    p = vec3(p.x * c + p.z * sn, p.y, -p.x * sn + p.z * c);
    n = vec3(n.x * c + n.z * sn, n.y, -n.x * sn + n.z * c);
    vec4 w = vec4(p + vec3(aInst.x, 0.0, aInst.y), 1.0);
#else
    vec4 w = uModel * vec4(p, 1.0);
    n = mat3(uModel) * n;
#endif
    vWorld = w.xyz;
    vN = n;
    vCol = aCol;
    vUV = aUV;
    vLS = uLightVP * w;
    gl_Position = uVP * w;
}
