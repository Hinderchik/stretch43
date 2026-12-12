package com.steelrubicon.stretch43;

import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Stretch 4:3, версия 3.3 (Android 14–17).
 *
 * 1) Убирает чёрные полосы: подменяет displayRect в
 *    DisplayDevice#setProjectionLocked / LogicalDisplay#configureDisplayLocked,
 *    растягивая логический кадр на всю физическую панель. То же самое
 *    прокидывается на виртуальные дисплеи-зеркала (запись экрана через
 *    MediaProjection): пока включён модуль и игра на переднем плане,
 *    видео записчика растянуто без полос в том же стиле, что и экран.
 *
 * 2) Профили игр: пока приложение из списка находится на переднем плане,
 *    модуль выставляет выбранное разрешение через
 *    DisplayContent#updateBaseDisplayMetrics + reconfigureDisplayLocked
 *    (тот же путь, что и у "wm size", но без сохранения в Settings.Global).
 *    Когда игра уходит с переднего плана — возвращает исходный размер.
 *    Для каждой игры можно задать своё разрешение (per-game профиль):
 *    у одной игры — 4:3, у другой — 16:10, у третьей — родная 20:9.
 *    Флаг "подгонять DPI пропорционально" масштабирует density в той же
 *    пропорции, в которой растёт ширина, — интерфейс не мельчает.
 *
 * 3) Фиксация поворота: пока отмеченная игра на переднем плане, дисплей
 *    принудительно переводится в альбомную ориентацию (90° или 270°,
 *    сторона настраивается) через DisplayRotation#setUserRotation (ручной
 *    режим) — то же самое, что делает публичный API
 *    WindowManager#freezeRotation. При выходе из игры дисплей возвращается
 *    в прежнее состояние (mode/rotation), действовавшее до запуска.
 *
 * Список игр, разрешения (общее и per-game), флаги DPI и фиксации поворота
 * хранятся в приложении модуля (device-protected storage) и читаются здесь
 * через экспортированный ContentProvider.
 */
public final class Stretch43Module implements IXposedHookLoadPackage {

    private static final String TAG = "Stretch43: ";
    private static final String CLASS_LOGICAL_DISPLAY = "com.android.server.display.LogicalDisplay";
    private static final String CLASS_DISPLAY_DEVICE = "com.android.server.display.DisplayDevice";
    private static final String CLASS_TASK_SUPERVISOR = "com.android.server.wm.ActivityTaskSupervisor";

    private static final String CONFIG_URI = "content://com.steelrubicon.stretch43.config/config";

    private static final int TYPE_INTERNAL = 1;
    /** DisplayDeviceInfo.TYPE_VIRTUAL — зеркало записи экрана (MediaProjection). */
    private static final int TYPE_VIRTUAL = 3;
    /** Задержка перед откатом: короткие переключения внутри игры не сбрасывают профиль. */
    private static final long RESTORE_DELAY_MS = 900L;
    /** Не чаще одного запроса настроек в это окно (мс). */
    private static final long CONFIG_TTL_MS = 2000L;

    private static volatile String sLastApplied = null;

    // ---- состояние профилей ----
    private static volatile Config sConfig = Config.EMPTY;
    private static volatile String sLastConfigJson = null;
    private static volatile String sTopPackage = null;
    private static volatile Context sContext = null;
    private static volatile boolean sConfigSyncStarted = false;

    private static Handler sHandler = null;
    private static volatile Object sWms = null;
    private static volatile Object sGlobalLock = null;

    private static boolean sProfileApplied = false;
    private static int sAppliedW = 0;
    private static int sAppliedH = 0;
    private static boolean sAppliedDpiScale = false;
    private static String sAppliedFor = null;

    // ---- состояние фиксации поворота ----
    /** Surface.ROTATION_90 — альбомная ориентация, кнопки громкости сверху. */
    private static final int ROTATION_90 = 1;
    /** Surface.ROTATION_270 — альбомная ориентация, кнопки громкости снизу (по умолчанию). */
    private static final int ROTATION_270 = 3;
    /** ROTATION_MODE_FIXED: 0 = авто, 1 = ручной (замороженный) режим. */
    private static final int ROTATION_MODE_FIXED = 1;
    private static boolean sRotationFixed = false;
    private static int sRotationSide = ROTATION_270;
    private static int sPrevRotationMode = 0;
    private static int sPrevUserRotation = 0;

    private static int sBaseW = 0;
    private static int sBaseH = 0;
    private static int sBaseDensity = 0;
    private static float sBaseXdpi = 0f;
    private static float sBaseYdpi = 0f;

    private static final Object CFG_LOCK = new Object();
    private static long sLastQueryAt = 0L;
    private static boolean sQuerying = false;

    private static final Runnable sSyncRunnable = new Runnable() {
        @Override
        public void run() {
            syncDisplay();
        }
    };

    @Override
    public void handleLoadPackage(LoadPackageParam lpparam) {
        if (!"android".equals(lpparam.packageName)) {
            return;
        }
        sHandler = new Handler(Looper.getMainLooper());

        XposedBridge.log(TAG + "android " + Build.VERSION.RELEASE
                + " (SDK " + Build.VERSION.SDK_INT + "), установка хуков v3.3");

        hookSetProjectionLocked(lpparam.classLoader);
        hookLogicalDisplayConfigure(lpparam.classLoader);
        hookForeground(lpparam.classLoader);
    }

    // =====================================================================
    // 1) Проекция на всю панель (без полос)
    // =====================================================================
    private void hookSetProjectionLocked(ClassLoader cl) {
        try {
            final Class<?> displayDeviceClass = XposedHelpers.findClass(CLASS_DISPLAY_DEVICE, cl);
            final Set<XC_MethodHook.Unhook> unhooks = XposedBridge.hookAllMethods(
                    displayDeviceClass, "setProjectionLocked", new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (param.args == null || param.args.length < 4) {
                                    return;
                                }
                                Object displayDevice = param.thisObject;
                                Object transaction = param.args[0];
                                int orientation = ((Number) param.args[1]).intValue();
                                Object layerStackArg = param.args[2];
                                if (transaction == null || !(layerStackArg instanceof Rect)) {
                                    return;
                                }

                                Object deviceInfo = XposedHelpers.callMethod(
                                        displayDevice, "getDisplayDeviceInfoLocked");
                                if (deviceInfo == null) {
                                    return;
                                }
                                int type = XposedHelpers.getIntField(deviceInfo, "type");
                                if (type != TYPE_INTERNAL && type != TYPE_VIRTUAL) {
                                    return;
                                }
                                if (type == TYPE_VIRTUAL) {
                                    // Виртуальный дисплей (запись экрана / зеркало):
                                    // растягиваем только пока модуль включён и игра
                                    // из списка на переднем плане — иначе записчик
                                    // снимал бы стандартное «вписывание с полями».
                                    Config cfg = sConfig;
                                    String pkg = sTopPackage;
                                    if (cfg == null || !cfg.enabled
                                            || pkg == null || !cfg.pkgs.contains(pkg)) {
                                        return;
                                    }
                                }

                                int physicalW = XposedHelpers.getIntField(deviceInfo, "width");
                                int physicalH = XposedHelpers.getIntField(deviceInfo, "height");
                                if (physicalW <= 0 || physicalH <= 0) {
                                    return;
                                }

                                Rect layerStack = (Rect) layerStackArg;
                                Rect fullPanel = buildFullPanelRect(orientation, physicalW, physicalH);
                                if (fullPanel == null) {
                                    return;
                                }
                                if (layerStack.width() == fullPanel.width()
                                        && layerStack.height() == fullPanel.height()) {
                                    return;
                                }

                                param.args[3] = fullPanel;
                                logApplied("setProjectionLocked", orientation,
                                        layerStack, fullPanel, physicalW, physicalH);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + "ошибка в setProjectionLocked: " + t);
                            }
                        }
                    });

            XposedBridge.log(TAG + "DisplayDevice#setProjectionLocked: методов " + unhooks.size());
        } catch (Throwable t) {
            XposedBridge.log(TAG + "не удалось захукать DisplayDevice: " + t);
        }
    }

    private void hookLogicalDisplayConfigure(ClassLoader cl) {
        try {
            final Class<?> logicalDisplayClass = XposedHelpers.findClass(CLASS_LOGICAL_DISPLAY, cl);
            final Set<XC_MethodHook.Unhook> unhooks = XposedBridge.hookAllMethods(
                    logicalDisplayClass, "configureDisplayLocked", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Object logicalDisplay = param.thisObject;
                                int displayId = XposedHelpers.getIntField(logicalDisplay, "mDisplayId");
                                if (displayId != 0) {
                                    return;
                                }
                                if (param.args == null || param.args.length < 3) {
                                    return;
                                }
                                Object transaction = param.args[0];
                                Object displayDevice = param.args[1];
                                if (transaction == null || displayDevice == null) {
                                    return;
                                }

                                Object deviceInfo = XposedHelpers.callMethod(
                                        displayDevice, "getDisplayDeviceInfoLocked");
                                if (deviceInfo == null) {
                                    return;
                                }
                                int physicalW = XposedHelpers.getIntField(deviceInfo, "width");
                                int physicalH = XposedHelpers.getIntField(deviceInfo, "height");
                                if (physicalW <= 0 || physicalH <= 0) {
                                    return;
                                }

                                Object displayInfo = XposedHelpers.callMethod(
                                        logicalDisplay, "getDisplayInfoLocked");
                                if (displayInfo == null) {
                                    return;
                                }
                                int logicalW = XposedHelpers.getIntField(displayInfo, "logicalWidth");
                                int logicalH = XposedHelpers.getIntField(displayInfo, "logicalHeight");
                                int displayRotation = XposedHelpers.getIntField(displayInfo, "rotation");
                                int deviceRotation = XposedHelpers.getIntField(deviceInfo, "rotation");
                                int orientation = ((displayRotation + deviceRotation) % 4 + 4) % 4;

                                Rect fullPanel = buildFullPanelRect(orientation, physicalW, physicalH);
                                if (fullPanel == null) {
                                    return;
                                }
                                if (logicalW == fullPanel.width() && logicalH == fullPanel.height()) {
                                    return;
                                }

                                Rect layerStack = new Rect(0, 0, logicalW, logicalH);
                                XposedHelpers.callMethod(displayDevice, "setProjectionLocked",
                                        transaction, orientation, layerStack, fullPanel);
                                logApplied("configureDisplayLocked", orientation,
                                        layerStack, fullPanel, physicalW, physicalH);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + "ошибка в configureDisplayLocked: " + t);
                            }
                        }
                    });

            XposedBridge.log(TAG + "LogicalDisplay#configureDisplayLocked: методов " + unhooks.size());
        } catch (Throwable t) {
            XposedBridge.log(TAG + "не удалось захукать LogicalDisplay: " + t);
        }
    }

    // =====================================================================
    // 2) Активный пакет + применение разрешения
    // =====================================================================
    private void hookForeground(ClassLoader cl) {
        try {
            final Class<?> supervisorClass = XposedHelpers.findClass(CLASS_TASK_SUPERVISOR, cl);
            final Set<XC_MethodHook.Unhook> unhooks = XposedBridge.hookAllMethods(
                    supervisorClass, "updateTopResumedActivityIfNeeded", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Object supervisor = param.thisObject;
                                captureSystemServices(supervisor);

                                Object record = XposedHelpers.getObjectField(
                                        supervisor, "mTopResumedActivity");
                                String pkg = null;
                                if (record != null) {
                                    Object p = XposedHelpers.getObjectField(record, "packageName");
                                    if (p instanceof String) {
                                        pkg = (String) p;
                                    }
                                }
                                onForegroundChanged(pkg);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + "ошибка в хуке foreground: " + t);
                            }
                        }
                    });

            XposedBridge.log(TAG + "ActivityTaskSupervisor#updateTopResumedActivityIfNeeded: методов "
                    + unhooks.size());
        } catch (Throwable t) {
            XposedBridge.log(TAG + "не удалось захукать foreground: " + t);
        }
    }

    /** Достаёт Context, WindowManagerService и его глобальный lock, запускает чтение конфига. */
    private static void captureSystemServices(Object supervisor) {
        try {
            Object atm = XposedHelpers.getObjectField(supervisor, "mService");
            if (atm == null) {
                return;
            }
            if (sWms == null) {
                Object wms = XposedHelpers.getObjectField(atm, "mWindowManager");
                if (wms != null) {
                    sWms = wms;
                    sGlobalLock = XposedHelpers.getObjectField(wms, "mGlobalLock");
                }
            }
            if (sContext == null) {
                Object ctx = XposedHelpers.getObjectField(atm, "mContext");
                if (ctx instanceof Context) {
                    sContext = (Context) ctx;
                }
            }
            if (sContext != null && !sConfigSyncStarted) {
                startConfigSync(sContext);
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "captureSystemServices: " + t);
        }
    }

    private static void onForegroundChanged(String pkg) {
        if (pkg == null) {
            // Переходный момент (relaunch/анимация): не трогаем разрешение,
            // иначе игра успевает вернуться уже после ложного отката.
            return;
        }
        if (!TextUtils.equals(pkg, sTopPackage)) {
            XposedBridge.log(TAG + "передний план: " + pkg);
        }
        sTopPackage = pkg;

        requestConfigRefresh(false);

        Config cfg = sConfig;
        boolean inGame = cfg.pkgs.contains(pkg);
        boolean want = (cfg.enabled && inGame) || (cfg.fixRotation && inGame);
        if (want) {
            sHandler.removeCallbacks(sSyncRunnable);
            sHandler.post(sSyncRunnable);
        } else if (sProfileApplied || sRotationFixed) {
            // небольшая задержка: системные диалоги/сплэш не должны сбрасывать профиль
            sHandler.removeCallbacks(sSyncRunnable);
            sHandler.postDelayed(sSyncRunnable, RESTORE_DELAY_MS);
        }
    }

    private static void syncDisplay() {
        if (sWms == null || sGlobalLock == null) {
            return;
        }
        try {
            synchronized (sGlobalLock) {
                Config cfg = sConfig;
                String pkg = sTopPackage;
                boolean inGame = pkg != null && cfg.pkgs.contains(pkg);
                boolean want = cfg.enabled && inGame;

                if (want) {
                    GameProfile gp = cfg.profileFor(pkg);
                    if (!sProfileApplied || sAppliedFor == null
                            || !sAppliedFor.equals(pkg)
                            || sAppliedW != gp.w || sAppliedH != gp.h
                            || sAppliedDpiScale != gp.dpiScale) {
                        applyProfile(pkg, gp.w, gp.h, gp.dpiScale);
                    }
                } else if (sProfileApplied) {
                    restoreProfile();
                }

                // Фиксация поворота работает независимо от растяжения:
                // нужна только отмеченная игра на экране и включённый флаг.
                boolean wantFix = cfg.fixRotation && inGame;
                if (wantFix && (!sRotationFixed || sRotationSide != cfg.rotationSide)) {
                    // смена стороны (90°/270°): снять прежнюю фиксацию и выставить новую
                    if (sRotationFixed) {
                        releaseLandscapeRotation();
                    }
                    sRotationSide = cfg.rotationSide;
                    fixLandscapeRotation(cfg.rotationSide);
                } else if (!wantFix && sRotationFixed) {
                    releaseLandscapeRotation();
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "syncDisplay: " + t);
        }
    }

    private static Object defaultDisplayContent() {
        Object root = XposedHelpers.getObjectField(sWms, "mRoot");
        return XposedHelpers.callMethod(root, "getDisplayContent", 0);
    }

    /**
     * Применяет профиль: разрешение w×h и плотность. При dpiScale = true
     * density масштабируется пропорционально росту ширины (w / sBaseW),
     * чтобы UI игры не мельчал на растянутом кадре.
     */
    private static void applyProfile(String pkg, int w, int h, boolean dpiScale) {
        try {
            Object dc = defaultDisplayContent();
            if (dc == null) {
                return;
            }
            if (!sProfileApplied) {
                sBaseW = XposedHelpers.getIntField(dc, "mBaseDisplayWidth");
                sBaseH = XposedHelpers.getIntField(dc, "mBaseDisplayHeight");
                sBaseDensity = XposedHelpers.getIntField(dc, "mBaseDisplayDensity");
                sBaseXdpi = XposedHelpers.getFloatField(dc, "mBaseDisplayPhysicalXDpi");
                sBaseYdpi = XposedHelpers.getFloatField(dc, "mBaseDisplayPhysicalYDpi");
            }
            int effectiveDensity = sBaseDensity;
            if (dpiScale && sBaseW > 0 && sBaseDensity > 0) {
                effectiveDensity = Math.max(120, Math.round(sBaseDensity
                        * ((float) w / sBaseW)));
            }
            XposedHelpers.callMethod(dc, "updateBaseDisplayMetrics",
                    w, h, effectiveDensity, sBaseXdpi, sBaseYdpi);
            XposedHelpers.callMethod(dc, "reconfigureDisplayLocked");
            sProfileApplied = true;
            sAppliedFor = pkg;
            sAppliedW = w;
            sAppliedH = h;
            sAppliedDpiScale = dpiScale;
            XposedBridge.log(TAG + "профиль включён: " + w + "x" + h
                    + " @ " + effectiveDensity + " dpi"
                    + (dpiScale ? " (пропорционально)" : "")
                    + " для " + pkg + " (было " + sBaseW + "x" + sBaseH
                    + " @ " + sBaseDensity + ")");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "applyProfile: " + t);
        }
    }

    private static void restoreProfile() {
        try {
            Object dc = defaultDisplayContent();
            if (dc == null || sBaseW <= 0 || sBaseH <= 0) {
                sProfileApplied = false;
                sAppliedFor = null;
                sAppliedW = 0;
                sAppliedH = 0;
                sAppliedDpiScale = false;
                return;
            }
            XposedHelpers.callMethod(dc, "updateBaseDisplayMetrics",
                    sBaseW, sBaseH, sBaseDensity, sBaseXdpi, sBaseYdpi);
            XposedHelpers.callMethod(dc, "reconfigureDisplayLocked");
            sProfileApplied = false;
            sAppliedFor = null;
            sAppliedW = 0;
            sAppliedH = 0;
            sAppliedDpiScale = false;
            XposedBridge.log(TAG + "профиль выключен, возвращено " + sBaseW + "x" + sBaseH
                    + " @ " + sBaseDensity + " dpi");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "restoreProfile: " + t);
        }
    }

    // =====================================================================
    // 3) Фиксация поворота в альбомную ориентацию
    // =====================================================================

    /**
     * Переводит дисплей в ручной режим с поворотом в альбомную сторону
     * (90° или 270°). Сохраняет прежний режим/поворот для отката.
     * Вызывается под глобальным локом WMS — так же, как WMS сам в
     * freezeDisplayRotation → DisplayContent#getDisplayRotation().
     */
    private static void fixLandscapeRotation(int rotation) {
        try {
            Object dr = displayRotation();
            if (dr == null) {
                return;
            }
            sPrevRotationMode = ((Number) XposedHelpers.callMethod(
                    dr, "getUserRotationMode")).intValue();
            sPrevUserRotation = ((Number) XposedHelpers.callMethod(
                    dr, "getUserRotation")).intValue();
            XposedHelpers.callMethod(dr, "setUserRotation",
                    ROTATION_MODE_FIXED, rotation);
            sRotationFixed = true;
            sRotationSide = rotation;
            XposedBridge.log(TAG + "поворот зафиксирован в альбомный ("
                    + (rotation == ROTATION_90 ? "90°" : "270°") + ") для "
                    + sTopPackage + " (было: mode=" + sPrevRotationMode
                    + ", rot=" + sPrevUserRotation + ")");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "fixLandscapeRotation: " + t);
        }
    }

    /** Возвращает режим и поворот, действовавшие до запуска игры. */
    private static void releaseLandscapeRotation() {
        try {
            Object dr = displayRotation();
            if (dr != null) {
                XposedHelpers.callMethod(dr, "setUserRotation",
                        sPrevRotationMode, sPrevUserRotation);
            }
            sRotationFixed = false;
            XposedBridge.log(TAG + "поворот разблокирован, возвращён режим "
                    + sPrevRotationMode + ", поворот " + sPrevUserRotation);
        } catch (Throwable t) {
            XposedBridge.log(TAG + "releaseLandscapeRotation: " + t);
        }
    }

    /** DisplayRotation дисплея 0 (вызывать только под глобальным локом). */
    private static Object displayRotation() {
        Object dc = defaultDisplayContent();
        if (dc == null) {
            return null;
        }
        return XposedHelpers.callMethod(dc, "getDisplayRotation");
    }

    // =====================================================================
    // 4) Чтение конфигурации из приложения модуля
    // =====================================================================
    private static void startConfigSync(final Context ctx) {
        synchronized (Stretch43Module.class) {
            if (sConfigSyncStarted) {
                return;
            }
            sConfigSyncStarted = true;
        }
        requestConfigRefresh(true);
        try {
            ContentResolver cr = ctx.getContentResolver();
            cr.registerContentObserver(Uri.parse(CONFIG_URI), false,
                    new ContentObserver(new Handler(Looper.getMainLooper())) {
                        @Override
                        public void onChange(boolean selfChange) {
                            requestConfigRefresh(true);
                        }
                    });
            XposedBridge.log(TAG + "подписка на настройки установлена");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "не удалось подписаться на настройки: " + t);
        }
    }

    private static void requestConfigRefresh(final boolean force) {
        final Context ctx = sContext;
        if (ctx == null) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        synchronized (CFG_LOCK) {
            if (sQuerying) {
                return;
            }
            if (!force && now - sLastQueryAt < CONFIG_TTL_MS) {
                return;
            }
            sLastQueryAt = now;
            sQuerying = true;
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String json = queryConfig(ctx);
                    if (json != null && !json.equals(sLastConfigJson)) {
                        sLastConfigJson = json;
                        sConfig = Config.parse(json);
                        XposedBridge.log(TAG + "конфиг обновлён: enabled=" + sConfig.enabled
                                + ", " + sConfig.w + "x" + sConfig.h
                                + ", игр: " + sConfig.pkgs.size()
                                + ", фикс: " + (sConfig.fixRotation ? "вкл" : "выкл"));
                        sHandler.post(sSyncRunnable);
                    }
                } catch (Throwable t) {
                    Log.w("Stretch43", "config query: " + t);
                } finally {
                    synchronized (CFG_LOCK) {
                        sQuerying = false;
                    }
                }
            }
        }, "Stretch43-cfg");
        t.setDaemon(true);
        t.start();
    }

    private static String queryConfig(Context ctx) {
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(Uri.parse(CONFIG_URI),
                    new String[]{"json"}, null, null, null);
            if (c != null && c.moveToFirst()) {
                return c.getString(0);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return null;
    }

    // =====================================================================
    // Вспомогательное
    // =====================================================================
    private static Rect buildFullPanelRect(int orientation, int physicalW, int physicalH) {
        int rot = ((orientation % 4) + 4) % 4;
        boolean swap = (rot == 1 || rot == 3);
        int w = swap ? physicalH : physicalW;
        int h = swap ? physicalW : physicalH;
        if (w <= 0 || h <= 0) {
            return null;
        }
        return new Rect(0, 0, w, h);
    }

    private static void logApplied(String where, int orientation, Rect src, Rect dst,
                                   int physicalW, int physicalH) {
        String key = where + "|" + orientation + "|" + src.width() + "x" + src.height()
                + "|" + dst.width() + "x" + dst.height();
        if (key.equals(sLastApplied)) {
            return;
        }
        sLastApplied = key;
        XposedBridge.log(TAG + where + ": " + src.width() + "x" + src.height()
                + " -> " + dst.width() + "x" + dst.height()
                + " (панель " + physicalW + "x" + physicalH + ", orientation=" + orientation + ")");
    }

    /**
     * Per-game профиль: w/h = 0 — использовать глобальное разрешение.
     * dpiOverride = false — использовать глобальный флаг dpi_scale.
     */
    static final class GameProfile {
        final int w;
        final int h;
        final boolean dpiScale;
        final boolean dpiOverride;

        GameProfile(int w, int h, boolean dpiScale, boolean dpiOverride) {
            this.w = w;
            this.h = h;
            this.dpiScale = dpiScale;
            this.dpiOverride = dpiOverride;
        }
    }

    /** Конфиг из приложения. */
    static final class Config {
        static final Config EMPTY = new Config(false, 1200, 1600,
                Collections.<String>emptySet(), false, false, ROTATION_270,
                Collections.<String, GameProfile>emptyMap());

        final boolean enabled;
        final int w;
        final int h;
        final Set<String> pkgs;
        final boolean fixRotation;
        final boolean dpiScale;
        final int rotationSide;
        final Map<String, GameProfile> profiles;

        private Config(boolean enabled, int w, int h, Set<String> pkgs,
                      boolean fixRotation, boolean dpiScale, int rotationSide,
                      Map<String, GameProfile> profiles) {
            this.enabled = enabled;
            this.w = w;
            this.h = h;
            this.pkgs = pkgs;
            this.fixRotation = fixRotation;
            this.dpiScale = dpiScale;
            this.rotationSide = rotationSide;
            this.profiles = profiles;
        }

        /** Профиль для пакета: per-game с фолбэком на глобальные w/h и dpi_scale. */
        GameProfile profileFor(String pkg) {
            GameProfile gp = profiles.get(pkg);
            if (gp == null) {
                return new GameProfile(w, h, dpiScale, false);
            }
            int gw = gp.w > 0 ? gp.w : w;
            int gh = gp.h > 0 ? gp.h : h;
            boolean gDpi = gp.dpiOverride ? gp.dpiScale : dpiScale;
            return new GameProfile(gw, gh, gDpi, gp.dpiOverride);
        }

        static Config parse(String json) {
            try {
                JSONObject o = new JSONObject(json);
                boolean enabled = o.optBoolean("enabled", false);
                int w = o.optInt("w", 1200);
                int h = o.optInt("h", 1600);
                w = Math.max(200, Math.min(10000, w));
                h = Math.max(200, Math.min(10000, h));
                boolean fixRotation = o.optBoolean("fix_rotation", false);
                boolean dpiScale = o.optBoolean("dpi_scale", false);
                int rotationSide = o.optInt("rotation_side", ROTATION_270);
                if (rotationSide != ROTATION_90 && rotationSide != ROTATION_270) {
                    rotationSide = ROTATION_270;
                }
                Set<String> set = new HashSet<>();
                JSONArray arr = o.optJSONArray("pkgs");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        String p = arr.optString(i, null);
                        if (p != null && !p.isEmpty()) {
                            set.add(p);
                        }
                    }
                }
                Map<String, GameProfile> profiles = new HashMap<>();
                JSONObject profObj = o.optJSONObject("profiles");
                if (profObj != null) {
                    java.util.Iterator<String> it = profObj.keys();
                    while (it.hasNext()) {
                        String p = it.next();
                        JSONObject po = profObj.optJSONObject(p);
                        if (po == null) {
                            continue;
                        }
                        int gw = po.optInt("w", 0);
                        int gh = po.optInt("h", 0);
                        gw = Math.max(0, Math.min(10000, gw));
                        gh = Math.max(0, Math.min(10000, gh));
                        boolean gDpi = po.optBoolean("dpi", dpiScale);
                        boolean dpiOverride = po.has("dpi");
                        if (gw > 0 || gh > 0 || dpiOverride) {
                            profiles.put(p, new GameProfile(gw, gh, gDpi, dpiOverride));
                        }
                    }
                }
                return new Config(enabled, w, h, set, fixRotation, dpiScale,
                        rotationSide, profiles);
            } catch (Throwable t) {
                return EMPTY;
            }
        }
    }
}
