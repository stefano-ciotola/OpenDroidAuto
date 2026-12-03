#pragma once

#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <cstdint>
#include <string>

struct ANativeWindow;

// Draws I420 pictures on a window with OpenGL ES 2: the three planes go to
// luminance textures and a shader converts them to RGB (BT.601, video range,
// what H.264 streams without colour information use). As hu15
// (github.com/omgmog/hu15) does on the same Tegra 3 head units.
//
// EGL binds the context to the calling thread: init(), draw() and release()
// must all run on the same thread.
class GlesYuvRenderer {
public:
    GlesYuvRenderer() = default;
    ~GlesYuvRenderer();

    GlesYuvRenderer(const GlesYuvRenderer&) = delete;
    GlesYuvRenderer& operator=(const GlesYuvRenderer&) = delete;

    // Before init(): dither for a 16-bit display. A 565 surface is dithered anyway.
    void setDither(bool requested) { ditherRequested_ = requested; }
    bool init(ANativeWindow* window, std::string* error);

    // Uploads the planes (strides in bytes), draws and swaps.
    bool draw(const uint8_t* y, const uint8_t* u, const uint8_t* v,
              int width, int height, int strideY, int strideC);

    void release();

    // "NVIDIA Corporation NVIDIA Tegra 3 ..." from the driver, for the summary.
    const std::string& renderer() const { return renderer_; }
    // The window's size, as EGL sees it.
    int surfaceWidth() const { return surfaceWidth_; }
    int surfaceHeight() const { return surfaceHeight_; }
    // "888" or "565": the colour depth of the window surface. 565 draws
    // gradients in visible bands.
    const char* depthName() const { return greenBits_ >= 8 ? "888" : "565"; }
    // " dither", " dither failed" (shader refused, plain one in use) or "".
    const char* ditherName() const { return dither_ ? " dither" : (ditherFailed_ ? " dither failed" : ""); }

private:
    void upload(int plane, const uint8_t* data, int width, int height);
    bool fail(const char* what, std::string* error);

    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLSurface surface_ = EGL_NO_SURFACE;
    EGLContext context_ = EGL_NO_CONTEXT;
    GLuint program_ = 0;
    GLuint textures_[3] = {0, 0, 0};
    int textureWidth_[3] = {0, 0, 0};
    int textureHeight_[3] = {0, 0, 0};
    GLint position_ = -1;
    GLint texCoord_ = -1;
    GLint scaleY_ = -1;
    GLint scaleC_ = -1;
    EGLint surfaceWidth_ = 0;
    EGLint surfaceHeight_ = 0;
    EGLint greenBits_ = 0;
    bool ditherRequested_ = false;
    bool dither_ = false;
    bool ditherFailed_ = false;
    bool swapFailed_ = false;
    std::string renderer_;
};
