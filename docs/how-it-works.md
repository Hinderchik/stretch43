# Как работает Stretch43

Документ описывает внутреннее устройство модуля: какие методы перехватываются,
почему выбраны именно они и как настройки попадают из приложения в
`system_server`.

## 1. Откуда берутся чёрные полосы

Физическая панель телефона имеет одно разрешение (например, 720×1600), а
логический дисплей может быть другим (`wm size 1200x1600`, игра, эмулятор).
В Android 14 за «вписывание» логического кадра в панель отвечает
`com.android.server.display.LogicalDisplay#configureDisplayLocked(...)`:

- `mTempLayerStackRect` — логический размер (сколько рисует система);
- `mTempDisplayRect` — прямоугольник внутри физической панели, куда этот кадр
  проецируется. AOSP считает его с сохранением пропорций, поэтому при
  несовпадении aspect ratio появляются поля.

Итоговая проекция отправляется в SurfaceFlinger из
`DisplayDevice#setProjectionLocked(Transaction, orientation, layerStackRect, displayRect)`.

Модуль перехватывает обе ступени и заменяет `displayRect` на всю панель.

| Хук | Режим | Что делает |
|---|---|---|
| `DisplayDevice#setProjectionLocked` | `before` | Если устройство встроенное (`DisplayDeviceInfo.type == INTERNAL`), подставляет `Rect(0, 0, W, H)` физической панели с учётом ориентации (`args[3]`). |
| `LogicalDisplay#configureDisplayLocked` | `after` | Страховка для дисплея 0: повторно вызывает `setProjectionLocked` с полной панелью, если после штатного расчёта остались поля. |

Размеры панели берутся из `DisplayDeviceInfo.width/height`, ориентация — из
`DisplayInfo.rotation + DisplayDeviceInfo.rotation`. Это делает хук корректным
и в портрете, и в ландшафте, и после поворота экрана.

## 2. Профили игр

### Определение активного пакета

Перехватывается
`com.android.server.wm.ActivityTaskSupervisor#updateTopResumedActivityIfNeeded(String)`.
После вызова читается поле `mTopResumedActivity` (`ActivityRecord`) и его
`packageName`.

- `null` (переходный момент при перезапуске Activity) **игнорируется** — иначе
  смена разрешения сама вызывает перезапуск игры, и профиль мгновенно
  откатывался бы.
- При смене пакета пишется строка `передний план: <пакет>` в лог LSPosed.

### Применение и откат

Если пакет есть в списке и профиль включён, под глобальным локом WM
(`WindowManagerService.mGlobalLock`) вызывается:

```java
displayContent.updateBaseDisplayMetrics(w, h, baseDensity, baseXdpi, baseYdpi);
displayContent.reconfigureDisplayLocked();
```

Перед первым применением запоминаются исходные значения
`mBaseDisplayWidth`, `mBaseDisplayHeight`, `mBaseDisplayDensity`,
`mBaseDisplayPhysicalXDpi`, `mBaseDisplayPhysicalYDpi`. При выходе из игры они
возвращаются.

**Почему не `setForcedSize`.** `DisplayContent#setForcedSize` — это путь
команды `wm size`, но в конце он вызывает
`DisplayWindowSettings#setForcedSize`, то есть пишет
`Settings.Global "display_size_forced"`. После игры система продолжала бы
считать размер «принудительным». Прямой вызов `updateBaseDisplayMetrics`
меняет только рантайм-состояние: `wm size` остаётся физическим, а после
перезагрузки ничего не «залипает».

**Задержка отката.** При уходе с игры откат планируется через 900 мс и
отменяется, если игра успела вернуться (например, открывался системный диалог
или Activity внутри того же процесса). Это убирает мигание разрешения.

## 3. Фиксация ориентации экрана

Пока игра из списка на переднем плане, дисплей можно принудительно перевести
в альбомную ориентацию (тумблер «Ориентация экрана → Альбомная при игре»,
ключ JSON `fix_rotation`, по умолчанию выключен):

```java
DisplayContent dc = ...;                       // дисплей 0
DisplayRotation dr = dc.getDisplayRotation();
int prevMode = dr.getUserRotationMode();       // 0 = авто, 1 = ручной
int prevRot  = dr.getUserRotation();          // 0…3
dr.setUserRotation(1, 3);                      // ручной режим + 270° (альбомная)
```

- `setUserRotation` вызывается под тем же глобальным локом
  (`WindowManagerService.mGlobalLock`), что и штатный
  `freezeDisplayRotation` в AOSP.
- При выходе из игры вызов симметричный:
  `dr.setUserRotation(prevMode, prevRot)` — возвращаются режим и поворот,
  действовавшие до запуска.
- Как и у публичного `WindowManager#freezeRotation`, пользовательский
  режим/поворот пишется в `Settings.System`
  (`accelerometer_rotation`, `user_rotation`) — при выходе восстанавливаются
  прежние значения, поэтому «залипания» на экране нет.
- Фиксация работает независимо от растяжения: нужна только отмеченная игра
  и включённый флаг.
- Если `DisplayRotation` на прошивке не найден, отключается только эта
  часть (в логе `fixLandscapeRotation: …`), растяжение и профили работают.

## 4. Доставка настроек в system_server

`system_server` не может читать `/data/data` чужого приложения, а
`XSharedPreferences` на современных Android неприменим. Поэтому используется
read-only `ContentProvider`:

- приложение сохраняет JSON в **device-protected storage**
  (`createDeviceProtectedStorageContext()`); в Android 16 файл физически лежит
  в `/data/misc/apexdata/<uuid>/prefs/<пакет>/stretch43.xml`, но провайдер
  абстрагирует путь и хуки его не знают;
- `ConfigProvider` объявлен `android:directBootAware="true"` — отвечает даже до
  первой разблокировки;
- `system_server` забирает JSON через `ContentResolver.query(...)`:
  - при смене переднего плана (не чаще одного запроса в 2 секунды),
  - по `ContentObserver` после `notifyChange(...)` из приложения.

Схема JSON:

```json
{
  "enabled": true,
  "w": 1200,
  "h": 1600,
  "fix_rotation": true,
  "pkgs": ["com.netease.newspike", "com.proxima.dfm"]
}
```

`w`/`h` — **портретная база**, как у `wm size`. Значения ограничиваются
диапазоном 200…10000. `fix_rotation` (по умолчанию `false`) включает
фиксацию дисплея в альбомную ориентацию, пока игра из `pkgs` на
переднем плане (раздел 3).

## 5. Потоки и блокировки

- Хуки выполняются в потоках `system_server`; чтение настроек — в отдельном
  демон-потоке (`Stretch43-cfg`), чтобы не блокировать WM.
- Применение/откат размера выполняется под `mGlobalLock`, тем же локом, что и
  штатные операции `WindowManagerService`.
- Обновление конфига и синхронизация дисплея идут через `Handler` главного
  лупа, поэтому состояние меняется последовательно.

## 6. Надёжность

- Все хуки обёрнуты в `try/catch (Throwable)` с записью в `XposedBridge.log` —
  ошибка модуля не роняет `system_server`.
- Учитывается только встроенная панель (`INTERNAL`), внешние HDMI/кастинг не
  затрагиваются.
- Если методы не найдены (другая прошивка), в логе будет `методов 0`, а
  остальные части модуля продолжат работать.
