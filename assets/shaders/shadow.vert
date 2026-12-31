layout(location = 0) in vec3 aPos;
#ifdef INSTANCED
layout(location = 4) in vec4 aInst;
#endif
uniform mat4 uLightVP;
uniform mat4 uModel;
uniform float uTime;
void main() {
#ifdef INSTANCED
    vec3 p = aPos;
    float s = aInst.z;
    float c = cos(aInst.w), sn = sin(aInst.w);
    float sway = max(p.y - 2.0, 0.0) * 0.040;
    p.x += sin(uTime * 1.7 + aInst.x * 0.13) * sway;
    p.z += cos(uTime * 1.3 + aInst.y * 0.11) * sway * 0.7;
    p *= s;
    p = vec3(p.x * c + p.z * sn, p.y, -p.x * sn + p.z * c);
    gl_Position = uLightVP * vec4(p + vec3(aInst.x, 0.0, aInst.y), 1.0);
#else
    gl_Position = uLightVP * (uModel * vec4(aPos, 1.0));
#endif
}
