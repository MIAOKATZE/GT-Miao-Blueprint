#version 120
uniform sampler2D scene;
uniform float age;
uniform float strength;
uniform float aspect;
#ifdef IMPACT_PROJECTED_ORIGIN
uniform vec2 contactUV;
#else
// Contact in the fixed ground-contact.png workbench scene, measured from bottom left.
const vec2 contactUV = vec2(0.715, 0.158);
#endif
varying vec2 screenUV;

const vec3 lumaWeights = vec3(0.2126, 0.7152, 0.0722);
float sceneLuma(vec2 uv) {
    return dot(texture2D(scene, uv).rgb, lumaWeights);
}

void main() {
    float weight = clamp(strength, 0.0, 1.0) * (1.0 - smoothstep(0.12, 0.44, age));
    vec2 pixel = abs(vec2(dFdx(screenUV.x), dFdy(screenUV.y)));
    // The air next to the foot compresses and rebounds. The footprint controls only
    // the texture lookup, so an untextured patch of air or floor stays flat.
    vec2 offset = (screenUV - contactUV) * vec2(2.5 * aspect, 6.0);
    float footprint = exp2(-dot(offset, offset));
    float kick = 1.0 - smoothstep(0.025, 0.11, age);
    float rebound = smoothstep(0.05, 0.10, age) * (1.0 - smoothstep(0.10, 0.19, age));
    vec2 shift = vec2(0.38, 1.45) * (kick - 0.32 * rebound) * footprint;
    vec2 uv = clamp(screenUV - shift * pixel * weight, 0.0, 1.0);
    vec4 sampleColor = texture2D(scene, uv);
    float luma = dot(sampleColor.rgb, lumaWeights);

    // Keep the dark floor texture in the toe and the steel highlights on the shoulder.
    float silver = 0.29 * luma + 0.71 * smoothstep(0.062, 0.75, luma);
    if (age < 0.16) {
        float strike = 1.0 - smoothstep(0.025, 0.16, age);
        silver = mix(silver, smoothstep(0.10, 0.66, luma), 0.72 * strike);
        vec2 texel = 1.5 * pixel;
        float neighbors = 0.25 * (sceneLuma(uv + vec2(texel.x, 0.0)) + sceneLuma(uv - vec2(texel.x, 0.0)) +
                                  sceneLuma(uv + vec2(0.0, texel.y)) + sceneLuma(uv - vec2(0.0, texel.y)));
        float localContrast = clamp(luma - neighbors, -0.11, 0.11);
        silver += localContrast * (1.0 - smoothstep(0.045, 0.16, age));
        // Only steel and air channels that are already white in the live
        // scene scatter light into their immediate surroundings.
        vec2 scatter = 3.0 * pixel;
        float crest = max(max(sceneLuma(uv+vec2(scatter.x,0.0)),sceneLuma(uv-vec2(scatter.x,0.0))),
                          max(sceneLuma(uv+vec2(0.0,scatter.y)),sceneLuma(uv-vec2(0.0,scatter.y))));
        silver += .12 * strike * (1.0-silver) * smoothstep(.72,.96,crest);
    }
    // Preserve separate daylight values for the upper sky, bright steel, and the white arc core.
    float shoulder = smoothstep(.38,.92,luma);
    float chroma = max(sampleColor.b,max(sampleColor.g,sampleColor.r)) - min(sampleColor.b,min(sampleColor.g,sampleColor.r));
    silver -= shoulder * (.12 + .22*smoothstep(.025,.23,chroma));
    gl_FragColor = vec4(mix(sampleColor.rgb, vec3(clamp(silver, 0.0, 0.98)), weight), sampleColor.a);
}
