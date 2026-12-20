#version 330
#extension GL_ARB_separate_shader_objects : require

uniform sampler2D Sampler0;
layout(location = 0) in vec2 texCoord0;
layout(location = 1) in vec4 vertexColor;
layout(location = 0) out vec4 fragColor;

void main() {
    vec4 pixel = texture(Sampler0, texCoord0) * vertexColor;
    if (pixel.a == 0.0) discard;
    float ink = dot(pixel.rgb, vec3(0.2126, 0.7152, 0.0722));
    fragColor = vec4(vec3(0.78 * ink + 0.08 * pixel.a), pixel.a);
}
