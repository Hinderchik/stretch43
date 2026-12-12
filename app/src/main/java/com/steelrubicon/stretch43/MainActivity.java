package com.steelrubicon.stretch43;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Экран настроек: разрешение + список игр, для которых включать профиль.
 *
 * Интерфейс собран из стандартных View без внешних зависимостей:
 * тёмная тема, карточки, чипы-пресеты, поиск и закреплённая кнопка сохранения.
 */
public class MainActivity extends Activity {

    // ---- палитра ----
    private static final int BG_TOP = 0xFF10141B;
    private static final int BG_BOTTOM = 0xFF0A0D11;
    private static final int CARD = 0xFF161B23;
    private static final int CARD_STROKE = 0xFF252E3A;
    private static final int FIELD = 0xFF0F131A;
    private static final int TEXT_PRIMARY = 0xFFECEFE9;
    private static final int TEXT_SECONDARY = 0xFF98A2AF;
    private static final int TEXT_MUTED = 0xFF66707D;
    private static final int ACCENT = 0xFF9EC06B;
    private static final int ACCENT_INK = 0xFF10160A;
    private static final int WARN = 0xFFE0A458;
    private static final int DANGER = 0xFFE06C5B;

    private SharedPreferences prefs;

    private Switch swEnabled;
    private Switch swFixRotation;
    private Switch swDpiScale;
    private EditText etW;
    private EditText etH;
    private EditText etSearch;
    private TextView tvPreview;
    private TextView tvRatio;
    private TextView tvSelectedCount;
    private LinearLayout gamesContainer;
    private LinearLayout rotSideRow;
    private final List<Chip> chips = new ArrayList<>();

    private final List<AppEntry> apps = new ArrayList<>();
    private final Set<String> selected = new HashSet<>();
    private final List<Row> rows = new ArrayList<>();
    /** Per-game профили: разрешение / DPI, либо «как глобальное» (null). */
    private final Map<String, RowProfile> rowProfiles = new LinkedHashMap<>();

    private int panelW = 720;
    private int panelH = 1600;
    private int rotationSide = 3; // Surface.ROTATION_270 (по умолчанию)

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Context storage = createDeviceProtectedStorageContext();
        prefs = (storage != null ? storage : this)
                .getSharedPreferences(ConfigProvider.PREFS, MODE_PRIVATE);
        readPanelSize();
        buildUi();
        loadConfig();
    }

    // =====================================================================
    // Каркас экрана
    // =====================================================================
    private void buildUi() {
        Window w = getWindow();
        w.setStatusBarColor(BG_TOP);
        w.setNavigationBarColor(BG_BOTTOM);
        w.getDecorView().setSystemUiVisibility(0);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);

        FrameLayout window = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{BG_TOP, BG_BOTTOM});
        window.setBackground(bg);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        window.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        column.addView(buildHeader());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        column.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(16));
        scroll.addView(content, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        content.addView(buildProfileCard());
        content.addView(space(12));
        content.addView(buildRotationCard());
        content.addView(space(12));
        content.addView(buildResolutionCard());
        content.addView(space(12));
        content.addView(buildGamesCard());
        content.addView(space(10));

        TextView hint = new TextView(this);
        hint.setText("Профиль включается, когда игра на экране, и отключается при выходе. "
                + "Нужен активированный модуль в LSPosed (Область действия → Системный фреймворк).");
        hint.setTextSize(11);
        hint.setTextColor(TEXT_MUTED);
        hint.setLineSpacing(dp(2), 1f);
        hint.setPadding(dp(6), dp(4), dp(6), dp(4));
        content.addView(hint);

        column.addView(buildBottomBar());

        setContentView(window);
        loadApps();
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(18), dp(20), dp(14));

        TextView badge = new TextView(this);
        badge.setText("4:3");
        badge.setTextSize(17);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setTextColor(ACCENT_INK);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(rounded(ACCENT, 14, 0, 0));
        LinearLayout.LayoutParams lpBadge = new LinearLayout.LayoutParams(dp(54), dp(54));
        header.addView(badge, lpBadge);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(14), 0, 0, 0);

        TextView title = new TextView(this);
        title.setText("Stretch 4:3");
        title.setTextSize(21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT_PRIMARY);
        titles.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Профили разрешения для игр");
        subtitle.setTextSize(12);
        subtitle.setTextColor(TEXT_SECONDARY);
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);

        header.addView(titles, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView version = new TextView(this);
        version.setText("3.3");
        version.setTextSize(11);
        version.setTextColor(TEXT_MUTED);
        version.setGravity(Gravity.CENTER);
        version.setPadding(dp(8), dp(4), dp(8), dp(4));
        version.setBackground(rounded(0x14FFFFFF, 8, 1, CARD_STROKE));
        header.addView(version);

        return header;
    }

    private View buildProfileCard() {
        LinearLayout card = card();

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText("Профили включены");
        t.setTextSize(16);
        t.setTextColor(TEXT_PRIMARY);
        text.addView(t);
        TextView s = new TextView(this);
        s.setText("Разрешение переключается только для отмеченных игр");
        s.setTextSize(12);
        s.setTextColor(TEXT_SECONDARY);
        s.setPadding(0, dp(3), dp(12), 0);
        text.addView(s);
        row.addView(text, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        swEnabled = new Switch(this);
        swEnabled.setShowText(false);
        swEnabled.setThumbTintList(ColorStateList.valueOf(ACCENT));
        swEnabled.setTrackTintList(ColorStateList.valueOf(0xFF3A4552));
        row.addView(swEnabled);

        card.addView(row);
        return card;
    }

    private View buildRotationCard() {
        LinearLayout card = card();
        card.addView(sectionLabel("ОРИЕНТАЦИЯ ЭКРАНА"));
        card.addView(space(12));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText("Альбомная при игре");
        t.setTextSize(16);
        t.setTextColor(TEXT_PRIMARY);
        text.addView(t);
        TextView s = new TextView(this);
        s.setText("Пока отмеченная игра на экране — дисплей принудительно в альбомной ориентации; при выходе возвращается прежний режим");
        s.setTextSize(12);
        s.setTextColor(TEXT_SECONDARY);
        s.setPadding(0, dp(3), dp(12), 0);
        text.addView(s);
        row.addView(text, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        swFixRotation = new Switch(this);
        swFixRotation.setShowText(false);
        swFixRotation.setThumbTintList(ColorStateList.valueOf(ACCENT));
        swFixRotation.setTrackTintList(ColorStateList.valueOf(0xFF3A4552));
        row.addView(swFixRotation);

        card.addView(row);
        card.addView(space(12));

        TextView sl = sectionLabel("СТОРОНА АЛЬБОМНОЙ");
        card.addView(sl);
        card.addView(space(8));

        rotSideRow = new LinearLayout(this);
        rotSideRow.setOrientation(LinearLayout.HORIZONTAL);
        addSidePreset(rotSideRow, "90°", 1);
        addSidePreset(rotSideRow, "270°", 3);
        card.addView(rotSideRow);

        TextView s2 = new TextView(this);
        s2.setText("90° — кнопки громкости сверху, 270° — кнопки громкости снизу (по умолчанию)");
        s2.setTextSize(11);
        s2.setTextColor(TEXT_MUTED);
        s2.setPadding(0, dp(8), 0, 0);
        card.addView(s2);

        updateSideChips();
        return card;
    }

    private final List<Chip> sideChips = new ArrayList<>();

    private void addSidePreset(LinearLayout parent, String label, final int rot) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (parent.getChildCount() > 0) {
            lp.leftMargin = dp(6);
        }
        final TextView chip = new TextView(this);
        chip.setText(label);
        chip.setTextSize(13);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(4), dp(10), dp(4), dp(10));
        chip.setTextColor(TEXT_SECONDARY);
        chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                rounded(0x00000000, 10, 1, CARD_STROKE), null));
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                rotationSide = rot;
                updateSideChips();
            }
        });
        parent.addView(chip, lp);
        sideChips.add(new Chip(chip, 0, rot));
    }

    private void updateSideChips() {
        for (Chip c : sideChips) {
            boolean active = c.ah == rotationSide;
            c.view.setTextColor(active ? ACCENT_INK : TEXT_SECONDARY);
            c.view.setBackground(active
                    ? rounded(ACCENT, 10, 0, 0)
                    : rounded(0x00000000, 10, 1, CARD_STROKE));
        }
    }

    private View buildResolutionCard() {
        LinearLayout card = card();
        card.addView(sectionLabel("ЦЕЛЕВОЕ РАЗРЕШЕНИЕ"));
        card.addView(space(12));

        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.HORIZONTAL);
        fields.setGravity(Gravity.CENTER_VERTICAL);

        fields.addView(field("ШИРИНА", true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView x = new TextView(this);
        x.setText("×");
        x.setTextSize(20);
        x.setTextColor(TEXT_MUTED);
        x.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lpX = new LinearLayout.LayoutParams(dp(34),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fields.addView(x, lpX);

        fields.addView(field("ВЫСОТА", false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(fields);

        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.setPadding(0, dp(12), 0, 0);
        addPreset(presets, "4:3", 4, 3);
        addPreset(presets, "16:9", 16, 9);
        addPreset(presets, "16:10", 16, 10);
        addPreset(presets, "Панель", 0, 0);
        card.addView(presets);

        LinearLayout previewRow = new LinearLayout(this);
        previewRow.setOrientation(LinearLayout.HORIZONTAL);
        previewRow.setGravity(Gravity.CENTER_VERTICAL);
        previewRow.setPadding(0, dp(14), 0, 0);

        tvPreview = new TextView(this);
        tvPreview.setTextSize(13);
        tvPreview.setTextColor(TEXT_SECONDARY);
        previewRow.addView(tvPreview, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvRatio = new TextView(this);
        tvRatio.setTextSize(12);
        tvRatio.setTypeface(Typeface.DEFAULT_BOLD);
        tvRatio.setTextColor(ACCENT);
        tvRatio.setPadding(dp(9), dp(4), dp(9), dp(4));
        tvRatio.setBackground(rounded(0x1A9EC06B, 8, 1, 0x339EC06B));
        previewRow.addView(tvRatio);

        card.addView(previewRow);

        LinearLayout dpiRow = new LinearLayout(this);
        dpiRow.setOrientation(LinearLayout.HORIZONTAL);
        dpiRow.setGravity(Gravity.CENTER_VERTICAL);
        dpiRow.setPadding(0, dp(14), 0, 0);

        LinearLayout dpiText = new LinearLayout(this);
        dpiText.setOrientation(LinearLayout.VERTICAL);
        TextView dt = new TextView(this);
        dt.setText("Подгонять DPI пропорционально");
        dt.setTextSize(15);
        dt.setTextColor(TEXT_PRIMARY);
        dpiText.addView(dt);
        TextView ds = new TextView(this);
        ds.setText("Плотность растёт вместе с шириной — UI игры не мельчает на растянутом кадре");
        ds.setTextSize(12);
        ds.setTextColor(TEXT_SECONDARY);
        ds.setPadding(0, dp(3), dp(12), 0);
        dpiText.addView(ds);
        dpiRow.addView(dpiText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        swDpiScale = new Switch(this);
        swDpiScale.setShowText(false);
        swDpiScale.setThumbTintList(ColorStateList.valueOf(ACCENT));
        swDpiScale.setTrackTintList(ColorStateList.valueOf(0xFF3A4552));
        dpiRow.addView(swDpiScale);

        card.addView(dpiRow);

        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                updatePreview();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        };
        etW.addTextChangedListener(watcher);
        etH.addTextChangedListener(watcher);

        return card;
    }

    private View buildGamesCard() {
        LinearLayout card = card();

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        head.addView(sectionLabel("ИГРЫ"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tvSelectedCount = new TextView(this);
        tvSelectedCount.setTextSize(12);
        tvSelectedCount.setTextColor(ACCENT);
        tvSelectedCount.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(tvSelectedCount);
        card.addView(head);
        card.addView(space(10));

        etSearch = new EditText(this);
        etSearch.setHint("Поиск игры или пакета…");
        etSearch.setTextSize(14);
        etSearch.setSingleLine(true);
        etSearch.setTextColor(TEXT_PRIMARY);
        etSearch.setHintTextColor(TEXT_MUTED);
        etSearch.setPadding(dp(14), dp(10), dp(14), dp(10));
        etSearch.setBackground(rounded(FIELD, 12, 1, CARD_STROKE));
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {
            }

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                applyFilter(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        card.addView(etSearch);
        card.addView(space(8));

        gamesContainer = new LinearLayout(this);
        gamesContainer.setOrientation(LinearLayout.VERTICAL);
        card.addView(gamesContainer);

        return card;
    }

    private View buildBottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(16), dp(10), dp(16), dp(14));
        bar.setBackground(topLine(0xFF11161D));

        TextView save = new TextView(this);
        save.setText("Сохранить и применить");
        save.setTextSize(16);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        save.setTextColor(ACCENT_INK);
        save.setGravity(Gravity.CENTER);
        save.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000),
                rounded(ACCENT, 16, 0, 0), null));
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveConfig();
            }
        });
        bar.addView(save, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        return bar;
    }

    // =====================================================================
    // Поля и чипы
    // =====================================================================
    private View field(String label, final boolean width) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(10);
        l.setLetterSpacing(0.12f);
        l.setTextColor(TEXT_MUTED);
        l.setPadding(dp(2), 0, 0, dp(5));
        box.addView(l);

        EditText et = new EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setFilters(new InputFilter[]{new InputFilter.LengthFilter(5)});
        et.setTextSize(20);
        et.setTypeface(Typeface.DEFAULT_BOLD);
        et.setTextColor(TEXT_PRIMARY);
        et.setHintTextColor(TEXT_MUTED);
        et.setHint(width ? "1200" : "1600");
        et.setGravity(Gravity.CENTER);
        et.setPadding(dp(8), dp(12), dp(8), dp(12));
        et.setBackground(rounded(FIELD, 12, 1, CARD_STROKE));
        box.addView(et, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (width) {
            etW = et;
        } else {
            etH = et;
        }
        return box;
    }

    private void addPreset(LinearLayout parent, String label, final int aw, final int ah) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (parent.getChildCount() > 0) {
            lp.leftMargin = dp(6);
        }

        final TextView chip = new TextView(this);
        chip.setText(label);
        chip.setTextSize(12);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(4), dp(9), dp(4), dp(9));
        chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                rounded(0x00000000, 10, 1, CARD_STROKE), null));
        chip.setTextColor(TEXT_SECONDARY);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (aw == 0 && ah == 0) {
                    etW.setText(String.valueOf(panelW));
                    etH.setText(String.valueOf(panelH));
                } else {
                    int longSide = Math.max(panelW, panelH);
                    int baseW = Math.max(200, Math.round(longSide
                            * (float) Math.min(aw, ah) / Math.max(aw, ah)));
                    etW.setText(String.valueOf(baseW));
                    etH.setText(String.valueOf(longSide));
                }
                updateChips();
            }
        });
        parent.addView(chip, lp);
        chips.add(new Chip(chip, aw, ah));
    }

    private void updateChips() {
        Integer w = parseInt(etW.getText().toString());
        Integer h = parseInt(etH.getText().toString());
        for (Chip c : chips) {
            boolean active;
            if (c.aw == 0 && c.ah == 0) {
                active = w != null && h != null && w == panelW && h == panelH;
            } else {
                int longSide = Math.max(panelW, panelH);
                int expectW = Math.max(200, Math.round(longSide
                        * (float) Math.min(c.aw, c.ah) / Math.max(c.aw, c.ah)));
                active = w != null && h != null && w == expectW && h == longSide;
            }
            c.view.setTextColor(active ? ACCENT_INK : TEXT_SECONDARY);
            c.view.setBackground(active
                    ? rounded(ACCENT, 10, 0, 0)
                    : rounded(0x00000000, 10, 1, CARD_STROKE));
        }
    }

    private void updatePreview() {
        Integer w = parseInt(etW.getText().toString());
        Integer h = parseInt(etH.getText().toString());
        if (tvPreview == null || tvRatio == null) {
            return;
        }
        if (w == null || h == null || w < 200 || h < 200) {
            tvPreview.setText("Введите размер, как у «wm size» (портретная база)");
            tvPreview.setTextColor(TEXT_SECONDARY);
            tvRatio.setText("—");
            tvRatio.setTextColor(TEXT_MUTED);
            updateChips();
            return;
        }
        int lw = Math.max(w, h);
        int lh = Math.min(w, h);
        String ratio = ratioLabel(lw, lh);
        tvPreview.setText("В альбомной ориентации: " + lw + " × " + lh);
        tvPreview.setTextColor(TEXT_SECONDARY);
        tvRatio.setText(ratio);
        tvRatio.setTextColor(ACCENT);
        updateChips();
    }

    /** Короткая подпись пропорции: 4:3, 16:9, 16:10 или десятичная. */
    private static String ratioLabel(int w, int h) {
        int g = gcd(w, h);
        int a = w / g;
        int b = h / g;
        if (a <= 32 && b <= 32) {
            return a + ":" + b;
        }
        return String.format(Locale.US, "%.2f:1", w / (float) h);
    }

    private static int gcd(int a, int b) {
        while (b != 0) {
            int t = a % b;
            a = b;
            b = t;
        }
        return a;
    }

    // =====================================================================
    // Список игр
    // =====================================================================
    private void loadApps() {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolved = pm.queryIntentActivities(main, 0);
        Map<String, AppEntry> map = new LinkedHashMap<>();
        for (ResolveInfo ri : resolved) {
            if (ri.activityInfo == null || ri.activityInfo.packageName == null) {
                continue;
            }
            String pkg = ri.activityInfo.packageName;
            if (map.containsKey(pkg)) {
                continue;
            }
            CharSequence label = ri.loadLabel(pm);
            map.put(pkg, new AppEntry(pkg, label == null ? pkg : label.toString(),
                    ri.loadIcon(pm)));
        }
        apps.clear();
        apps.addAll(map.values());
        Collections.sort(apps, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });

        buildRows();
        updateChips();
        updatePreview();
    }

    private void buildRows() {
        gamesContainer.removeAllViews();
        rows.clear();
        if (apps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Приложения не найдены");
            empty.setTextSize(13);
            empty.setTextColor(TEXT_MUTED);
            empty.setPadding(dp(4), dp(14), dp(4), dp(14));
            gamesContainer.addView(empty);
            return;
        }
        for (AppEntry e : apps) {
            Row row = new Row(e);
            gamesContainer.addView(row.view);
            rows.add(row);
        }
        updateSelectedCount();
    }

    private void applyFilter(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (Row row : rows) {
            boolean visible = q.isEmpty()
                    || row.entry.label.toLowerCase(Locale.ROOT).contains(q)
                    || row.entry.pkg.toLowerCase(Locale.ROOT).contains(q);
            row.view.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    private void updateSelectedCount() {
        if (tvSelectedCount != null) {
            tvSelectedCount.setText("выбрано: " + selected.size());
        }
    }

    private void toggle(AppEntry entry, Row row) {
        if (!selected.remove(entry.pkg)) {
            selected.add(entry.pkg);
        }
        row.refresh();
        updateSelectedCount();
    }

    // =====================================================================
    // Загрузка и сохранение
    // =====================================================================
    private void loadConfig() {
        String json = prefs.getString(ConfigProvider.KEY, "{}");
        try {
            JSONObject o = new JSONObject(json);
            boolean enabled = o.optBoolean("enabled", false);
            int w = o.optInt("w", Math.round(Math.max(panelW, panelH) * 3f / 4f));
            int h = o.optInt("h", Math.max(panelW, panelH));
            selected.clear();
            JSONArray arr = o.optJSONArray("pkgs");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String p = arr.optString(i, null);
                    if (p != null && !p.isEmpty()) {
                        selected.add(p);
                    }
                }
            }
            swEnabled.setChecked(enabled);
            swFixRotation.setChecked(o.optBoolean("fix_rotation", false));
            swDpiScale.setChecked(o.optBoolean("dpi_scale", false));
            rotationSide = o.optInt("rotation_side", 3);
            if (rotationSide != 1) {
                rotationSide = 3;
            }
            etW.setText(String.valueOf(w));
            etH.setText(String.valueOf(h));

            JSONObject profObj = o.optJSONObject("profiles");
            if (profObj != null) {
                java.util.Iterator<String> it = profObj.keys();
                while (it.hasNext()) {
                    String p = it.next();
                    JSONObject po = profObj.optJSONObject(p);
                    if (po == null) {
                        continue;
                    }
                    RowProfile rp = rowProfiles.get(p);
                    if (rp == null) {
                        rp = new RowProfile();
                        rowProfiles.put(p, rp);
                    }
                    int gw = po.optInt("w", 0);
                    int gh = po.optInt("h", 0);
                    gw = Math.max(0, Math.min(10000, gw));
                    gh = Math.max(0, Math.min(10000, gh));
                    rp.w = gw;
                    rp.h = gh;
                    rp.dpi = po.has("dpi") ? Boolean.valueOf(po.optBoolean("dpi")) : null;
                }
            }

            for (Row row : rows) {
                row.refresh();
            }
            updateSelectedCount();
            updatePreview();
            updateSideChips();
        } catch (Throwable t) {
            // первый запуск
        }
    }

    private void saveConfig() {
        Integer w = parseInt(etW.getText().toString());
        Integer h = parseInt(etH.getText().toString());
        if (w == null || h == null || w < 200 || h < 200 || w > 10000 || h > 10000) {
            Toast.makeText(this, "Укажите корректное разрешение (200…10000)",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            JSONObject o = new JSONObject();
            o.put("enabled", swEnabled.isChecked());
            o.put("fix_rotation", swFixRotation.isChecked());
            o.put("dpi_scale", swDpiScale.isChecked());
            o.put("rotation_side", rotationSide);
            o.put("w", w);
            o.put("h", h);
            JSONArray arr = new JSONArray();
            for (String pkg : selected) {
                arr.put(pkg);
            }
            o.put("pkgs", arr);

            JSONObject profObj = new JSONObject();
            for (Row row : rows) {
                if (!selected.contains(row.entry.pkg) || row.profile.isDefault()) {
                    continue;
                }
                JSONObject po = new JSONObject();
                if (row.profile.w > 0) {
                    po.put("w", row.profile.w);
                }
                if (row.profile.h > 0) {
                    po.put("h", row.profile.h);
                }
                if (row.profile.dpi != null) {
                    po.put("dpi", row.profile.dpi);
                }
                profObj.put(row.entry.pkg, po);
            }
            o.put("profiles", profObj);

            prefs.edit().putString(ConfigProvider.KEY, o.toString()).apply();
            try {
                getContentResolver().notifyChange(
                        android.net.Uri.parse("content://" + ConfigProvider.AUTHORITY + "/config"),
                        null);
            } catch (Throwable ignored) {
            }
            Toast.makeText(this, "Сохранено: игр — " + selected.size()
                    + ", " + w + " × " + h, Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Ошибка сохранения: " + t, Toast.LENGTH_LONG).show();
        }
    }

    private void readPanelSize() {
        try {
            // Физическая матрица, а не текущий override из wm size / профиля.
            Display display = getWindowManager().getDefaultDisplay();
            Display.Mode mode = display.getMode();
            int w = mode != null ? mode.getPhysicalWidth() : 0;
            int h = mode != null ? mode.getPhysicalHeight() : 0;
            if (w <= 0 || h <= 0) {
                Point p = new Point();
                display.getRealSize(p);
                w = p.x;
                h = p.y;
            }
            if (w > 0 && h > 0) {
                panelW = Math.min(w, h);
                panelH = Math.max(w, h);
            }
        } catch (Throwable ignored) {
        }
    }

    // =====================================================================
    // Вспомогательные элементы
    // =====================================================================
    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        card.setBackground(rounded(CARD, 18, 1, CARD_STROKE));
        return card;
    }

    private TextView sectionLabel(String text) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(10);
        v.setLetterSpacing(0.14f);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(TEXT_MUTED);
        return v;
    }

    private View space(int dp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(dp)));
        return v;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private GradientDrawable rounded(int fill, int radiusDp, int strokeDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) {
            d.setStroke(dp(strokeDp), strokeColor);
        }
        return d;
    }

    private GradientDrawable topLine(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(0, 0);
        return d;
    }

    private static Integer parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return null;
        }
    }

    // =====================================================================
    // Модели строк
    // =====================================================================
    private static final class AppEntry {
        final String pkg;
        final String label;
        final android.graphics.drawable.Drawable icon;

        AppEntry(String pkg, String label, android.graphics.drawable.Drawable icon) {
            this.pkg = pkg;
            this.label = label;
            this.icon = icon;
        }
    }

    private final class Row {
        final AppEntry entry;
        final RowProfile profile;
        LinearLayout view;
        final LinearLayout profilePanel;
        final TextView indicator;
        final TextView name;
        final TextView pkg;
        final List<Chip> chips = new ArrayList<>();

        Row(AppEntry entry) {
            this.entry = entry;
            RowProfile p = rowProfiles.get(entry.pkg);
            if (p == null) {
                p = new RowProfile();
                rowProfiles.put(entry.pkg, p);
            }
            this.profile = p;

            view = new LinearLayout(MainActivity.this);
            view.setOrientation(LinearLayout.VERTICAL);

            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(9), dp(10), dp(9));
            row.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(0x22FFFFFF),
                    rounded(0x00000000, 12, 0, 0), null));
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    toggle(Row.this.entry, Row.this);
                }
            });

            indicator = new TextView(MainActivity.this);
            indicator.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lpInd = new LinearLayout.LayoutParams(dp(22), dp(22));
            lpInd.leftMargin = dp(10);

            ImageView icon = new ImageView(MainActivity.this);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (entry.icon != null) {
                icon.setImageDrawable(entry.icon);
            }
            LinearLayout.LayoutParams lpIcon = new LinearLayout.LayoutParams(dp(34), dp(34));
            lpIcon.rightMargin = dp(12);
            row.addView(icon, lpIcon);

            LinearLayout text = new LinearLayout(MainActivity.this);
            text.setOrientation(LinearLayout.VERTICAL);

            name = new TextView(MainActivity.this);
            name.setText(entry.label);
            name.setTextSize(15);
            name.setTextColor(TEXT_PRIMARY);
            name.setSingleLine(true);
            text.addView(name);

            pkg = new TextView(MainActivity.this);
            pkg.setText(entry.pkg);
            pkg.setTextSize(11);
            pkg.setTextColor(TEXT_MUTED);
            pkg.setSingleLine(true);
            pkg.setPadding(0, dp(2), 0, 0);
            text.addView(pkg);

            row.addView(text, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(indicator, lpInd);
            view.addView(row);

            profilePanel = buildProfilePanel();
            profilePanel.setVisibility(View.GONE);
            view.addView(profilePanel);

            refresh();
        }

        /** Раскрывающаяся секция профиля: пресеты разрешения + сброс. */
        private LinearLayout buildProfilePanel() {
            LinearLayout panel = new LinearLayout(MainActivity.this);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(14), dp(4), dp(14), dp(10));
            panel.setBackground(rounded(0x0AFFFFFF, 10, 0, 0));

            TextView label = new TextView(MainActivity.this);
            label.setText("РАЗРЕШЕНИЕ ДЛЯ ЭТОЙ ИГРЫ");
            label.setTextSize(10);
            label.setLetterSpacing(0.14f);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setTextColor(TEXT_MUTED);
            panel.addView(label);
            panel.addView(space(6));

            LinearLayout chipsRow = new LinearLayout(MainActivity.this);
            chipsRow.setOrientation(LinearLayout.HORIZONTAL);
            addProfilePreset(chipsRow, "Глобальное", 0, 0);
            addProfilePreset(chipsRow, "4:3", 4, 3);
            addProfilePreset(chipsRow, "16:9", 16, 9);
            addProfilePreset(chipsRow, "16:10", 16, 10);
            panel.addView(chipsRow);

            TextView dpiLabel = new TextView(MainActivity.this);
            dpiLabel.setText("DPI ПРОПОРЦИОНАЛЬНО");
            dpiLabel.setTextSize(10);
            dpiLabel.setLetterSpacing(0.14f);
            dpiLabel.setTypeface(Typeface.DEFAULT_BOLD);
            dpiLabel.setTextColor(TEXT_MUTED);
            dpiLabel.setPadding(0, dp(10), 0, dp(6));
            panel.addView(dpiLabel);

            LinearLayout dpiRow = new LinearLayout(MainActivity.this);
            dpiRow.setOrientation(LinearLayout.HORIZONTAL);
            addDpiChip(dpiRow, "как глоб.", null);
            addDpiChip(dpiRow, "вкл", Boolean.TRUE);
            addDpiChip(dpiRow, "выкл", Boolean.FALSE);
            panel.addView(dpiRow);

            refreshProfileChips();
            return panel;
        }

        private final List<Chip> dpiChips = new ArrayList<>();

        private void addDpiChip(LinearLayout parent, String lbl,
                                final Boolean val) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (parent.getChildCount() > 0) {
                lp.leftMargin = dp(5);
            }
            final TextView chip = new TextView(MainActivity.this);
            chip.setText(lbl);
            chip.setTextSize(11);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(3), dp(7), dp(3), dp(7));
            chip.setTextColor(TEXT_SECONDARY);
            chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                    rounded(0x00000000, 9, 1, CARD_STROKE), null));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    profile.dpi = val;
                    refreshProfileChips();
                }
            });
            parent.addView(chip, lp);
            dpiChips.add(new Chip(chip, val == null ? 0 : (val ? 1 : -1), 0));
        }

        private void refreshDpiChips() {
            for (Chip c : dpiChips) {
                boolean active;
                if (profile.dpi == null) {
                    active = c.aw == 0;
                } else {
                    active = profile.dpi ? c.aw == 1 : c.aw == -1;
                }
                c.view.setTextColor(active ? ACCENT_INK : TEXT_SECONDARY);
                c.view.setBackground(active
                        ? rounded(ACCENT, 9, 0, 0)
                        : rounded(0x00000000, 9, 1, CARD_STROKE));
            }
        }

        private void addProfilePreset(LinearLayout parent, String lbl,
                                      final int aw, final int ah) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (parent.getChildCount() > 0) {
                lp.leftMargin = dp(5);
            }
            final TextView chip = new TextView(MainActivity.this);
            chip.setText(lbl);
            chip.setTextSize(11);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(3), dp(8), dp(3), dp(8));
            chip.setTextColor(TEXT_SECONDARY);
            chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                    rounded(0x00000000, 9, 1, CARD_STROKE), null));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (aw == 0 && ah == 0) {
                        profile.clear();
                    } else {
                        int longSide = Math.max(panelW, panelH);
                        int baseW = Math.max(200, Math.round(longSide
                                * (float) Math.min(aw, ah) / Math.max(aw, ah)));
                        profile.w = baseW;
                        profile.h = longSide;
                    }
                    refreshProfileChips();
                }
            });
            parent.addView(chip, lp);
            chips.add(new Chip(chip, aw, ah));
        }

        private void refreshProfileChips() {
            for (Chip c : chips) {
                boolean active;
                if (c.aw == 0 && c.ah == 0) {
                    active = profile.w == 0 && profile.h == 0;
                } else {
                    int longSide = Math.max(panelW, panelH);
                    int expectW = Math.max(200, Math.round(longSide
                            * (float) Math.min(c.aw, c.ah) / Math.max(c.aw, c.ah)));
                    active = profile.w == expectW && profile.h == longSide;
                }
                c.view.setTextColor(active ? ACCENT_INK : TEXT_SECONDARY);
                c.view.setBackground(active
                        ? rounded(ACCENT, 9, 0, 0)
                        : rounded(0x00000000, 9, 1, CARD_STROKE));
            }
            refreshDpiChips();
        }

        void refresh() {
            boolean on = selected.contains(entry.pkg);
            indicator.setBackground(on
                    ? rounded(ACCENT, 12, 0, 0)
                    : rounded(0x00000000, 12, 2, 0xFF39434F));
            indicator.setText(on ? "✓" : "");
            indicator.setTextColor(ACCENT_INK);
            indicator.setTextSize(14);
            indicator.setTypeface(Typeface.DEFAULT_BOLD);
            name.setTextColor(on ? TEXT_PRIMARY : 0xFFD7DCE2);
            profilePanel.setVisibility(on ? View.VISIBLE : View.GONE);
            refreshProfileChips();
        }
    }

    private static final class Chip {
        final TextView view;
        final int aw;
        final int ah;

        Chip(TextView view, int aw, int ah) {
            this.view = view;
            this.aw = aw;
            this.ah = ah;
        }
    }

    /** Per-game профиль строки игры: w/h = 0 — «как глобальное», dpi — null. */
    private static final class RowProfile {
        int w;
        int h;
        Boolean dpi;

        void clear() {
            w = 0;
            h = 0;
            dpi = null;
        }

        boolean isDefault() {
            return w == 0 && h == 0 && dpi == null;
        }
    }
}
