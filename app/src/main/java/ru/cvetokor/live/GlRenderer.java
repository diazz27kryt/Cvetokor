package ru.cvetokor.live;

import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * Берёт кадры экрана (SurfaceTexture), прогоняет через шейдер цветокора
 * и рисует в Surface оверлея. Всё работает в отдельном потоке.
 */
final class GlRenderer implements SurfaceTexture.OnFrameAvailableListener {

    interface InputReady {
        void onInput(Surface s);
    }

    private static final String TAG = "Cvetokor";

    private static final String VS =
            "uniform mat4 uStm;\n"
                    + "attribute vec4 aPos;\n"
                    + "attribute vec2 aTex;\n"
                    + "varying vec2 vTex;\n"
                    + "void main() {\n"
                    + "  gl_Position = aPos;\n"
                    + "  vTex = (uStm * vec4(aTex, 0.0, 1.0)).xy;\n"
                    + "}\n";

    private static final String FS =
            "#extension GL_OES_EGL_image_external : require\n"
                    + "precision mediump float;\n"
                    + "varying vec2 vTex;\n"
                    + "uniform samplerExternalOES uTex;\n"
                    + "uniform float uBright;\n"
                    + "uniform float uContrast;\n"
                    + "uniform float uSat;\n"
                    + "uniform float uWarm;\n"
                    + "uniform float uVig;\n"
                    + "void main() {\n"
                    + "  vec3 c = texture2D(uTex, vTex).rgb;\n"
                    + "  c += uBright;\n"
                    + "  c = (c - 0.5) * uContrast + 0.5;\n"
                    + "  float l = dot(c, vec3(0.2126, 0.7152, 0.0722));\n"
                    + "  c = mix(vec3(l), c, uSat);\n"
                    + "  c.r += uWarm * 0.08;\n"
                    + "  c.g += uWarm * 0.015;\n"
                    + "  c.b -= uWarm * 0.08;\n"
                    + "  vec2 d = vTex - 0.5;\n"
                    + "  c *= 1.0 - uVig * dot(d, d) * 2.2;\n"
                    + "  gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);\n"
                    + "}\n";

    private final HandlerThread thread = new HandlerThread("cvetokor-gl");
    private volatile Handler handler;
    private volatile Grade grade = new Grade();

    private EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
    private EGLContext ctx = EGL14.EGL_NO_CONTEXT;
    private EGLConfig cfg;
    private EGLSurface pbuf = EGL14.EGL_NO_SURFACE;
    private EGLSurface win = EGL14.EGL_NO_SURFACE;
    private Surface curOut;

    private int prog;
    private int tex;
    private int aPos, aTex, uStm, uTex, uBright, uContrast, uSat, uWarm, uVig;
    private FloatBuffer quad;

    private SurfaceTexture st;
    private Surface inSurface;
    private final float[] stm = new float[16];
    private boolean hasFrame;
    private boolean released;

    // ---- API (можно вызывать с любого потока) ----

    void start(final int width, final int height, final InputReady cb) {
        thread.start();
        handler = new Handler(thread.getLooper());
        handler.post(new Runnable() {
            @Override
            public void run() {
                initEgl();
                initGl();
                st = new SurfaceTexture(tex);
                st.setDefaultBufferSize(width, height);
                st.setOnFrameAvailableListener(GlRenderer.this, handler);
                inSurface = new Surface(st);
                cb.onInput(inSurface);
            }
        });
    }

    void setGrade(Grade g) {
        grade = g;
        Handler hd = handler;
        if (hd != null) {
            hd.post(new Runnable() {
                @Override
                public void run() {
                    drawFrame(false);
                }
            });
        }
    }

    void resizeInput(final int width, final int height) {
        Handler hd = handler;
        if (hd == null) return;
        hd.post(new Runnable() {
            @Override
            public void run() {
                if (st != null) st.setDefaultBufferSize(width, height);
            }
        });
    }

    void setOutput(final Surface s) {
        Handler hd = handler;
        if (hd == null) return;
        hd.post(new Runnable() {
            @Override
            public void run() {
                if (released) return;
                if (s == curOut && win != EGL14.EGL_NO_SURFACE) return;
                dropWindow();
                curOut = s;
                win = EGL14.eglCreateWindowSurface(dpy, cfg, s, new int[]{EGL14.EGL_NONE}, 0);
                if (win == EGL14.EGL_NO_SURFACE) {
                    Log.e(TAG, "eglCreateWindowSurface failed");
                    return;
                }
                EGL14.eglMakeCurrent(dpy, win, win, ctx);
                drawFrame(false);
            }
        });
    }

    void clearOutput() {
        Handler hd = handler;
        if (hd == null) return;
        hd.post(new Runnable() {
            @Override
            public void run() {
                dropWindow();
            }
        });
    }

    void stop() {
        Handler hd = handler;
        if (hd == null) return;
        hd.post(new Runnable() {
            @Override
            public void run() {
                released = true;
                dropWindow();
                if (st != null) {
                    st.setOnFrameAvailableListener(null);
                    st.release();
                    st = null;
                }
                if (inSurface != null) {
                    inSurface.release();
                    inSurface = null;
                }
                if (dpy != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_CONTEXT);
                    if (pbuf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, pbuf);
                    if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx);
                    EGL14.eglTerminate(dpy);
                }
                dpy = EGL14.EGL_NO_DISPLAY;
                thread.quitSafely();
            }
        });
    }

    // ---- поток GL ----

    @Override
    public void onFrameAvailable(SurfaceTexture t) {
        drawFrame(true);
    }

    private void initEgl() {
        dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] ver = new int[2];
        EGL14.eglInitialize(dpy, ver, 0, ver, 1);
        int[] attr = {
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
        };
        EGLConfig[] cfgs = new EGLConfig[1];
        int[] num = new int[1];
        EGL14.eglChooseConfig(dpy, attr, 0, cfgs, 0, 1, num, 0);
        cfg = cfgs[0];
        ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        pbuf = EGL14.eglCreatePbufferSurface(dpy, cfg,
                new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);
    }

    private void initGl() {
        prog = link(VS, FS);
        aPos = GLES20.glGetAttribLocation(prog, "aPos");
        aTex = GLES20.glGetAttribLocation(prog, "aTex");
        uStm = GLES20.glGetUniformLocation(prog, "uStm");
        uTex = GLES20.glGetUniformLocation(prog, "uTex");
        uBright = GLES20.glGetUniformLocation(prog, "uBright");
        uContrast = GLES20.glGetUniformLocation(prog, "uContrast");
        uSat = GLES20.glGetUniformLocation(prog, "uSat");
        uWarm = GLES20.glGetUniformLocation(prog, "uWarm");
        uVig = GLES20.glGetUniformLocation(prog, "uVig");

        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        tex = t[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        // x, y, u, v
        float[] q = {
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f
        };
        quad = ByteBuffer.allocateDirect(q.length * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        quad.put(q);
        quad.position(0);
    }

    private void drawFrame(boolean update) {
        if (released || st == null) return;
        if (update) {
            try {
                st.updateTexImage();
                hasFrame = true;
            } catch (RuntimeException e) {
                Log.e(TAG, "updateTexImage failed", e);
                return;
            }
        }
        if (!hasFrame || win == EGL14.EGL_NO_SURFACE) return;

        st.getTransformMatrix(stm);
        int[] sz = new int[2];
        EGL14.eglQuerySurface(dpy, win, EGL14.EGL_WIDTH, sz, 0);
        EGL14.eglQuerySurface(dpy, win, EGL14.EGL_HEIGHT, sz, 1);
        GLES20.glViewport(0, 0, sz[0], sz[1]);

        GLES20.glUseProgram(prog);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
        GLES20.glUniform1i(uTex, 0);
        GLES20.glUniformMatrix4fv(uStm, 1, false, stm, 0);

        Grade g = grade;
        GLES20.glUniform1f(uBright, g.bright);
        GLES20.glUniform1f(uContrast, g.contrast);
        GLES20.glUniform1f(uSat, g.sat);
        GLES20.glUniform1f(uWarm, g.warm);
        GLES20.glUniform1f(uVig, g.vig);

        quad.position(0);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(aPos);
        quad.position(2);
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(aTex);

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        EGL14.eglSwapBuffers(dpy, win);
    }

    private void dropWindow() {
        if (win != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(dpy, pbuf, pbuf, ctx);
            EGL14.eglDestroySurface(dpy, win);
            win = EGL14.EGL_NO_SURFACE;
        }
        curOut = null;
    }

    private static int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) Log.e(TAG, "shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private static int link(String vs, String fs) {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, vs));
        GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, fs));
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) Log.e(TAG, "link: " + GLES20.glGetProgramInfoLog(p));
        return p;
    }
}
