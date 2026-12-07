#version 120
uniform mat4 matrix;
attribute vec3 aPosition;
attribute vec2 aUV;
attribute vec4 aEffect;
attribute vec3 aShape;
varying vec2 uv;
varying vec2 groundXZ;
varying float worldY;
varying vec4 effect;
varying vec3 shape;
#ifndef ORBITAL_WORKBENCH
attribute vec3 aSurface;
varying vec2 nativeSpriteUV;
varying float contactLight;
#endif
void main() {
#ifndef ORBITAL_WORKBENCH
    nativeSpriteUV = aSurface.xy;
    contactLight = aSurface.z;
#endif
    uv = aUV;
    groundXZ = aPosition.xz;
    worldY = aPosition.y;
    effect = aEffect;
    shape = aShape;
    gl_Position = matrix * vec4(aPosition, 1.0);
}
