#version 120
varying vec2 uv;
varying vec2 groundXZ;
varying float worldY;
uniform vec4 sweptMotion; // spawn height, entry speed, acceleration, print lifetime
#ifdef IMPACT_CRUSH_REFRACTION
uniform sampler2D pressureScene;
uniform vec2 sceneTexel;
#endif
varying vec4 effect; // material, stable seed, opacity, local age (ticks)
varying vec3 shape;  // width and height in block texels, face light
#ifdef ORBITAL_WORKBENCH
uniform highp sampler2DArray blockAtlas;
#else
uniform sampler2D blockAtlas;
varying float contactLight;
varying vec2 nativeSpriteUV;
#endif

float casingRelief(float layer, vec2 coord) {
    const vec3 luma = vec3(.2126,.7152,.0722);
    if (layer<0.0) return 1.0;
#ifdef ORBITAL_WORKBENCH
    vec2 texel = 1.0 / vec2(textureSize(blockAtlas,0).xy);
    vec2 tile = vec2(layer>=4096.0 ? 1.0-coord.x : coord.x, 1.0-coord.y);
    float slice = mod(layer,4096.0);
    float center = dot(texture(blockAtlas,vec3(tile,slice)).rgb,luma);
    float neighbor = dot(texture(blockAtlas,vec3(clamp(tile+texel,0.0,1.0),slice)).rgb,luma);
#else
    vec4 native = texture2D(blockAtlas,nativeSpriteUV);
    if (native.a < .5) discard;
    float center = dot(native.rgb,luma);
    float neighbor = center - clamp(dFdx(center) + dFdy(center), -.12, .12);
#endif
    return clamp(.82+.28*center+1.50*(center-neighbor),.54,1.12);
}

// Keep the inputs small enough for identical integer cells in GLSL 1.20 / ES.
float grain(vec2 cell, float seed) {
    vec3 p = fract(vec3(cell.xyx + vec3(seed, seed * 0.37, seed * 0.11)) * 0.1031);
    p += dot(p, p.yzx + 33.33);
    return fract((p.x + p.y) * p.z);
}

// Calibrated source values for the 16 horizontal texels of the photographed
// shoe. Each triplet is the upper silver plate, lower mid-face and lower foot.
const vec3 casingLane[16] = vec3[16](
    vec3(156,67,88), vec3(118,41,62), vec3(95,43,49),  vec3(94,65,89),
    vec3(151,90,106),vec3(174,84,94), vec3(139,80,95),vec3(144,82,95),
    vec3(142,81,94), vec3(138,80,94), vec3(167,73,83),vec3(181,74,83),
    vec3(167,35,33), vec3(144,41,47), vec3(151,70,92),vec3(144,130,117)
);

void main() {
    // GLSL 1.20 interpolates all varyings. Recover constant per-quad integers
    // before using them as grid dimensions or hash keys across clipped triangles.
    vec2 grid = max(vec2(1.0), floor(shape.xy + 0.5));
    vec2 cell = min(grid - 1.0, floor(uv * grid));
    vec2 st = (cell + 0.5) / grid;
    float kind = effect.x;
    float seed = floor(effect.y + 0.5);
    float alpha = effect.z;
    float age = effect.w;
    vec3 color;
    if (kind < 1.5) {
        float heat = clamp(shape.z, 0.0, 1.0);
        float upright = step(1.03, kind);
        float grainAlong = grain(vec2(cell.x, 0.0), seed);
        float offset = (grainAlong - 0.5) * 0.090 * sin(3.14159 * uv.x);
        float d = abs(uv.y - mix(0.50, 0.095, upright) - offset);
        float width = 0.063 + 0.093 * heat + 0.035 * grainAlong + upright * 0.09;
        float core = 1.0 - smoothstep(width, width + 0.12, d);
        float corona = 1.0 - smoothstep(width + 0.035, 0.52, d);
        float silver = 0.82 + 0.17 * heat;
        vec3 edge = mix(vec3(0.23, 0.37, 0.59), vec3(0.40, 0.36, 0.56), grainAlong);
        color = mix(edge, vec3(silver, silver + 0.024, silver + 0.050), core);
        alpha *= max(core, (0.25 + 0.22 * heat) * corona);
        if (kind > 1.12 && kind < 1.22) {
            float along = max(0.0, abs(uv.x - 0.5) * (1.0 + age) - 0.5*age);
            float r = length(vec2(along,uv.y - 0.5));
            float glow = exp(-13.0*r) * (1.0-smoothstep(0.30,0.50,r));
            color = mix(vec3(0.48,0.51,0.63),vec3(0.84,0.86,0.95),heat);
            // Use the same sixteen texels and plate register as the floor.
            vec2 texel = mod(floor(groundXZ*16.0),vec2(61.0,67.0));
            float metal = fract(sin(dot(texel,vec2(14.19,33.43)))*3151.32);
            vec2 joint = min(fract(groundXZ),1.0-fract(groundXZ));
            float plate = smoothstep(0.0,0.065,min(joint.x,joint.y));
            alpha = effect.z * glow * (0.20 + 0.34 * heat)
                    * (0.34 + 0.66*plate) * (0.57 + 0.43*metal);
        } else if (kind > 1.22) {
            vec2 pos = (uv - vec2(0.5, kind < 1.34 ? 0.50 : 0.0)) * 2.0;
            float r = length(pos * vec2(1.0, kind < 1.34 ? 1.03 : 0.78));
            float bloom = exp(-5.3*r), pin = exp(-13.0*r);
            color = mix(vec3(0.48,0.52,0.69),vec3(0.98,0.99,1.0),min(1.0,4.0*pin));
            alpha = effect.z * (0.86*bloom + 0.79*pin);
        }
    } else if (kind < 2.5) {
        // A pool of light on the floor, clipped by the existing scene depth.
        vec2 p = st * 2.0 - 1.0;
        float r = length(p);
        float light = max(0.0, 1.0 - r);
        light *= light;
        color = mix(vec3(0.43, 0.52, 0.65), vec3(0.99, 0.99, 1.0), light);
        alpha *= floor(light * 14.0 + grain(cell, seed) * 0.65) / 14.0;
    } else if (kind < 3.5) {
        // A coherent shear layer, narrow at the ends, folds back into its own
        // shadow. Sparse coarse grains split the thin deposit lengthwise.
        float crest = step(0.5, shape.z);
        float section = max(0.0, floor(shape.z+0.5)-1.0);
        float along = mix(st.x,(section+st.x)/3.0,crest);
        vec2 grains = cell + vec2(section*grid.x,0.0);
        float run = grains.x/5.0;
        float strata = mix(grain(vec2(floor(run),0.0),seed),grain(vec2(floor(run)+1.0,0.0),seed),smoothstep(0.0,1.0,fract(run)));
        float fleck = grain(floor(grains/vec2(3.0,2.0)),seed+31.0);
        float fine = grain(grains,seed);
        float taper = smoothstep(0.0,0.18,along)*(1.0-smoothstep(0.72,1.0,along));
        float ridge = 0.30 + 0.19*taper + 0.18*(strata-0.5);
        float across = st.y - ridge;
        float width = (0.12+(0.17+0.16*strata)*taper)*(1.0-0.32*age);
        float front = 1.0-smoothstep(width*.34,width+.07,abs(across));
        float lip = (1.0-smoothstep(.015,.15,abs(across-.095)))*crest;
        float facet = .10+.28*strata+.24*fleck+.20*smoothstep(-.15,.10,across)+.21*lip;
        color = mix(vec3(.16,.17,.18),vec3(.65,.64,.61),clamp(facet,0.0,1.0));
        alpha *= front*taper*mix(.59,1.0,fleck)*(.80+.20*fine);
    } else if (kind < 4.5) {
        float value = shape.z * (0.75 + 0.25 * grain(cell, seed));
        color = mix(vec3(0.070,0.076,0.083), vec3(0.54,0.54,0.53), value);
    } else if (kind < 5.5) {
        // A short dark compression mark immediately against the sole, with a
        // thin lip of displaced dust catching the light on its outside edge.
        float end = smoothstep(0.0,0.14,st.x) * (1.0 - smoothstep(0.78,1.0,st.x));
        float row = st.y + 0.12 * (grain(vec2(floor(cell.x / 3.0),0.0),seed) - 0.5);
        float lip = smoothstep(0.46,0.63,row) * (1.0 - smoothstep(0.64,0.82,row));
        color = mix(vec3(0.032,0.032,0.036),vec3(0.30,0.30,0.31),lip);
        alpha *= end * (1.0 - smoothstep(0.58,0.92,row)) * (0.77 + 0.23 * grain(cell,seed));
    } else if (kind < 7.5) {
        // Both levels share a horizontal register. Each quad belongs to one
        // native block face and has its lower casing edge at UV.y == 0.
        int lane = int(clamp(floor(st.x * 16.0), 0.0, 15.0));
        // Adjacent steel plates catch the field at a slightly different
        // reflection angle. Keep the photographically matched column intact.
        if (age > 0.0 && mod(seed,5.0)>1.5) lane = 15 - lane;
        vec3 levels = casingLane[lane] / 255.0;
        float gray = levels.x;
        if (mod(floor(shape.z+0.5),2.0) < 0.5) {
            float down = 1.0 - st.y;
            float start = 0.03 + 0.27 * grain(vec2(float(lane), 4.0), seed);
            float middle = mix(0.37 * levels.y, levels.y, smoothstep(start, 0.53, down));
            gray = mix(middle, levels.z, smoothstep(0.53, 0.80, down));
            if (cell.y < 1.0) gray = 0.53 + 0.14 * levels.z;
        }
        float relief = casingRelief(floor(shape.z*.5)-1.0,st);
        color = gray * vec3(0.989, 1.0, 1.024) * mix(1.0,relief,age>0.0 ? 1.0 : .25);
#ifndef ORBITAL_WORKBENCH
        vec4 tex = texture2D(blockAtlas,nativeSpriteUV);
        if (tex.a < .5) discard;
        float texLuma = dot(tex.rgb,vec3(.21,.72,.07));
        float light = clamp(contactLight,0.,1.);
        // The same pulse that enters the shoe picks out bevels, rivets and seams in the captured atlas face.
        vec3 lit = tex.rgb*(.64+.31*light) + vec3(.25,.45,.68)*(.35+.65*texLuma) + vec3(.24,.28,.32)*light;
        color = mix(color,lit,kind<6.5 ? 1. : .25+.63*light);
#endif
        float joint = step(min(st.x,1.0-st.x),.058);
        alpha *= 0.935 * (1.0 - step(.001,age)*joint*.47);
    } else if (kind < 8.5) {
        float charge = clamp(shape.z, 0.0, 1.0);
        float column = floor(st.x * max(2.0, grid.x * 0.47));
        float strand = grain(vec2(column, 5.0), seed);
        float center = 0.5 + 0.11 * (strand - 0.5);
        float width = 0.21 + 0.10 * charge + 0.09 * strand;
        float wire = 1.0 - smoothstep(width * 0.62, width + 0.12, abs(uv.y - center));
        color = mix(vec3(0.59, 0.78, 0.96), vec3(0.97, 0.99, 1.0), charge);
        alpha *= wire * (0.74 + 0.26 * charge);
    } else if (kind < 9.5) {
        float charge = clamp(shape.z, 0.0, 1.0);
        float rim = 1.0 - smoothstep(0.05, 0.49, abs(uv.y - 0.5));
        color = mix(vec3(0.065, 0.13, 0.27), vec3(0.17, 0.35, 0.57), charge);
        alpha *= rim * rim * (0.70 + 0.30 * charge);
    } else if (kind < 10.5) {
        // A volume circuit is one thin plasma cylinder with a restrained
        // cool edge. Its two ends and its current are defined in world space.
        float charge = clamp(shape.z,0.0,1.0);
        float d = abs(uv.y-0.5);
        float radius = 0.038 + 0.049*charge;
        float core = 1.0 - smoothstep(radius,radius+0.095,d);
        float glow = exp(-6.9*d);
        color = mix(vec3(0.43,0.47,0.62),vec3(0.94,0.965,1.0),core);
        alpha *= max(core,glow*(0.34+0.41*charge));
    } else if (kind < 11.5) {
        float d=abs(uv.y-0.5);
        color=vec3(0.64,0.67,0.81);
        alpha*=0.58*exp(-9.0*d)*(1.0-smoothstep(0.36,0.5,d));
    } else if (kind < 12.5) {
        float head = clamp(shape.z,0.0,1.0);
        float offset = 0.045*(grain(vec2(cell.x,1.0),seed)-0.5)*sin(3.14159*uv.x);
        float d = abs(uv.y-0.5-offset);
        float core = 1.0-smoothstep(0.060+0.047*head,0.17+0.065*head,d);
        float rim = exp(-7.7*d);
        color = mix(vec3(.46,.49,.62),vec3(.91+.09*head,.94+.06*head,1.),core);
        alpha *= max(core,rim*(.28+.43*head));
#ifdef IMPACT_CRUSH_REFRACTION
    } else if (kind > 15.5) {
        // A cold density gradient at the leading face. Refract the roof and
        // glass darker above the edge and gather their light just under it.
        float grit = grain(floor(groundXZ*2.),seed);
        float depth = st.y-.27-.04*grit;
        float edge = exp(-11.0*abs(depth));
        float body = smoothstep(-.20,0.,depth)*(1.-smoothstep(.05,.70,depth));
        vec2 sceneUV=gl_FragCoord.xy*sceneTexel;
        vec2 bend=vec2((grit-.50)*1.7,9.*edge-3.5*body)*sceneTexel;
        vec3 source=texture2D(pressureScene,clamp(sceneUV+bend,0.,1.)).rgb;
        float steel=dot(source,vec3(.21,.72,.07));
        color=source*(1.-.38*body)+vec3(.15+.19*steel)*edge*(.74+.26*grit);
        alpha*=max(.78*edge,.52*body);
    } else if (kind > 14.5) {
        // Refract existing steel and plate seams across the advancing front.
        // A textureless patch of night air carries very little reflected light.
        vec2 p = 2.0*uv-1.0;
        float radius = length(p);
        float interior = 1.0-smoothstep(.62,1.,radius);
        float boundary = exp2(-70.0*abs(radius-.81));
        float cellNoise = grain(floor(groundXZ*3.),seed);
        vec2 sceneUV = gl_FragCoord.xy*sceneTexel;
        vec2 shift = vec2(p.x*(.8+4.0*boundary),
            (1.8+8.0*boundary+1.7*cellNoise)*(.5+shape.z));
        vec3 source = texture2D(pressureScene,clamp(sceneUV+shift*sceneTexel,0.0,1.0)).rgb;
        color = source*(.79+.19*interior)+boundary*(.025+.17*source);
        alpha *= max(.52*interior,.80*boundary);
#endif
    } else {
        // A texel keeps the instant its own column of casing passed here.
        // Rewinding, moving the eye and the shell coming to rest do not
        // move the deposit. The same sixteen lanes define the armour finish.
        float distanceFallen = clamp(sweptMotion.x - (worldY-shape.z), 0.0, sweptMotion.x);
        float speed = sqrt(sweptMotion.y*sweptMotion.y + 2.0*sweptMotion.z*distanceFallen);
        float passed = 2.0*distanceFallen/(sweptMotion.y+speed);
        float elapsed = max(0.0,age-passed);
        if (elapsed >= sweptMotion.w) discard;
        float side = mod(seed,4.0);
        float along = side < 2.0 ? groundXZ.y : groundXZ.x;
        if (side == 1.0 || side == 2.0) along = -along;
        if (seed >= 2048.0 && seed < 3072.0) {
            float fromCenter = abs(fract(along)-.5);
            alpha *= 1.0-smoothstep(.085,.15,fromCenter);
            if (alpha < .018) discard;
        }
        float column = floor(along);
        float registerShift = grain(vec2(column,side),seed);
        float pitch = 6.0+floor(8.0*registerShift);
        float course = floor(worldY*16.0)/16.0/pitch + registerShift;
        int lane = int(clamp(floor(fract(along)*16.0),0.0,15.0));
        vec3 plate = casingLane[lane]/255.0;
        float panel = floor(course);
        float row = fract(course);
        float key = grain(vec2(column,panel),seed);
        float notch = .10+.24*grain(vec2(floor(float(lane)*.5),panel),seed+7.);
        float upper = smoothstep(notch,notch+.052,row);
        float lowerRim = 1.0-smoothstep(.007,.032,row);
        float shadowLane = .055+.44*plate.y+.09*plate.z;
        float silver = mix(shadowLane,min(.89,.09+1.10*plate.x),upper);
        silver = mix(silver,.46+.29*plate.z,lowerRim);
        float cuts = .15+.85*smoothstep(.43,.67,plate.x);
        float life = elapsed/sweptMotion.w;
        float fade = (1.0-.55*smoothstep(.06,.58,life))*(1.0-smoothstep(.54,1.0,life));
        float erosion = smoothstep(.0,.22, 1.00-life - .38*grain(vec2(float(lane),panel),seed));
        color = vec3(silver)*vec3(.966,.986,1.025);
        alpha *= .66*(.34+.51*upper+.10*lowerRim)*cuts*(.34+.66*key)*fade*erosion;
    }
    if (alpha < 0.018) discard;
    gl_FragColor = vec4(color, alpha);
}
