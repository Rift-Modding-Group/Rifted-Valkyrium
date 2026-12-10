uniform sampler2D volumes;
uniform vec2 volumeTextureSize;
uniform int shipCount;
uniform vec4 firstShipData[4];
uniform sampler2D fluidSprites;
uniform bool clipFluids;
uniform int shipLightCount;
uniform vec4 shipLights[32];
uniform vec3 shipLightMinimum;
uniform vec3 shipLightMaximum;
varying vec3 firstShipPosition;
vec4 dataAt(float index) {
    vec2 pixel = vec2(mod(index, volumeTextureSize.x), floor(index / volumeTextureSize.x));
    return texture2D(volumes, (pixel + 0.5) / volumeTextureSize);
}
bool masked(vec3 local, vec4 size) {
    if (any(lessThan(local, vec3(0.0))) || any(greaterThanEqual(local, size.xyz))) return false;
    float index = local.x + size.x * (local.y + size.y * local.z);
    vec4 cells = dataAt(size.w + floor(index / 4.0));
    float channel = mod(index, 4.0);
    float dry = cells.r;
    if (channel == 1.0) dry = cells.g;
    if (channel == 2.0) dry = cells.b;
    if (channel == 3.0) dry = cells.a;
    return dry > 0.5;
}
void clipShipFluids(vec2 uv, vec3 eyePosition) {
    bool checkHull = clipFluids && shipCount > 0;
    if (checkHull && shipCount == 1 && (any(lessThan(firstShipPosition, vec3(-0.001)))
            || any(greaterThan(firstShipPosition, firstShipData[3].xyz + vec3(0.001))))) checkHull = false;
    if (checkHull && texture2D(fluidSprites, uv).r > 0.5) {
        for (int ship = 0; ship < shipCount; ship++) {
            vec3 position;
            vec4 size;
            if (ship == 0) {
                position = firstShipPosition;
                size = firstShipData[3];
            }
            else {
                float base = float(ship * 4);
                vec4 eye = vec4(eyePosition, 1.0);
                position = vec3(dot(dataAt(base), eye), dot(dataAt(base + 1.0), eye), dot(dataAt(base + 2.0), eye));
                size = dataAt(base + 3.0);
            }
            if (any(lessThan(position, vec3(-0.001))) || any(greaterThan(position, size.xyz + vec3(0.001)))) continue;
            vec3 local = floor(position);
            if (masked(local, size)) discard;
            vec3 fraction = position - local;
            if (all(greaterThanEqual(fraction, vec3(0.001))) && all(lessThanEqual(fraction, vec3(0.999)))) continue;
            // Include touching voxels within one millimetre of a face to absorb terrain transform rounding.
            vec3 minimum = max(floor(position - vec3(0.001)), vec3(0.0));
            vec3 maximum = min(floor(position + vec3(0.001)), size.xyz - vec3(1.0));
            if (any(greaterThan(minimum, maximum))) continue;
            for (float z = minimum.z; z <= maximum.z; z += 1.0) {
                for (float y = minimum.y; y <= maximum.y; y += 1.0) {
                    for (float x = minimum.x; x <= maximum.x; x += 1.0) {
                        vec3 neighbor = vec3(x, y, z);
                        if (any(notEqual(neighbor, local)) && masked(neighbor, size)) discard;
                    }
                }
            }
        }
    }
}
vec2 applyShipLights(vec3 eyePosition, vec2 uv) {
    vec2 illuminatedUv = uv;
    if (shipLightCount > 0 && illuminatedUv.x < 0.96875
            && all(greaterThanEqual(eyePosition, shipLightMinimum))
            && all(lessThanEqual(eyePosition, shipLightMaximum))) {
        for (int light = 0; light < 32; light++) {
            if (light >= shipLightCount) break;
            vec3 offset = eyePosition - shipLights[light].xyz;
            float radius = shipLights[light].w;
            float squaredDistance = dot(offset, offset);
            if (squaredDistance < radius * radius) {
                float blockLight = radius - sqrt(squaredDistance);
                illuminatedUv.x = max(illuminatedUv.x, (blockLight * 16.0 + 8.0) / 256.0);
            }
        }
    }
    return illuminatedUv;
}
