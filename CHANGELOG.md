# Changelog

Все заметные изменения проекта. Формат — [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/),
версии — [Semantic Versioning](https://semver.org/lang/ru/).

## [2.1] — 2026-12-11

### Добавлено
- Профили игр: список пакетов и целевое разрешение в приложении модуля.
- Определение активной игры через `ActivityTaskSupervisor#updateTopResumedActivityIfNeeded`.
- Автоматическое включение разрешения при входе в игру и откат при выходе.
- Настройки в device-protected storage + `directBootAware` провайдер: конфиг
  читается даже до разблокировки устройства.
- Применение новых настроек на лету через `ContentObserver` (без перезагрузки).

### Исправлено
- Ложный откат разрешения во время перезапуска Activity игры из-за смены размера
  (переходные `null` в `mTopResumedActivity` теперь игнорируются).
- Настройки больше не читаются раз в секунду: обновление по подписке и по смене
  переднего плана (не чаще одного запроса в 2 секунды).

## [2.0] — 2026-12-11

### Добавлено
- Приложение модуля: экран настроек (тумблер, W×H, пресеты 4:3 / 16:9 / 16:10,
  список приложений).
- Экспортированный read-only `ContentProvider` для передачи настроек в
  system_server.
- Переключение разрешения через `DisplayContent#updateBaseDisplayMetrics` +
  `reconfigureDisplayLocked` без записи в `Settings.Global`.

## [1.0] — 2026-12-10

### Добавлено
- Первая версия: растяжение логического кадра на всю физическую матрицу.
- Хуки `DisplayDevice#setProjectionLocked` и
  `LogicalDisplay#configureDisplayLocked` для встроенной панели.
- Манифест Xposed-модуля (`xposedmodule`, `xposeddescription`, `xposedminversion`)
  и `assets/xposed_init`.
