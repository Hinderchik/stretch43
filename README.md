# Stretch43

[![License: MIT](https://img.shields.io/badge/license-MIT-green.svg)](LICENSE)
[![Android 14–17](https://img.shields.io/badge/Android-14%E2%80%9317-3ddc84.svg)](https://developer.android.com/about/versions/16)
[![LSPosed](https://img.shields.io/badge/LSPosed-API%2082-4a90e2.svg)](https://github.com/JingMatrix/LSPosed)

Xposed/LSPosed-модуль для Android 14–17, который убирает чёрные полосы
(letterbox/pillarbox) при нестандартном логическом разрешении дисплея и умеет
включать выбранное разрешение **только для выбранных игр**.

Игры вроде Blood Strike или Delta Force на экране 20:9 обычно получают
«квадратную» картинку с полями по бокам. Модуль растягивает логический кадр
(например, 4:3) на всю физическую матрицу — без полей. А профили игр позволяют
держать системное разрешение обычным и переключать его только на время игры.

> Приложение модуля называется **Stretch 4:3**, пакет
> `com.steelrubicon.stretch43`, репозиторий — `stretch43`.

## Возможности

- **Без полос.** Подменяет итоговую проекцию дисплея в system_server, поэтому
  чёрные поля исчезают и при `wm size`, и при смене разрешения профилем.
- **Профили игр.** Список пакетов + целевое разрешение. Пока игра на переднем
  плане — разрешение включено, при выходе автоматически возвращается исходное.
- **Альбомная ориентация в играх.** Пока отмеченная игра на переднем плане,
  дисплей принудительно переводится в альбомную ориентацию (270°); при выходе
  возвращается прежний режим (авто/ручной) и поворот. Тумблер «Ориентация
  экрана» в приложении; работает независимо от растяжения.
- **Настройки в приложении.** Тумблер, W×H (портретная база, как у `wm size`),
  пресеты 4:3 / 16:9 / 16:10 / «Панель», поиск по играм и чек-лист установленных
  приложений с иконками.
- **Понятный экран.** Тёмная card-раскладка, живой предпросмотр пропорции,
  счётчик выбранных игр и закреплённая кнопка сохранения.
- **Без «залипания».** Размер меняется напрямую в `DisplayContent`, без записи в
  `Settings.Global "display_size_forced"`: после игры `wm size` снова показывает
  только физический размер.
- **Применяется на лету.** Сохранение в приложении подхватывается через
  `ContentObserver` — без перезагрузки.
- **Работает до разблокировки.** Настройки лежат в device-protected storage,
  провайдер `directBootAware`.

## Требования

- Android 14–17 (AOSP-подобная прошивка) — подробности в разделе
  [«Совместимость»](#совместимость);
- root (Magisk / KernelSU) и LSPosed (Zygisk), включая Vector/LSPosed 2.x;
- Xposed API 82 (используется только при сборке, `compileOnly`).

## Установка

### Готовый APK

Скачайте `app-debug.apk` из [Releases](../../releases) и установите:

```bash
adb install -r stretch43-<version>.apk
```

### Сборка из исходников

Нужны JDK 17 и Android SDK с platform 34.

```bash
JAVA_HOME=/path/to/jdk17 ANDROID_HOME=/path/to/android-sdk ./build.sh
# либо
./gradlew assembleDebug
```

APK появится в `app/build/outputs/apk/debug/app-debug.apk`.

## Активация в LSPosed

1. LSPosed Manager → «Модули» → **Stretch 4:3** → включить.
2. «Область действия» (Scope) → отметить только **Системный фреймворк**
   (System Framework). Само приложение модуля в scope добавлять не нужно.
   В LSPosed 1.9.x этот пункт в базе называется `android`, в Vector/LSPosed 2.x —
   `system`; в интерфейсе он в любом случае подписан как «Системный фреймворк».
3. Перезагрузить устройство или перезапустить system_server:
   `su -c 'stop; start'`.
4. Открыть приложение **Stretch 4:3** и настроить профиль (см. ниже).

## Использование

1. Включите тумблер **«Профили включены»**.
2. Укажите разрешение в **портретной базе** — так же, как для `wm size`.
   Для 4:3 на панели 720×1600 это `1200 × 1600`; в ландшафте получится
   1600×1200. Кнопки-пресеты подставляют значения автоматически.
3. Найдите игру через поиск (по названию или пакету) и отметьте её в списке
   (можно несколько).
4. Нажмите **«Сохранить и применить»**.

Дальше всё автоматически: открыли игру — разрешение переключилось, вышли —
вернулось исходное. Одно разрешение действует на все отмеченные игры.

## Как это работает

Кратко: два независимых механизма.

| Механизм | Точка внедрения |
|---|---|
| Растяжение на всю панель | `DisplayDevice#setProjectionLocked` (основной) и `LogicalDisplay#configureDisplayLocked` (страховка) |
| Определение активной игры | `ActivityTaskSupervisor#updateTopResumedActivityIfNeeded` → `mTopResumedActivity.packageName` |
| Смена разрешения | `DisplayContent#updateBaseDisplayMetrics` + `reconfigureDisplayLocked()` |
| Фиксация ориентации | `DisplayContent#getDisplayRotation()` → `DisplayRotation#setUserRotation(mode=1 [ручной], rotation=270°)` под глобальным локом WMS (то же, что `WindowManager#freezeRotation`) |

Подробный разбор — в [docs/how-it-works.md](docs/how-it-works.md).

## Проверка

```bash
# после активации модуля
adb shell su -c 'grep -h Stretch43 /data/adb/lspd/log/*' | head
# ожидаем: setProjectionLocked: методов 1
#          configureDisplayLocked: методов 1
#          updateTopResumedActivityIfNeeded: методов 1

# полосы при ручном 4:3
adb shell wm size 1200x1600
adb shell dumpsys display | grep mViewports
# physicalFrame должен быть Rect(0, 0 - 1600, 720) в ландшафте

# профиль: открыть игру и посмотреть лог
adb shell su -c 'grep -h Stretch43 /data/adb/lspd/log/*' | tail
# "профиль включён: 1200x1600 для <пакет>"

# фиксация ориентации: включить тумблер, открыть игру
adb shell settings get system user_rotation        # должно стать 3
adb shell settings get system accelerometer_rotation # должно стать 0
# лог: "поворот зафиксирован в альбомный (270°) для <пакет>"
# после выхода из игры: "поворот разблокирован, возвращён режим …"
```

## Совместимость

Проверено на реальном устройстве — Realme RMX3834 (720×1600, density 320):

| Прошивка | Android | LSPosed | Результат |
|---|---|---|---|
| DerpFest | 14 | 1.9.2 | хуки найдены (`методов 1`), растяжение и профили работают, интерфейс проверен |
| DerpFest 16.2, GSI `BP4A.251205.006` (SDK 36) | 16 | 2.2.2 (Vector) + Zygisk Next 1.5.3 | всё то же: хуки, растяжение при `wm size`, включение/откат профиля, `wm size` остаётся физическим |
| GSI `BP4A.251205.006` (SDK 37) | 17 | 2.2.2 (Vector) + Zygisk Next 1.5.3 | хуки найдены (`методов 1`), растяжение и профили работают |

На Android 16 отдельно проверено, что сигнатуры `setProjectionLocked`,
`configureDisplayLocked`, `updateTopResumedActivityIfNeeded`,
`updateBaseDisplayMetrics` и `reconfigureDisplayLocked` не изменились, а
`configureDisplayLocked` по-прежнему вызывает `setProjectionLocked`.

Ожидается на большинстве AOSP-подобных Android 14–17 (Pixel, LineageOS,
crDroid, EvolutionX, GSI): используемые классы и сигнатуры там стандартные.

Возможные проблемы на других прошивках:

- OEM-прошивки (One UI, HyperOS и т.п.) иногда переписывают
  `ActivityTaskSupervisor` / `DisplayContent` — тогда в логе будет
  `методов 0`, и часть функций отключится;
- в Android 16 появился «size override» по пользовательскому режиму
  (`getUserPreferredModeForSizeOverrideLocked`) — модуль его не трогает и
  переопределяет уже итоговую проекцию;
- если полосы рисует не `LogicalDisplay`, а app-compat letterbox или сама игра,
  модуль их не уберёт;
- на складных устройствах профиль меняет только дисплей 0.

## Ограничения

- Растяжение **анаморфное**: круглые объекты 4:3 на панели 20:9 станут
  овальными. Это цена полного отсутствия полос.
- Одно целевое разрешение на все выбранные пакеты (per-game — в планах).
- Профиль рассчитан на полноэкранные игры; в split-screen/multi-window
  разрешение меняется для всего дисплея.
- Нужны root и LSPosed: без них модуль не работает.

## FAQ

**Полосы остались.** После включения модуля нужна перезагрузка (или
`su -c 'stop; start'`), иначе system_server не загрузит модуль. Проверьте, что
scope — именно «Системный фреймворк», и посмотрите лог (`методов 1`).
В Vector/LSPosed 2.x модуль должен быть в scope `system` (в интерфейсе —
«Системный фреймворк»); если в логе LSPosed есть
`skipped system server`, значит scope указан как `android` и модуль в
system_server не попал.

**Разрешение не переключается.** Проверьте, что тумблер включён, пакет отмечен
и игра действительно на переднем плане. В логе должно появиться
`передний план: <пакет>` и `профиль включён`.

**Нужен ли `wm size`?** Нет. Профиль меняет размер в рантайме и не пишет
override в настройки; `wm size` остаётся физическим.

**Почему после выхода из игры разрешение меняется обратно?** Так задумано:
профиль действует только пока игра на экране, чтобы интерфейс системы оставался
обычным.

**Можно ли без root?** Нет, модуль работает внутри system_server через LSPosed.

## Структура проекта

```
app/                                  # приложение модуля (Java, без AndroidX)
  src/main/java/com/steelrubicon/stretch43/
    Stretch43Module.java              # Xposed-хуки для system_server
    ConfigProvider.java               # read-only провайдер настроек
    MainActivity.java                 # экран настроек
  src/main/assets/xposed_init         # точка входа модуля
  src/main/AndroidManifest.xml
docs/how-it-works.md                  # разбор хуков и потока данных
build.sh                              # сборка debug APK
```

## Лицензия

[MIT](LICENSE) © 2026 XunKal1
