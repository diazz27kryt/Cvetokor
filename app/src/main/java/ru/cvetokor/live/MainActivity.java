package ru.cvetokor.live;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class MainActivity extends Activity {

    private static final int BG = 0xFF0E0F12;
    private static final int CARD = 0xFF1A1C21;
    private static final int ACC = 0xFFC6FF3D;
    private static final int TXT = 0xFFF2F3F5;
    private static final int DIM = 0xFF8D93A0;
    private static final int BAD = 0xFFFF6B6B;

    private static final int REQ_CAPTURE = 7;
    private static final int REQ_NOTIF = 8;

    private static final String[] LABELS = {"Яркость", "Контраст", "Насыщенность", "Тепло", "Виньетка"};
    private static final String[] KEYS = {"bright", "contrast", "sat", "warm", "vig"};
    private static final float[] MIN = {-0.5f, 0.5f, 0f, -1f, 0f};
    private static final float[] MAX = {0.5f, 1.5f, 2f, 1f, 1f};

    private SharedPreferences sp;
    private TextView status;
    private TextView modeNote;
    private Button svcBtn;
    private Button toggle;
    private RadioButton rbLight;
    private RadioButton rbFull;
    private final SeekBar[] bars = new SeekBar[5];
    private final TextView[] vals = new TextView[5];
    private final Button[] presetBtns = new Button[3];
    private boolean building;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = Grade.prefs(this);
        if (!sp.contains("preset")) Grade.applyPreset(sp, Grade.BRIGHT);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(40), dp(20), dp(32));
        sv.addView(root);

        root.addView(tv("Цветокор", 30, TXT, true));
        root.addView(tv("Фильтры и цветокор поверх любой игры в реальном времени", 14, DIM, false));

        // --- служба ---
        LinearLayout c1 = card();
        status = tv("", 16, TXT, true);
        c1.addView(status);
        svcBtn = btn("Включить службу «Цветокор»", ACC, 0xFF111111);
        svcBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        });
        c1.addView(svcBtn, lpTop(10));
        c1.addView(tv("Найди «Цветокор» в списке и включи. Если переключатель серый: "
                + "Настройки → Приложения → Цветокор → ⋮ → «Разрешить ограниченные настройки».",
                12, DIM, false), lpTop(8));
        root.addView(c1);

        // --- режим ---
        LinearLayout c2 = card();
        c2.addView(tv("Режим", 16, TXT, true));
        RadioGroup rg = new RadioGroup(this);
        rbLight = radio("Лёгкий: тонировка, затемнение, виньетка");
        rbFull = radio("Полный: яркость, контраст, насыщенность (экспериментально)");
        rg.addView(rbLight);
        rg.addView(rbFull);
        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int id) {
                if (building) return;
                int m = id == rbFull.getId() ? 1 : 0;
                sp.edit().putInt("mode", m).putBoolean("enabled", false).apply();
                updateUi();
            }
        });
        c2.addView(rg, lpTop(6));
        modeNote = tv("В лёгком режиме работают только тепло, затемнение и виньетка. "
                + "Насыщенность и контраст — только в полном.", 12, DIM, false);
        c2.addView(modeNote, lpTop(6));
        root.addView(c2);

        // --- пресеты ---
        LinearLayout c3 = card();
        c3.addView(tv("Пресет", 16, TXT, true));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 3; i++) {
            final int id = i == 0 ? Grade.BRIGHT : (i == 1 ? Grade.NIGHT : Grade.CUSTOM);
            Button pb = btn(Grade.name(id), CARD, TXT);
            pb.setTextSize(13);
            pb.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Grade.applyPreset(sp, id);
                    updateUi();
                }
            });
            presetBtns[i] = pb;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.rightMargin = dp(6);
            row.addView(pb, lp);
        }
        c3.addView(row, lpTop(8));
        root.addView(c3);

        // --- ползунки ---
        LinearLayout c4 = card();
        c4.addView(tv("Настройка", 16, TXT, true));
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            LinearLayout line = new LinearLayout(this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            TextView name = tv(LABELS[i], 14, TXT, false);
            line.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            vals[i] = tv("", 14, DIM, false);
            line.addView(vals[i]);
            c4.addView(line, lpTop(12));

            SeekBar sb = new SeekBar(this);
            sb.setMax(100);
            sb.setProgressTintList(ColorStateList.valueOf(ACC));
            sb.setThumbTintList(ColorStateList.valueOf(ACC));
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    float v = MIN[idx] + (MAX[idx] - MIN[idx]) * p / 100f;
                    vals[idx].setText(String.format(Locale.US, "%.2f", v));
                    if (fromUser) {
                        sp.edit().putFloat(KEYS[idx], v).putInt("preset", Grade.CUSTOM).apply();
                        markPreset(Grade.CUSTOM);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar s) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar s) {
                }
            });
            bars[i] = sb;
            c4.addView(sb);
        }
        root.addView(c4);

        // --- главная кнопка ---
        toggle = btn("Включить фильтр", ACC, 0xFF111111);
        toggle.setTextSize(17);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onToggle();
            }
        });
        root.addView(toggle, lpTop(16));

        root.addView(tv("Выключать и переключать пресет можно из шторки: добавь плитку "
                + "«Цветокор» через значок карандаша в быстрых настройках.",
                12, DIM, false), lpTop(12));

        setContentView(sv);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIF);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateUi();
    }

    private void onToggle() {
        boolean enabled = sp.getBoolean("enabled", false);
        if (enabled) {
            sp.edit().putBoolean("enabled", false).apply();
            updateUi();
            return;
        }
        if (!GradeService.isRunning()) {
            Toast.makeText(this, "Сначала включи службу «Цветокор»", Toast.LENGTH_LONG).show();
            return;
        }
        if (sp.getInt("mode", 0) == 0) {
            sp.edit().putBoolean("enabled", true).apply();
            updateUi();
        } else {
            MediaProjectionManager m =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(m.createScreenCaptureIntent(), REQ_CAPTURE);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_CAPTURE) return;
        if (res == RESULT_OK && data != null) {
            sp.edit().putBoolean("enabled", true).apply();
            Intent i = new Intent(this, CaptureService.class)
                    .putExtra("rc", res)
                    .putExtra("data", data);
            startForegroundService(i);
        }
        updateUi();
    }

    private void updateUi() {
        building = true;
        Grade g = Grade.load(sp);
        float[] v = {g.bright, g.contrast, g.sat, g.warm, g.vig};
        for (int i = 0; i < 5; i++) {
            int p = Math.round((v[i] - MIN[i]) / (MAX[i] - MIN[i]) * 100f);
            bars[i].setProgress(p);
            vals[i].setText(String.format(Locale.US, "%.2f", v[i]));
        }
        markPreset(sp.getInt("preset", Grade.BRIGHT));

        boolean svc = GradeService.isRunning();
        status.setText(svc ? "Служба включена" : "Служба выключена");
        status.setTextColor(svc ? ACC : BAD);
        svcBtn.setVisibility(svc ? View.GONE : View.VISIBLE);

        int mode = sp.getInt("mode", 0);
        rbLight.setChecked(mode == 0);
        rbFull.setChecked(mode == 1);
        modeNote.setVisibility(mode == 0 ? View.VISIBLE : View.GONE);

        toggle.setText(sp.getBoolean("enabled", false) ? "Выключить фильтр" : "Включить фильтр");
        building = false;
    }

    private void markPreset(int preset) {
        int[] ids = {Grade.BRIGHT, Grade.NIGHT, Grade.CUSTOM};
        for (int i = 0; i < 3; i++) {
            boolean on = ids[i] == preset;
            setBtnLook(presetBtns[i], on ? ACC : CARD, on ? 0xFF111111 : TXT);
        }
    }

    // ---- мелкие помощники для интерфейса ----

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }

    private LinearLayout.LayoutParams lpTop(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private TextView tv(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable d = new GradientDrawable();
        d.setColor(CARD);
        d.setCornerRadius(dp(16));
        l.setBackground(d);
        l.setLayoutParams(lpTop(14));
        return l;
    }

    private Button btn(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        setBtnLook(b, bg, fg);
        return b;
    }

    private void setBtnLook(Button b, int bg, int fg) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(bg);
        d.setCornerRadius(dp(12));
        if (bg == CARD) d.setStroke(dp(1), 0xFF3A3D45);
        b.setBackground(d);
        b.setTextColor(fg);
    }

    private RadioButton radio(String text) {
        RadioButton r = new RadioButton(this);
        r.setId(View.generateViewId());
        r.setText(text);
        r.setTextColor(TXT);
        r.setTextSize(14);
        r.setButtonTintList(ColorStateList.valueOf(ACC));
        return r;
    }
}
