# SMART WHEEL

Смартфон как руль для Windows. Сейчас: этап 7-8 (окно Windows-программы с настройками).

- `android/` - приложение для телефона (Kotlin, Jetpack Compose)
- `server/` - Windows-приёмник (.NET 8)
- `.github/workflows/android.yml` - автосборка APK на GitHub

## Сервер (Windows)
1. `winget install Microsoft.DotNet.SDK.8`
2. В папке `server`: `dotnet run`
3. При запросе брандмауэра разрешите доступ в частных сетях.
   Или (PowerShell от администратора):
   `netsh advfirewall firewall add rule name="SmartWheel" dir=in action=allow protocol=UDP localport=9876`

## Телефон
GitHub -> вкладка Actions -> Build Android -> Artifacts -> smartwheel-debug-apk.
Распакуйте zip, установите APK, введите IP компьютера, нажмите «Начать отправку».

## Этап 4: виртуальный геймпад
1. Установите драйвер ViGEmBus: страница https://github.com/nefarius/ViGEmBus/releases ->
   файл `ViGEmBus_1.22.0_x64_x86_arm64.exe` -> запустить, нажимать «Далее». Перезагрузка не требуется, если Windows не попросит.
2. В папке `server`: `dotnet run` (или `dotnet run -- 60`, где 60 - градусов наклона до полного отклонения стика).
3. Проверка: Win+R -> `joy.cpl` -> «Controller (Xbox 360 for Windows)» -> Свойства.
   Наклоняйте телефон: ось X должна двигаться.

## Этап 6: педали и кнопки
Педали на экране телефона: чем выше палец по педали, тем сильнее нажатие (газ = правый триггер, тормоз = левый).
Кнопки: A, B, X, Y, LB, RB. Назначение действий (передачи, ручник) делается в настройках игры.
Проверка: `joy.cpl` -> Свойства: триггеры показываются осью Z (газ в одну сторону, тормоз в другую), кнопки 1-6 загораются.

## Windows-программа с окном (windows/SmartWheel.App)
Заменяет консольный `server`. Не запускайте обе сразу: порт 9876 один.
- Готовый exe: GitHub -> Actions -> Build Windows -> Artifacts -> SmartWheel-windows (скачать, распаковать, запустить SmartWheel.exe).
- Или из исходников: в папке `windows/SmartWheel.App` выполнить `dotnet run`.
Настройки (угол, мёртвая зона, кривая, сглаживание, инверсия) сохраняются в %AppData%\SmartWheel\settings.json.

## Bluetooth, мышь, новый интерфейс телефона
- Bluetooth: сопрягите телефон с ПК (настройки Bluetooth Windows и Android), запустите SmartWheel.exe (в окне должно быть
  «Bluetooth: ждёт телефон»), в приложении: шестерёнка -> Bluetooth -> выбрать ПК -> СТАРТ.
- Сенсорное поле «МЫШЬ» двигает курсор на ПК (скорость настраивается в окне), касание = левый клик, кнопки ЛКМ/ПКМ рядом.
- Тормоз срабатывает сразу на 100% при касании педали.
- Кнопки как на геймпаде Xbox: ABXY, LB/RB, D-pad, BACK/START.
