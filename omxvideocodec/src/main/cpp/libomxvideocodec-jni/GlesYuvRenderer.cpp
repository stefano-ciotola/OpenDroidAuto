#include "GlesYuvRenderer.h"
#include <Log.h>
#include <android/native_window.h>
#include <cstdio>
#include <cstring>

namespace {

const char* kVertexShader =
        "attribute vec4 aPosition;\n"
        "attribute vec2 aTexCoord;\n"
        "varying vec2 vTexCoord;\n"
        "void main() {\n"
        "  gl_Position = aPosition;\n"
        "  vTexCoord = aTexCoord;\n"
        "}\n";

// The textures are as wide as the decoder's rows (stride), so the visible
// width is a fraction of them: uScaleY and uScaleC.
const char* kFragmentShader =
        "precision mediump float;\n"
        "varying vec2 vTexCoord;\n"
        "uniform sampler2D uTexY;\n"
        "uniform sampler2D uTexU;\n"
        "uniform sampler2D uTexV;\n"
        "uniform float uScaleY;\n"
        "uniform float uScaleC;\n"
        "void main() {\n"
        "  float y = texture2D(uTexY, vec2(vTexCoord.x * uScaleY, vTexCoord.y)).r;\n"
        "  float u = texture2D(uTexU, vec2(vTexCoord.x * uScaleC, vTexCoord.y)).r - 0.5;\n"
        "  float v = texture2D(uTexV, vec2(vTexCoord.x * uScaleC, vTexCoord.y)).r - 0.5;\n"
        "  y = 1.1644 * (y - 0.0627);\n"
        "  gl_FragColor = vec4(y + 1.5960 * v, y - 0.3918 * u - 0.8130 * v, y + 2.0172 * u, 1.0);\n"
        "}\n";

// The same conversion plus an ordered 4x4 Bayer dither of one 565 step,
// centred on zero: on a 16-bit surface or display the bands of a gradient
// become an even fine pattern. Used only when uDither is 1.
const char* kFragmentShaderDither =
        "precision mediump float;\n"
        "varying vec2 vTexCoord;\n"
        "uniform sampler2D uTexY;\n"
        "uniform sampler2D uTexU;\n"
        "uniform sampler2D uTexV;\n"
        "uniform float uScaleY;\n"
        "uniform float uScaleC;\n"
        "uniform float uDither;\n"
        "float bayer2(vec2 a) {\n"
        "  a = floor(a);\n"
        "  return fract(dot(a, vec2(0.5, a.y * 0.75)));\n"
        "}\n"
        "void main() {\n"
        "  float y = texture2D(uTexY, vec2(vTexCoord.x * uScaleY, vTexCoord.y)).r;\n"
        "  float u = texture2D(uTexU, vec2(vTexCoord.x * uScaleC, vTexCoord.y)).r - 0.5;\n"
        "  float v = texture2D(uTexV, vec2(vTexCoord.x * uScaleC, vTexCoord.y)).r - 0.5;\n"
        "  y = 1.1644 * (y - 0.0627);\n"
        "  vec3 rgb = vec3(y + 1.5960 * v, y - 0.3918 * u - 0.8130 * v, y + 2.0172 * u);\n"
        "  vec2 p = mod(floor(gl_FragCoord.xy), 4.0);\n"
        "  float t = bayer2(p) + bayer2(0.5 * p) * 0.25 - 0.46875;\n"
        "  rgb += uDither * t * vec3(1.0 / 31.0, 1.0 / 63.0, 1.0 / 31.0);\n"
        "  gl_FragColor = vec4(rgb, 1.0);\n"
        "}\n";

// x, y, s, t as a triangle strip: the picture's first row at the top.
const GLfloat kQuad[] = {
        -1.f, -1.f, 0.f, 1.f,
         1.f, -1.f, 1.f, 1.f,
        -1.f,  1.f, 0.f, 0.f,
         1.f,  1.f, 1.f, 0.f,
};

std::string hex(EGLint value) {
    char text[16];
    snprintf(text, sizeof(text), "0x%04x", static_cast<unsigned>(value));
    return text;
}

GLuint compile(GLenum type, const char* source, std::string* error) {
    const GLuint shader = glCreateShader(type);
    if (shader == 0) {
        *error = "glCreateShader";
        return 0;
    }
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint ok = GL_FALSE;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (ok != GL_TRUE) {
        char log[256] = "";
        glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
        *error = std::string(type == GL_VERTEX_SHADER ? "vertex" : "fragment") + " shader: " + log;
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

} // namespace

GlesYuvRenderer::~GlesYuvRenderer() {
    release();
}

bool GlesYuvRenderer::fail(const char* what, std::string* error) {
    *error = std::string(what) + " " + hex(eglGetError());
    Log_e("software video: %s", error->c_str());
    release();
    return false;
}

bool GlesYuvRenderer::init(ANativeWindow* window, std::string* error) {
    if (window == nullptr) {
        *error = "no window";
        return false;
    }
    display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (display_ == EGL_NO_DISPLAY || !eglInitialize(display_, nullptr, nullptr)) {
        return fail("eglInitialize", error);
    }

    const EGLint rgb888[] = {EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                             EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE};
    const EGLint rgb565[] = {EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                             EGL_RED_SIZE, 5, EGL_GREEN_SIZE, 6, EGL_BLUE_SIZE, 5, EGL_NONE};
    EGLConfig config = nullptr;
    EGLint count = 0;
    if ((!eglChooseConfig(display_, rgb888, &config, 1, &count) || count < 1)
            && (!eglChooseConfig(display_, rgb565, &config, 1, &count) || count < 1)) {
        return fail("eglChooseConfig", error);
    }
    eglGetConfigAttrib(display_, config, EGL_GREEN_SIZE, &greenBits_);
    EGLint format = 0;
    if (eglGetConfigAttrib(display_, config, EGL_NATIVE_VISUAL_ID, &format)) {
        ANativeWindow_setBuffersGeometry(window, 0, 0, format);
    }

    surface_ = eglCreateWindowSurface(display_, config, window, nullptr);
    if (surface_ == EGL_NO_SURFACE) {
        return fail("eglCreateWindowSurface", error);
    }
    const EGLint contextAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE};
    context_ = eglCreateContext(display_, config, EGL_NO_CONTEXT, contextAttribs);
    if (context_ == EGL_NO_CONTEXT) {
        return fail("eglCreateContext", error);
    }
    if (!eglMakeCurrent(display_, surface_, surface_, context_)) {
        return fail("eglMakeCurrent", error);
    }
    // Do not wait for the display's refresh: a frame goes out as soon as it
    // is drawn, a later one replaces it.
    eglSwapInterval(display_, 0);
    eglQuerySurface(display_, surface_, EGL_WIDTH, &surfaceWidth_);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &surfaceHeight_);

    const auto* name = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    renderer_ = name != nullptr ? name : "?";

    const GLuint vertex = compile(GL_VERTEX_SHADER, kVertexShader, error);
    dither_ = ditherRequested_ || greenBits_ < 8;
    GLuint fragment = 0;
    if (vertex != 0 && dither_) {
        fragment = compile(GL_FRAGMENT_SHADER, kFragmentShaderDither, error);
        if (fragment == 0) {
            // Never lose the picture over the dither: the plain shader instead.
            Log_w("software video: dither shader refused (%s), plain shader", error->c_str());
            dither_ = false;
            ditherFailed_ = true;
        }
    }
    if (vertex != 0 && fragment == 0) {
        fragment = compile(GL_FRAGMENT_SHADER, kFragmentShader, error);
    }
    if (vertex == 0 || fragment == 0) {
        Log_e("software video: %s", error->c_str());
        if (vertex != 0) glDeleteShader(vertex);
        release();
        return false;
    }
    program_ = glCreateProgram();
    glAttachShader(program_, vertex);
    glAttachShader(program_, fragment);
    glLinkProgram(program_);
    glDeleteShader(vertex);
    glDeleteShader(fragment);
    GLint linked = GL_FALSE;
    glGetProgramiv(program_, GL_LINK_STATUS, &linked);
    if (linked != GL_TRUE) {
        char log[256] = "";
        glGetProgramInfoLog(program_, sizeof(log), nullptr, log);
        *error = std::string("link: ") + log;
        Log_e("software video: %s", error->c_str());
        release();
        return false;
    }
    glUseProgram(program_);
    position_ = glGetAttribLocation(program_, "aPosition");
    texCoord_ = glGetAttribLocation(program_, "aTexCoord");
    scaleY_ = glGetUniformLocation(program_, "uScaleY");
    scaleC_ = glGetUniformLocation(program_, "uScaleC");
    const GLint ditherLocation = glGetUniformLocation(program_, "uDither");
    if (ditherLocation >= 0) {
        glUniform1f(ditherLocation, dither_ ? 1.0f : 0.0f);
    }

    glGenTextures(3, textures_);
    const char* samplers[3] = {"uTexY", "uTexU", "uTexV"};
    for (int plane = 0; plane < 3; ++plane) {
        glActiveTexture(GL_TEXTURE0 + plane);
        glBindTexture(GL_TEXTURE_2D, textures_[plane]);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glUniform1i(glGetUniformLocation(program_, samplers[plane]), plane);
    }

    glVertexAttribPointer(position_, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), kQuad);
    glVertexAttribPointer(texCoord_, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), kQuad + 2);
    glEnableVertexAttribArray(position_);
    glEnableVertexAttribArray(texCoord_);

    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_BLEND);
    glDisable(GL_DITHER);
    glViewport(0, 0, surfaceWidth_, surfaceHeight_);
    glClearColor(0.f, 0.f, 0.f, 1.f);
    glClear(GL_COLOR_BUFFER_BIT);
    eglSwapBuffers(display_, surface_);

    if (Log::isInfo()) Log_i("software video: GLES2 on %s, window %dx%d, format %d",
                             renderer_.c_str(), surfaceWidth_, surfaceHeight_, format);
    return true;
}

void GlesYuvRenderer::upload(int plane, const uint8_t* data, int width, int height) {
    glActiveTexture(GL_TEXTURE0 + plane);
    if (textureWidth_[plane] != width || textureHeight_[plane] != height) {
        glTexImage2D(GL_TEXTURE_2D, 0, GL_LUMINANCE, width, height, 0, GL_LUMINANCE, GL_UNSIGNED_BYTE, data);
        textureWidth_[plane] = width;
        textureHeight_[plane] = height;
    } else {
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, height, GL_LUMINANCE, GL_UNSIGNED_BYTE, data);
    }
}

bool GlesYuvRenderer::draw(const uint8_t* y, const uint8_t* u, const uint8_t* v,
                           int width, int height, int strideY, int strideC) {
    if (context_ == EGL_NO_CONTEXT || y == nullptr || u == nullptr || v == nullptr
            || width <= 0 || height <= 0 || strideY < width || strideC <= 0) {
        return false;
    }
    EGLint w = 0;
    EGLint h = 0;
    eglQuerySurface(display_, surface_, EGL_WIDTH, &w);
    eglQuerySurface(display_, surface_, EGL_HEIGHT, &h);
    if (w != surfaceWidth_ || h != surfaceHeight_) {
        surfaceWidth_ = w;
        surfaceHeight_ = h;
        glViewport(0, 0, surfaceWidth_, surfaceHeight_);
    }

    const int chromaHeight = (height + 1) / 2;
    upload(0, y, strideY, height);
    upload(1, u, strideC, chromaHeight);
    upload(2, v, strideC, chromaHeight);
    glUniform1f(scaleY_, static_cast<GLfloat>(width) / strideY);
    glUniform1f(scaleC_, static_cast<GLfloat>((width + 1) / 2) / strideC);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

    if (!eglSwapBuffers(display_, surface_)) {
        if (!swapFailed_) {
            swapFailed_ = true;
            Log_e("software video: eglSwapBuffers %s", hex(eglGetError()).c_str());
        }
        return false;
    }
    return true;
}

void GlesYuvRenderer::release() {
    if (display_ == EGL_NO_DISPLAY) {
        return;
    }
    if (context_ != EGL_NO_CONTEXT && eglGetCurrentContext() == context_) {
        if (program_ != 0) {
            glDeleteProgram(program_);
        }
        if (textures_[0] != 0) {
            glDeleteTextures(3, textures_);
        }
    }
    program_ = 0;
    textures_[0] = textures_[1] = textures_[2] = 0;
    eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (context_ != EGL_NO_CONTEXT) {
        eglDestroyContext(display_, context_);
        context_ = EGL_NO_CONTEXT;
    }
    if (surface_ != EGL_NO_SURFACE) {
        eglDestroySurface(display_, surface_);
        surface_ = EGL_NO_SURFACE;
    }
    // No eglTerminate: the display is shared with the rest of the process.
    display_ = EGL_NO_DISPLAY;
}
