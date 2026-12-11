#version 120
uniform sampler2D atlas;
uniform sampler2D lightmap;
uniform int fogMode;
uniform bool fogEnabled;
uniform bool fogRadial;
uniform float alphaThreshold;
uniform float physicsStickTint;
uniform float linkerStickTint;
uniform float sizeLockStickTint;
varying vec2 atlasUv;
varying vec2 lightUv;
varying vec4 vertexColor;
varying vec3 eyePosition;
#include "ship_water.glsl"
void main() {
    clipShipFluids(atlasUv, eyePosition);
    vec2 illuminatedUv = applyShipLights(eyePosition, lightUv);
    vec4 color = texture2D(atlas, atlasUv) * texture2D(lightmap, illuminatedUv) * vertexColor;
    if (color.a <= alphaThreshold) discard;
    color.rgb = mix(color.rgb, vec3(0.1, 0.3, 1.0), physicsStickTint);
    color.rgb = mix(color.rgb, vec3(0.5), linkerStickTint);
    color.rgb = mix(color.rgb, vec3(0.55, 1.0, 0.55), sizeLockStickTint);
    if (fogEnabled) {
        float distance = fogRadial ? length(eyePosition) : abs(eyePosition.z);
        float fog = clamp((gl_Fog.end - distance) * gl_Fog.scale, 0.0, 1.0);
        if (fogMode == 2048) fog = exp(-gl_Fog.density * distance);
        if (fogMode == 2049) fog = exp(-pow(gl_Fog.density * distance, 2.0));
        color.rgb = mix(gl_Fog.color.rgb, color.rgb, clamp(fog, 0.0, 1.0));
    }
    gl_FragColor = color;
}
