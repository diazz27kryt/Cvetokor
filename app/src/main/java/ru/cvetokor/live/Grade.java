package ru.cvetokor.live;

import android.content.Context;
import android.content.SharedPreferences;

/** Параметры цветокора + пресеты + хранение в SharedPreferences. */
final class Grade {
    float bright = 0f;    // -0.5 .. 0.5
    float contrast = 1f;  // 0.5 .. 1.5
    float sat = 1f;       // 0 .. 2
    float warm = 0f;      // -1 .. 1  (холодный .. тёплый)
    float vig = 0f;       // 0 .. 1

    static final int CUSTOM = 0;
    static final int BRIGHT = 1;
    static final int NIGHT = 2;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("cg", Context.MODE_PRIVATE);
    }

    static Grade preset(int id) {
        Grade g = new Grade();
        if (id == BRIGHT) {          // яркий и сочный
            g.bright = 0.03f;
            g.contrast = 1.12f;
            g.sat = 1.45f;
            g.warm = 0.10f;
            g.vig = 0.15f;
        } else if (id == NIGHT) {    // ночной / тёмный
            g.bright = -0.12f;
            g.contrast = 1.0f;
            g.sat = 0.85f;
            g.warm = 0.55f;
            g.vig = 0.30f;
        }
        return g;
    }

    static String name(int id) {
        if (id == BRIGHT) return "Яркий и сочный";
        if (id == NIGHT) return "Ночной";
        return "Свой";
    }

    static Grade load(SharedPreferences p) {
        if (!p.contains("preset")) return preset(BRIGHT);
        Grade g = new Grade();
        g.bright = p.getFloat("bright", 0f);
        g.contrast = p.getFloat("contrast", 1f);
        g.sat = p.getFloat("sat", 1f);
        g.warm = p.getFloat("warm", 0f);
        g.vig = p.getFloat("vig", 0f);
        return g;
    }

    /** Записать значения пресета в настройки (id 1 или 2). */
    static void applyPreset(SharedPreferences p, int id) {
        if (id != BRIGHT && id != NIGHT) {
            p.edit().putInt("preset", CUSTOM).apply();
            return;
        }
        Grade g = preset(id);
        p.edit()
                .putFloat("bright", g.bright)
                .putFloat("contrast", g.contrast)
                .putFloat("sat", g.sat)
                .putFloat("warm", g.warm)
                .putFloat("vig", g.vig)
                .putInt("preset", id)
                .apply();
    }
}
