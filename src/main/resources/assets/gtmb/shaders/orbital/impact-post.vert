#version 120
varying vec2 screenUV;

void main() {
#ifdef GL_ES
    vec2 corner = vec2(gl_VertexID == 1 ? 2.0 : 0.0, gl_VertexID == 2 ? 2.0 : 0.0);
    screenUV = corner;
    gl_Position = vec4(corner * 2.0 - 1.0, 0.0, 1.0);
#else
    screenUV = gl_MultiTexCoord0.xy;
    gl_Position = gl_Vertex;
#endif
}
