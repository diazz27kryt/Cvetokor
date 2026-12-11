package ru.cvetokor.live;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Служба спец. возможностей. Нужна только ради окон типа TYPE_ACCESSIBILITY_OVERLAY:
 * они «доверенные», поэтому касания проходят сквозь них в игру (в Android 12+ обычные
 * оверлеи с непрозрачностью больше 0.8 блокируют касания).
 *
 * Лёгкий режим: полупрозрачная тонировка + затемнение + виньетка.
 * Полный режим: SurfaceView, в который CaptureService рисует отфильтрованную копию экрана.
 */
public class GradeService extends AccessibilityService
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    interface Sink {
        void onSurface(Surface s);

        void onGone();
    }

    static volatile GradeService instance;

    static boolean isRunning() {
        return instance != null;
    }

    private WindowManager wm;
    private SharedPreferences sp;
    private LightView light;
    private SurfaceView glView;
    private Sink glSink;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        sp = Grade.prefs(this);
        sp.registerOnSharedPreferenceChangeListener(this);
        refresh();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    private void cleanup() {
        instance = null;
        if (sp != null) sp.unregisterOnSharedPreferenceChangeListener(this);
        if (light != null && wm != null) {
            try {
                wm.removeView(light);
            } catch (RuntimeException ignored) {
            }
        }
        light = null;
        hideGl();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        refresh();
    }

    private void refresh() {
        if (wm == null || sp == null) return;
        boolean enabled = sp.getBoolean("enabled", false);
        int mode = sp.getInt("mode", 0);

        if (enabled && mode == 0) {
            if (light == null) {
                light = new LightView(this);
                try {
                    wm.addView(light, params(false));
                } catch (RuntimeException e) {
                    light = null;
                    return;
                }
            }
            light.set(Grade.load(sp));
        } else if (light != null) {
            try {
                wm.removeView(light);
            } catch (RuntimeException ignored) {
            }
            light = null;
        }

        if (!(enabled && mode == 1)) hideGl();
    }

    private WindowManager.LayoutParams params(boolean secure) {
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (secure) flags |= WindowManager.LayoutParams.FLAG_SECURE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                flags,
                secure ? PixelFormat.OPAQUE : PixelFormat.TRANSLUCENT);
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return lp;
    }

    /** Размер экрана в пикселях с учётом текущего поворота. */
    int[] screenSize() {
        if (Build.VERSION.SDK_INT >= 30) {
            Rect b = wm.getMaximumWindowMetrics().getBounds();
            return new int[]{b.width(), b.height()};
        }
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        return new int[]{m.widthPixels, m.heightPixels};
    }

    /** Полный режим: показать окно, в которое будет рисовать CaptureService. */
    void showGl(Sink sink) {
        if (wm == null) return;
        hideGl();
        glSink = sink;
        SurfaceView sv = new SurfaceView(this);
        // Защищённая поверхность не попадает в захват экрана: иначе фильтр
        // «видел» бы сам себя и получилась бы петля обратной связи.
        sv.setSecure(true);
        sv.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) {
                Sink s = glSink;
                if (s != null) s.onSurface(holder.getSurface());
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                Sink s = glSink;
                if (s != null) s.onGone();
            }
        });
        glView = sv;
        try {
            wm.addView(sv, params(true));
        } catch (RuntimeException e) {
            glView = null;
            glSink = null;
        }
    }

    void hideGl() {
        SurfaceView v = glView;
        glView = null;
        if (v != null && wm != null) {
            try {
                wm.removeView(v);
            } catch (RuntimeException ignored) {
            }
        }
        glSink = null;
    }

    /** Лёгкий режим: рисуем тонировку, затемнение и виньетку обычным Canvas. */
    static final class LightView extends View {
        private Grade g = new Grade();
        private final Paint vigPaint = new Paint();

        LightView(Context c) {
            super(c);
        }

        void set(Grade grade) {
            g = grade;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();

            if (g.warm > 0f) {
                c.drawColor(Color.argb((int) (g.warm * 0.30f * 255f), 255, 140, 40));
            } else if (g.warm < 0f) {
                c.drawColor(Color.argb((int) (-g.warm * 0.25f * 255f), 60, 120, 255));
            }

            if (g.bright < 0f) {
                float a = Math.min(0.8f, -g.bright * 1.6f);
                c.drawColor(Color.argb((int) (a * 255f), 0, 0, 0));
            }

            if (g.vig > 0f) {
                float r = (float) Math.hypot(w, h) / 2f;
                int edge = Color.argb((int) (g.vig * 0.85f * 255f), 0, 0, 0);
                vigPaint.setShader(new RadialGradient(w / 2f, h / 2f, r,
                        new int[]{0x00000000, 0x00000000, edge},
                        new float[]{0f, 0.45f, 1f},
                        Shader.TileMode.CLAMP));
                c.drawRect(0f, 0f, w, h, vigPaint);
            }
        }
    }
}
