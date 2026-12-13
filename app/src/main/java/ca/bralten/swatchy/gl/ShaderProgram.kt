package ca.bralten.swatchy.gl

import android.opengl.GLES30

class ShaderProgram(vertexSource: String, fragmentSource: String) {
    val programId: Int

    init {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        programId = GLES30.glCreateProgram()
        GLES30.glAttachShader(programId, vs)
        GLES30.glAttachShader(programId, fs)
        GLES30.glLinkProgram(programId)

        val linked = IntArray(1)
        GLES30.glGetProgramiv(programId, GLES30.GL_LINK_STATUS, linked, 0)
        if (linked[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(programId)
            GLES30.glDeleteProgram(programId)
            GLES30.glDeleteShader(vs)
            GLES30.glDeleteShader(fs)
            throw RuntimeException("GL program link failed: $log")
        }
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
    }

    fun use() {
        GLES30.glUseProgram(programId)
    }

    fun uniformLocation(name: String): Int = GLES30.glGetUniformLocation(programId, name)

    fun release() {
        GLES30.glDeleteProgram(programId)
    }

    private fun compileShader(type: Int, src: String): Int {
        val id = GLES30.glCreateShader(type)
        GLES30.glShaderSource(id, src)
        GLES30.glCompileShader(id)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(id, GLES30.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(id)
            GLES30.glDeleteShader(id)
            throw RuntimeException("GL shader compile failed: $log")
        }
        return id
    }

    companion object {
        const val QUAD_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;
uniform mat4 uTexMatrix;
out vec2 vTexCoord;
void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
}
"""

        private fun stage4FragmentShader(isExternalOes: Boolean): String {
            val ext = if (isExternalOes) "#extension GL_OES_EGL_image_external_essl3 : require\n" else ""
            val samplerType = if (isExternalOes) "samplerExternalOES" else "sampler2D"
            return """#version 300 es
$ext
precision highp float;

in vec2 vTexCoord;
out vec4 fragColor;

uniform $samplerType uSourceTex;
uniform sampler2D uToneLut;
uniform vec3 uWhiteBalance;
uniform mat3 uCcm;
uniform int uApplyToneCurve;
uniform float uStrength;

vec3 srgbToLinear(vec3 c) {
    vec3 clamped = clamp(c, 0.0, 1.0);
    vec3 low = clamped / 12.92;
    vec3 safeBase = max(clamped, vec3(0.04045));
    vec3 high = pow((safeBase + 0.055) / 1.055, vec3(2.4));
    return mix(low, high, step(vec3(0.04045), clamped));
}

vec3 linearToSrgb(vec3 c) {
    vec3 pos = max(c, vec3(0.0));
    vec3 low = 12.92 * pos;
    vec3 safeBase = max(pos, vec3(0.0031308));
    vec3 high = min(vec3(1.0), 1.055 * pow(safeBase, vec3(1.0 / 2.4)) - 0.055);
    return mix(low, high, step(vec3(0.0031308), pos));
}

vec3 softClipLinear(vec3 x) {
    vec3 pos = max(x, vec3(0.0));
    vec3 rolled = 0.94 + 0.06 * tanh((pos - 0.94) / 0.06);
    return mix(pos, rolled, step(vec3(0.94), pos));
}

float sampleLut(float x) {
    float coord = (clamp(x, 0.0, 1.0) * 255.0 + 0.5) / 256.0;
    return texture(uToneLut, vec2(coord, 0.5)).r;
}

void main() {
    vec4 src = texture(uSourceTex, vTexCoord);
    vec3 orig = clamp(src.rgb, 0.0, 1.0);
    float s = clamp(uStrength, 0.0, 1.0);
    if (s <= 1e-4) {
        fragColor = vec4(orig, 1.0);
        return;
    }

    vec3 lin = srgbToLinear(orig) * uWhiteBalance;

    if (uApplyToneCurve == 1) {
        vec3 wbSrgb = linearToSrgb(softClipLinear(lin));
        float yIn = dot(wbSrgb, vec3(0.2126, 0.7152, 0.0722));
        float yOut = sampleLut(yIn);
        float sc = (yIn > 1e-4) ? (yOut / yIn) : 1.0;
        vec3 luma = clamp(wbSrgb * sc, 0.0, 1.0);
        vec3 perCh = vec3(
            sampleLut(wbSrgb.r),
            sampleLut(wbSrgb.g),
            sampleLut(wbSrgb.b)
        );
        lin = srgbToLinear(0.5 * luma + 0.5 * perCh);
    }

    vec3 corr = softClipLinear(uCcm * lin);
    vec3 cal = linearToSrgb(corr);
    vec3 outRgb = mix(orig, cal, s);
    fragColor = vec4(outRgb, 1.0);
}
"""
        }

        val OES_STAGE4_FRAGMENT_SHADER: String = stage4FragmentShader(isExternalOes = true)
        val TEX2D_STAGE4_FRAGMENT_SHADER: String = stage4FragmentShader(isExternalOes = false)

        const val BLIT_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPosition;
layout(location = 1) in vec2 aTexCoord;
out vec2 vTexCoord;
void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
    vTexCoord = aTexCoord;
}
"""

        const val BLIT_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vTexCoord;
out vec4 fragColor;
uniform sampler2D uTex;
void main() {
    fragColor = texture(uTex, vTexCoord);
}
"""
    }
}
