# Spine Smart для Windows по USB

[Скачать ZIP](https://raw.githubusercontent.com/dcbatipm/spine_smart/main/downloads/SpineSmart-Windows-USB.zip).

1. Распакуйте архив и запустите `SpineSmart-USB.exe`.
2. Подключите ESP32-C3 к компьютеру кабелем USB с передачей данных. Выберите COM-порт ESP и нажмите **«Подключить»**.
3. Верхний график показывает ускорение в g. Нижний показывает угловую скорость в °/с. Оба отображают последние 10 секунд.

Монитор читает ответ команды `diag` на скорости 115200 бод. Команда доступна в прошивке ESP32-C3 0.3.0. Если порт занят, закройте монитор Arduino или другое приложение, которое использует этот порт.

`SpineSmartUsbMonitor.cs` собирается компилятором C# из .NET Framework с библиотеками `System.Windows.Forms`, `System.Drawing` и `System.Web.Extensions`.
