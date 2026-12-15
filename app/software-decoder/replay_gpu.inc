/* GLES2 accepts two unsigned bytes per texel even on devices without ten-bit
 * textures. Linear filtering both bytes and combining them in high precision
 * preserves interpolation across the 255 -> 256 boundary. */
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <android/log.h>

typedef struct ReplayGpu {
    EGLDisplay display;
    EGLContext context;
    EGLSurface surface;
    GLuint program, textures[4];
    GLint cutoff, last_texel, unpack, yuv, coeff, hdr;
    int depth, widths[3], heights[3];
    int transfer, gamut, logged, owns_display;
} ReplayGpu;

static const char *quad_shader =
    "attribute vec2 pos;varying highp vec2 uv;"
    "void main(){gl_Position=vec4(pos,0.,1.);uv=vec2(.5+.5*pos.x,.5-.5*pos.y);}";

static const char *color_shader =
    "precision highp float;varying highp vec2 uv;"
    "uniform highp sampler2D yPlane,uPlane,vPlane,cube;"
    "uniform vec3 cutoff,lastTexel;uniform vec2 unpackValue;"
    "uniform vec4 yuvRange,coeff;uniform float hdr;"
    "float plane(highp sampler2D tex,float extent,float last){return dot(texture2D(tex,"
    " vec2(min(uv.x*extent,last),uv.y)).ra,unpackValue);}"
    "void main(){float y=(plane(yPlane,cutoff.x,lastTexel.x)-yuvRange.x)*yuvRange.y;"
    " float u=(plane(uPlane,cutoff.y,lastTexel.y)-yuvRange.z)*yuvRange.w;"
    " float v=(plane(vPlane,cutoff.z,lastTexel.z)-yuvRange.z)*yuvRange.w;"
    " vec3 rgb=clamp(vec3(y+coeff.x*v,y-coeff.y*u-coeff.z*v,y+coeff.w*u),0.,1.);"
    " if(hdr>.5){vec3 pt=rgb*32.;float z=floor(pt.b);"
    " vec2 a=vec2((33.*z+pt.r+.5)/1089.,(pt.g+.5)/33.);"
    " vec2 b=vec2((33.*min(32.,z+1.)+pt.r+.5)/1089.,a.y);"
    " rgb=mix(texture2D(cube,a).rgb,texture2D(cube,b).rgb,fract(pt.b));}"
    " gl_FragColor=vec4(rgb,1.);}";

static GLuint gpu_shader(GLenum type, const char *source) {
    GLuint shader = glCreateShader(type);
    glShaderSource(shader, 1, &source, NULL);
    glCompileShader(shader);
    GLint valid = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &valid);
    if (valid) return shader;
    glDeleteShader(shader);
    return 0;
}

static void gpu_close(ReplayGpu *gpu) {
    if (!gpu) return;
    if (gpu->display != EGL_NO_DISPLAY) {
        if (gpu->context != EGL_NO_CONTEXT) {
            if (eglGetCurrentContext() == gpu->context)
                eglMakeCurrent(gpu->display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            eglDestroyContext(gpu->display, gpu->context);
        }
        if (gpu->surface != EGL_NO_SURFACE) eglDestroySurface(gpu->display, gpu->surface);
        if (gpu->owns_display) eglTerminate(gpu->display);
    }
    free(gpu);
}

static ReplayGpu *gpu_open(ANativeWindow *window, int width, int height) {
    static const EGLint config_attrs[] = {EGL_SURFACE_TYPE,EGL_WINDOW_BIT,
        EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,
        EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_NONE};
    static const EGLint context_attrs[] = {EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE};
    static const char *const samplers[] = {"yPlane","uPlane","vPlane","cube"};
    ReplayGpu *gpu = calloc(1, sizeof(*gpu));
    if (!gpu) return NULL;
    gpu->transfer = -1;
    gpu->display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    EGLConfig config;
    EGLint count, visual;
    // An export can temporarily switch away from an existing compositor on the same display.
    if (gpu->display != EGL_NO_DISPLAY && eglGetCurrentDisplay() != gpu->display) {
        if (!eglInitialize(gpu->display,NULL,NULL)) goto fail;
        gpu->owns_display = 1;
    }
    if (gpu->display == EGL_NO_DISPLAY ||
            !eglChooseConfig(gpu->display,config_attrs,&config,1,&count) || !count ||
            !eglGetConfigAttrib(gpu->display,config,EGL_NATIVE_VISUAL_ID,&visual) ||
            ANativeWindow_setBuffersGeometry(window,width,height,visual) != 0) goto fail;
    gpu->context = eglCreateContext(gpu->display,config,EGL_NO_CONTEXT,context_attrs);
    gpu->surface = eglCreateWindowSurface(gpu->display,config,window,NULL);
    if (!gpu->context || !gpu->surface ||
            !eglMakeCurrent(gpu->display,gpu->surface,gpu->surface,gpu->context)) goto fail;
    eglSwapInterval(gpu->display,0);
    GLuint vs = gpu_shader(GL_VERTEX_SHADER,quad_shader), fs = gpu_shader(GL_FRAGMENT_SHADER,color_shader);
    if (!vs || !fs) goto fail;
    gpu->program = glCreateProgram();
    glAttachShader(gpu->program,vs);
    glAttachShader(gpu->program,fs);
    glBindAttribLocation(gpu->program,0,"pos");
    glLinkProgram(gpu->program);
    glDeleteShader(vs);
    glDeleteShader(fs);
    GLint valid;
    glGetProgramiv(gpu->program, GL_LINK_STATUS, &valid);
    if (!valid) goto fail;
    glUseProgram(gpu->program);
    glGenTextures(4,gpu->textures);
    for (int i=0; i<4; ++i) {
        glActiveTexture(GL_TEXTURE0+i);
        glBindTexture(GL_TEXTURE_2D,gpu->textures[i]);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glUniform1i(glGetUniformLocation(gpu->program,samplers[i]),i);
    }
    uint8_t black[4] = {0,0,0,255};
    glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,1,1,0,GL_RGBA,GL_UNSIGNED_BYTE,black);
    gpu->cutoff = glGetUniformLocation(gpu->program,"cutoff");
    gpu->last_texel = glGetUniformLocation(gpu->program,"lastTexel");
    gpu->unpack = glGetUniformLocation(gpu->program,"unpackValue");
    gpu->yuv = glGetUniformLocation(gpu->program,"yuvRange");
    gpu->coeff = glGetUniformLocation(gpu->program,"coeff");
    gpu->hdr = glGetUniformLocation(gpu->program,"hdr");
    static const GLfloat quad[] = {-1,-1,1,-1,-1,1,1,1};
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0,2,GL_FLOAT,GL_FALSE,0,quad);
    glPixelStorei(GL_UNPACK_ALIGNMENT,1);
    if (glGetError() != GL_NO_ERROR) goto fail;
    return gpu;
fail:
    gpu_close(gpu);
    return NULL;
}

static int gpu_tone_lut(SoftwareVideo *video, ReplayGpu *gpu) {
    int transfer = video->frame->color_trc;
    int hdr = transfer == AVCOL_TRC_SMPTE2084 || transfer == AVCOL_TRC_ARIB_STD_B67;
    glUniform1f(gpu->hdr, hdr ? 1.f : 0.f);
    if (!hdr) return 0;
    prepare_tone_map(video, transfer, video->frame->color_primaries);
    if (gpu->transfer == transfer && gpu->gamut == video->to_srgb_gamut) return 0;
    uint8_t *cube = malloc(33*33*33*4);
    if (!cube) return -1;
    for (int g=0; g<33; ++g) {
        for (int b=0; b<33; ++b) {
            for (int r=0; r<33; ++r) {
                uint8_t *pixel=cube+4*((g*33+b)*33+r);
                pixel[0]=(r*255+16)/32; pixel[1]=(g*255+16)/32;
                pixel[2]=(b*255+16)/32; pixel[3]=255;
                tone_pixel(video,pixel);
            }
        }
    }
    glActiveTexture(GL_TEXTURE3);
    glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,33*33,33,0,GL_RGBA,GL_UNSIGNED_BYTE,cube);
    free(cube);
    gpu->transfer=transfer;
    gpu->gamut=video->to_srgb_gamut;
    return 0;
}

static int gpu_render(SoftwareVideo *video, int width, int height) {
    const AVFrame *frame=video->frame;
    int depth = frame->format == AV_PIX_FMT_YUV420P10LE ? 2 : 1;
    if (depth == 1 && frame->format != AV_PIX_FMT_YUV420P && frame->format != AV_PIX_FMT_YUVJ420P) return -1;
    if (!video->gpu) video->gpu=gpu_open(video->window,width,height);
    ReplayGpu *gpu=video->gpu;
    if (!gpu) return -1;
    if (eglGetCurrentContext()!=gpu->context &&
            !eglMakeCurrent(gpu->display,gpu->surface,gpu->surface,gpu->context)) return -1;
    if (gpu_tone_lut(video,gpu)<0) return -1;
    GLfloat extents[3], last_texels[3];
    for (int i=0; i<3; i++) {
        int width = i ? (frame->width+1)/2 : frame->width;
        int height = i ? (frame->height+1)/2 : frame->height;
        int pitch = frame->linesize[i]/depth;
        if (pitch < width || pitch > MAX_CODED_EDGE+256 || !frame->data[i]) return -1;
        glActiveTexture(GL_TEXTURE0+i);
        GLenum fmt = depth == 2 ? GL_LUMINANCE_ALPHA : GL_LUMINANCE;
        if (gpu->depth!=depth || gpu->widths[i]!=pitch || gpu->heights[i]!=height) {
            glTexImage2D(GL_TEXTURE_2D,0,fmt,pitch,height,0,fmt,GL_UNSIGNED_BYTE,NULL);
            gpu->widths[i]=pitch;
            gpu->heights[i]=height;
        }
        /* FFmpeg allows padding between visible rows. On the last row read only
         * actual pixels so cropped frames never cause an out-of-bounds read. */
        if (width==pitch) {
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,width,height,fmt,GL_UNSIGNED_BYTE,frame->data[i]);
        } else {
            if (height>1) glTexSubImage2D(GL_TEXTURE_2D,0,0,0,pitch,height-1,fmt,GL_UNSIGNED_BYTE,frame->data[i]);
            glTexSubImage2D(GL_TEXTURE_2D,0,0,height-1,width,1,fmt,GL_UNSIGNED_BYTE,
                    frame->data[i]+(size_t)(height-1)*frame->linesize[i]);
        }
        extents[i]=(float)width/pitch;
        last_texels[i]=(width-.5f)/pitch;
    }
    gpu->depth=depth;
    glUniform3fv(gpu->cutoff,1,extents);
    glUniform3fv(gpu->last_texel,1,last_texels);
    float maximum = depth==2 ? 1023.f : 255.f;
    float step = depth==2 ? 4.f : 1.f;
    glUniform2f(gpu->unpack,255.f/maximum,depth==2 ? 65280.f/maximum : 0.f);
    int full = frame->color_range==AVCOL_RANGE_JPEG || frame->format==AV_PIX_FMT_YUVJ420P;
    glUniform4f(gpu->yuv,full ? 0 : 16.f*step/maximum,full ? 1 : maximum/(219.f*step),
            128.f*step/maximum,full ? 1 : maximum/(224.f*step));
    double kr=.2126,kb=.0722;
    switch (source_matrix(frame)) {
        case SWS_CS_BT2020: kr=.2627; kb=.0593; break;
        case SWS_CS_ITU601: kr=.299; kb=.114; break;
        case SWS_CS_FCC: kr=.30; kb=.11; break;
        case SWS_CS_SMPTE240M: kr=.212; kb=.087; break;
    }
    double kg=1-kr-kb;
    glUniform4f(gpu->coeff,2*(1-kr),2*kb*(1-kb)/kg,2*kr*(1-kr)/kg,2*(1-kb));
    EGLint w=0,h=0;
    if (!eglQuerySurface(gpu->display,gpu->surface,EGL_WIDTH,&w) ||
            !eglQuerySurface(gpu->display,gpu->surface,EGL_HEIGHT,&h) || w<1 || h<1 ||
            (width>0 && (w!=width || h!=height))) return -1;
    glViewport(0,0,w,h);
    glDrawArrays(GL_TRIANGLE_STRIP,0,4);
    if (glGetError()!=GL_NO_ERROR || !eglSwapBuffers(gpu->display,gpu->surface)) return -1;
    if (!gpu->logged) {
        __android_log_print(ANDROID_LOG_INFO,"ReplaySoftwareVideo","GPU output %dx%d, source %dx%d, %s",
                w,h,frame->width,frame->height,(const char *)glGetString(GL_RENDERER));
        gpu->logged=1;
    }
    return 0;
}

