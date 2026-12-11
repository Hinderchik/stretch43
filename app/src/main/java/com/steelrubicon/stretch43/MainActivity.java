package com.steelrubicon.stretch43;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Point;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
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
import java.util.Map;
import java.util.Set;

/**
 * Экран настроек: разрешение + список игр, для которых включать профиль.
 */
public class MainActivity extends Activity {

    private static final int TEXT_PRIMARY = 0xFFE8E6E3;
    private static final int TEXT_SECONDARY = 0xFF9AA0A6;
    private static final int BG = 0xFF12141A;
    private static final int ACCENT = 0xFF7CB342;

    private SharedPreferences prefs;
    private Switch swEnabled;
    private EditText etW;
    private EditText etH;
    private TextView tvPreview;
    private ListView listView;
    private ArrayAdapter<String> adapter;
    private final List<AppEntry> apps = new ArrayList<>();
    private int panelW = 720;
    private int panelH = 1600;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        android.content.Context storage = createDeviceProtectedStorageContext();
        prefs = (storage != null ? storage : this)
                .getSharedPreferences(ConfigProvider.PREFS, MODE_PRIVATE);
        readPanelSize();
        buildUi();
        loadConfig();
    }

    private void readPanelSize() {
        try {
            Point p = new Point();
            getWindowManager().getDefaultDisplay().getRealSize(p);
            if (p.x > 0 && p.y > 0) {
                panelW = p.x;
                panelH = p.y;
            }
        } catch (Throwable ignored) {
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics()));
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(8));
        root.setBackgroundColor(BG);

        TextView title = new TextView(this);
        title.setText("Stretch 4:3 — профили игр");
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(22);
        title.setGravity(Gravity.START);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Выберите игры и разрешение. Пока игра на экране, системное разрешение "
                + "переключается на выбранное, а модуль растягивает кадр на всю матрицу без полос. "
                + "При выходе разрешение возвращается автоматически.");
        hint.setTextColor(TEXT_SECONDARY);
        hint.setTextSize(13);
        hint.setPadding(0, dp(6), 0, dp(10));
        root.addView(hint);

        swEnabled = new Switch(this);
        swEnabled.setText("Включить профили");
        swEnabled.setTextColor(TEXT_PRIMARY);
        swEnabled.setChecked(false);
        root.addView(swEnabled);

        LinearLayout sizeRow = new LinearLayout(this);
        sizeRow.setOrientation(LinearLayout.HORIZONTAL);
        sizeRow.setGravity(Gravity.CENTER_VERTICAL);
        sizeRow.setPadding(0, dp(10), 0, 0);

        etW = new EditText(this);
        etW.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        etW.setHint("ширина");
        etW.setTextColor(TEXT_PRIMARY);
        etW.setHintTextColor(TEXT_SECONDARY);
        LinearLayout.LayoutParams lpW = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        sizeRow.addView(etW, lpW);

        TextView x = new TextView(this);
        x.setText(" × ");
        x.setTextColor(TEXT_PRIMARY);
        x.setTextSize(18);
        sizeRow.addView(x);

        etH = new EditText(this);
        etH.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        etH.setHint("высота");
        etH.setTextColor(TEXT_PRIMARY);
        etH.setHintTextColor(TEXT_SECONDARY);
        LinearLayout.LayoutParams lpH = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        sizeRow.addView(etH, lpH);
        root.addView(sizeRow);

        LinearLayout presets = new LinearLayout(this);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.setPadding(0, dp(6), 0, 0);
        addPreset(presets, "4:3", 4, 3);
        addPreset(presets, "16:9", 16, 9);
        addPreset(presets, "16:10", 16, 10);
        addPreset(presets, "Сброс", 0, 0);
        root.addView(presets);

        tvPreview = new TextView(this);
        tvPreview.setTextColor(ACCENT);
        tvPreview.setTextSize(13);
        tvPreview.setPadding(0, dp(6), 0, dp(8));
        root.addView(tvPreview);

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

        TextView gamesLabel = new TextView(this);
        gamesLabel.setText("Игры (можно отметить несколько):");
        gamesLabel.setTextColor(TEXT_PRIMARY);
        gamesLabel.setTextSize(15);
        gamesLabel.setPadding(0, dp(4), 0, dp(4));
        root.addView(gamesLabel);

        listView = new ListView(this);
        listView.setChoiceMode(ListView.CHOICE_MODE_MULTIPLE);
        listView.setFastScrollEnabled(true);
        listView.setBackgroundColor(0xFF1A1D24);
        LinearLayout.LayoutParams lpList = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(listView, lpList);

        Button save = new Button(this);
        save.setText("Сохранить и применить");
        save.setAllCaps(false);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveConfig();
            }
        });
        LinearLayout.LayoutParams lpSave = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpSave.topMargin = dp(8);
        root.addView(save, lpSave);

        setContentView(root);
        loadApps();
    }

    private void addPreset(LinearLayout parent, String label, final int aw, final int ah) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setPadding(dp(4), 0, dp(4), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        b.setLayoutParams(lp);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (aw == 0 || ah == 0) {
                    etW.setText("");
                    etH.setText("");
                    return;
                }
                int longSide = Math.max(panelW, panelH);
                int baseW = Math.max(200, Math.round(longSide * (float) Math.min(aw, ah)
                        / Math.max(aw, ah)));
                int baseH = longSide;
                // портретная база: ширина — короткая сторона
                etW.setText(String.valueOf(baseW));
                etH.setText(String.valueOf(baseH));
            }
        });
        parent.addView(b);
    }

    private void updatePreview() {
        Integer w = parseInt(etW.getText().toString());
        Integer h = parseInt(etH.getText().toString());
        if (w == null || h == null || w < 200 || h < 200) {
            tvPreview.setText("Введите разрешение (как в wm size, портретная база)");
            return;
        }
        int lw = Math.max(w, h);
        int lh = Math.min(w, h);
        tvPreview.setText("В альбомной ориентации: " + lw + "×" + lh
                + "  (портретная база " + w + "×" + h + ")");
    }

    private static Integer parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return null;
        }
    }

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
            map.put(pkg, new AppEntry(pkg, label == null ? pkg : label.toString()));
        }
        apps.clear();
        apps.addAll(map.values());
        Collections.sort(apps, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                return a.label.compareToIgnoreCase(b.label);
            }
        });

        List<String> rows = new ArrayList<>();
        for (AppEntry e : apps) {
            rows.add(e.label + "  (" + e.pkg + ")");
        }
        adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_list_item_multiple_choice, rows);
        listView.setAdapter(adapter);
    }

    private void loadConfig() {
        String json = prefs.getString(ConfigProvider.KEY, "{}");
        try {
            JSONObject o = new JSONObject(json);
            boolean enabled = o.optBoolean("enabled", false);
            int w = o.optInt("w", Math.round(Math.max(panelW, panelH) * 3f / 4f));
            int h = o.optInt("h", Math.max(panelW, panelH));
            Set<String> pkgs = new HashSet<>();
            JSONArray arr = o.optJSONArray("pkgs");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    pkgs.add(arr.optString(i));
                }
            }
            swEnabled.setChecked(enabled);
            etW.setText(String.valueOf(w));
            etH.setText(String.valueOf(h));
            for (int i = 0; i < apps.size(); i++) {
                listView.setItemChecked(i, pkgs.contains(apps.get(i).pkg));
            }
            updatePreview();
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
            o.put("w", w);
            o.put("h", h);
            JSONArray arr = new JSONArray();
            int count = 0;
            android.util.SparseBooleanArray checked = listView.getCheckedItemPositions();
            for (int i = 0; i < checked.size(); i++) {
                if (checked.valueAt(i)) {
                    int pos = checked.keyAt(i);
                    if (pos >= 0 && pos < apps.size()) {
                        arr.put(apps.get(pos).pkg);
                        count++;
                    }
                }
            }
            o.put("pkgs", arr);
            prefs.edit().putString(ConfigProvider.KEY, o.toString()).apply();
            try {
                getContentResolver().notifyChange(
                        android.net.Uri.parse("content://" + ConfigProvider.AUTHORITY + "/config"),
                        null);
            } catch (Throwable ignored) {
            }
            Toast.makeText(this, "Сохранено: " + count + " игр(ы), " + w + "×" + h,
                    Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Ошибка сохранения: " + t, Toast.LENGTH_LONG).show();
        }
    }

    private static final class AppEntry {
        final String pkg;
        final String label;

        AppEntry(String pkg, String label) {
            this.pkg = pkg;
            this.label = label;
        }
    }
}
