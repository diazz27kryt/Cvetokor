package ru.cvetokor.live;

import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Плитка в шторке: включить/выключить фильтр, не выходя из игры.
 * Лёгкий режим: выкл → текущий пресет → «Ночной» (если был «Яркий») → выкл.
 * Полный режим: плитка только выключает; включать надо из приложения (нужно разрешение на захват).
 */
public class FilterTile extends TileService {

    @Override
    public void onStartListening() {
        refresh();
    }

    @Override
    public void onClick() {
        SharedPreferences sp = Grade.prefs(this);
        boolean enabled = sp.getBoolean("enabled", false);
        int mode = sp.getInt("mode", 0);

        if (!GradeService.isRunning()) {
            openApp();
            return;
        }
        if (mode == 1) {
            if (enabled) sp.edit().putBoolean("enabled", false).apply();
            else openApp();
        } else if (!enabled) {
            sp.edit().putBoolean("enabled", true).apply();
        } else if (sp.getInt("preset", Grade.BRIGHT) == Grade.BRIGHT) {
            Grade.applyPreset(sp, Grade.NIGHT);
        } else {
            sp.edit().putBoolean("enabled", false).apply();
        }
        refresh();
    }

    private void openApp() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE));
        } else {
            startActivityAndCollapse(i);
        }
    }

    private void refresh() {
        Tile t = getQsTile();
        if (t == null) return;
        SharedPreferences sp = Grade.prefs(this);
        boolean on = sp.getBoolean("enabled", false) && GradeService.isRunning();
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.setLabel("Цветокор");
        if (Build.VERSION.SDK_INT >= 29) {
            t.setSubtitle(on ? Grade.name(sp.getInt("preset", Grade.BRIGHT)) : "Выкл");
        }
        t.updateTile();
    }
}
