#version 300 es
// Wiccan Sanctuary — moonlit glow effect, fragment stage (GLSL ES 3.0).
precision mediump float;

in vec2 vUv;

uniform float uTime;
uniform vec3 uGlowColor;

out vec4 fragColor;

void main() {
    vec2 centered = vUv - vec2(0.5);
    float falloff = clamp(1.0 - length(centered) * 2.0, 0.0, 1.0);
    float pulse = 0.85 + 0.15 * sin(uTime * 1.5);
    float strength = falloff * falloff * pulse;
    fragColor = vec4(uGlowColor * strength, strength);
}
