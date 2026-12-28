#version 330
#extension GL_ARB_separate_shader_objects : require

layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 0) out vec4 fragColor;

// Sparse, hand-placed steps of worn slip on a 16 x 16 tile. One bit per texel.
const int worn[16] = int[16](
    0, 0x0030, 0x0010, 0, 0, 0x1800, 0x0800, 0,
    0, 0x0006, 0, 0, 0x00c0, 0, 0, 0x8000
);
const int pale[16] = int[16](
    0x0030, 0, 0, 0x0600, 0x1c00, 0, 0, 0,
    0x0006, 0, 0, 0x01c0, 0, 0, 0x8001, 0
);

void main() {
    fragColor = vertexColor;
    if (texCoord0.x < 0.0) return;

    ivec2 cell = ivec2(floor(fract(texCoord0) * 16.0));
    int bit = 1 << cell.x;
    if ((worn[cell.y] & bit) != 0) fragColor.rgb *= vec3(0.984, 0.978, 0.975);
    if ((pale[cell.y] & bit) != 0) fragColor.rgb *= vec3(1.015, 1.020, 1.027);
}
