uniform vec4 firstShipData[4];
varying vec3 firstShipPosition;
void prepareShipWater(vec3 eyePosition) {
    vec4 eye = vec4(eyePosition, 1.0);
    firstShipPosition = vec3(dot(firstShipData[0], eye), dot(firstShipData[1], eye), dot(firstShipData[2], eye));
}
