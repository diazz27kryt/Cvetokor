package ru.cvetokor.live;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.view.Surface;

/**
 * Полный режим: захватывает экран через MediaProjection, прогоняет через GlRenderer
 * и показывает результат в оверлее GradeService.
 */
public class CaptureService extends Service
        implements SharedPreferences.OnSharedPreferenceChangeListener {

    private static final String CHANNEL = "cvetokor";

    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences sp;
    private MediaProjection projection;
    private VirtualDisplay display;
    private GlRenderer gl;
    private boolean started;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // startForeground нужно вызвать сразу, иначе система убьёт приложение.
        startFg();

        final GradeService gs = GradeService.instance;
        Intent data = intent == null ? null : (Intent) intent.getParcelableExtra("data");
        int resultCode = intent == null ? 0 : intent.getIntExtra("rc", 0);

        if (started) return START_NOT_STICKY;
        if (gs == null || data == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        started = true;

        sp = Grade.prefs(this);
        sp.registerOnSharedPreferenceChangeListener(this);

        MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        projection = mpm.getMediaProjection(resultCode, data);
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        stopSelf();
                    }
                });
            }
        }, main);

        final GlRenderer renderer = new GlRenderer();
        gl = renderer;
        renderer.setGrade(Grade.load(sp));

        final int[] size = gs.screenSize();
        final int dpi = getResources().getDisplayMetrics().densityDpi;
        renderer.start(size[0], size[1], new GlRenderer.InputReady() {
            @Override
            public void onInput(final Surface inSurface) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (projection == null || display != null) return;
                        display = projection.createVirtualDisplay("cvetokor",
                                size[0], size[1], dpi,
                                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                                inSurface, null, null);
                    }
                });
            }
        });

        gs.showGl(new GradeService.Sink() {
            @Override
            public void onSurface(Surface s) {
                renderer.setOutput(s);
                // при повороте экрана размер меняется — подгоняем захват
                GradeService g = GradeService.instance;
                if (g != null && display != null) {
                    int[] sz = g.screenSize();
                    renderer.resizeInput(sz[0], sz[1]);
                    display.resize(sz[0], sz[1], getResources().getDisplayMetrics().densityDpi);
                }
            }

            @Override
            public void onGone() {
                renderer.clearOutput();
            }
        });

        return START_NOT_STICKY;
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences p, String key) {
        if (!p.getBoolean("enabled", false) || p.getInt("mode", 0) != 1) {
            stopSelf();
            return;
        }
        if (gl != null) gl.setGrade(Grade.load(p));
    }

    @Override
    public void onDestroy() {
        if (sp != null) {
            sp.unregisterOnSharedPreferenceChangeListener(this);
            // если проекцию остановили извне — фильтр считается выключенным
            if (sp.getBoolean("enabled", false) && sp.getInt("mode", 0) == 1) {
                sp.edit().putBoolean("enabled", false).apply();
            }
        }
        GradeService gs = GradeService.instance;
        if (gs != null) gs.hideGl();
        if (display != null) {
            display.release();
            display = null;
        }
        if (projection != null) {
            MediaProjection p = projection;
            projection = null;
            try {
                p.stop();
            } catch (RuntimeException ignored) {
            }
        }
        if (gl != null) {
            gl.stop();
            gl = null;
        }
        super.onDestroy();
    }

    private void startFg() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Цветокор", NotificationManager.IMPORTANCE_LOW));
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Цветокор работает")
                .setContentText("Нажми, чтобы открыть настройки")
                .setSmallIcon(R.drawable.ic_tile)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else {
            startForeground(1, n);
        }
    }
}
