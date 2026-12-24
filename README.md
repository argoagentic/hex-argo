# Hex fork: GigaAM v4 in Docker for Windows

This is a fork of the [anomalyco/hex](https://github.com/anomalyco/hex/) project.

The fork gives you local speech dictation and local Russian text correction on Windows. Hex 3.9.1 and the GigaAM v4 model run in a lightweight Docker container. A Python bridge on Windows records your voice, inserts the transcript, and shows a popup `Исправить` / `Fix spelling` button when you select text.

## Requirements

- Windows 10 or 11.
- Docker Desktop with Linux containers. Docker Compose is not required.
- Python 3.10–3.14 x64 for local text correction. Python 3.15 and 32-bit Python are not supported by `onnxruntime` yet. The installer checks the Python version, tries to install Python 3.14.6 x64 and `onnxruntime`, and shows what to install if it cannot.

## Quick start for Windows (3 steps)

1. Download `hex-argo-windows.zip` from [Releases](https://github.com/argoagentic/hex-argo/releases/latest) and run `install.cmd` inside the archive. The script deploys files to `%UserProfile%\hex-argo`, pulls the Docker image, starts the `hex-argo` container with `docker run` (no Docker Compose), creates `Hex Argo` shortcuts in the Start menu, Desktop and Startup, and enables Docker Desktop autostart. It checks the Python version and tries to install `onnxruntime` and `sounddevice`; if that fails, dictation still works and the script shows the required Python version. To remove the previous installation before installing again, run `uninstall.cmd` from the archive root; `uninstall.cmd /y` runs without confirmation and keeps the Docker image for faster reinstall. On repeat runs it compares the installed and archive versions, updates app files, model files, Python/onnxruntime/sounddevice, the Docker image and the container, and keeps the container when its image is already up to date. During every install it probes audio devices, picks the working backend and format, reports whether old WinMM or new WASAPI is used, and writes `audio-config.json`; reinstall repeats the probe for the current devices. You can also pull the image manually:
   ```powershell
   docker pull ghcr.io/argoagentic/hex-argo:latest
   ```
2. Start the bridge and dictate: use the `Hex Argo` shortcut or run `%UserProfile%\hex-argo\windows\start-hex-dictation.cmd`. The container and the app start automatically after reboot. Hold the left `Alt` key, speak in Russian, and release the key. The bridge inserts the text into the active window. A tray icon shows the bridge status. `Alt+Shift` switches the keyboard layout as usual; dictation is cancelled for that chord.
3. Select text in any window, for example in a browser, Notepad, or Word. Click the popup `Fix spelling` / `Исправить` button. Check the original and corrected text, then click `Apply` / `Применить`. The corrected text replaces the selection only after confirmation.

You can also check the container manually:

```powershell
%UserProfile%\hex-argo\windows\check-hex-dictation.cmd --prepare
```

## Что умеет

- Локальная диктовка по удержанию левого `Alt`: Hex 3.9.1 и GigaAM v4 Q8_0 в Docker-контейнере, захват микрофона и вставка текста в Windows-мосте.
- Проверка русской орфографии, пунктуации и регистра выделенного текста: локальная модель `ai-forever/sage-fredt5-distilled-95m` в формате ONNX int8, без интернета во время проверки. Исправление применяется только после подтверждения.
- Всплывающая кнопка `Исправить` после выделения текста мышью в любом окне Windows. Если окно не отдаёт выделенный текст, пункт остаётся недоступен для этого окна.
- Лёгкий Docker-образ: только Hex, модель, минимальные runtime-библиотеки и TCP-прокси на C. Python, curl и CA-сертификаты из контейнера убраны.
- Звуки старта и остановки записи, значок в трее, меню «Открыть лог» и «Выход».
- Пустые каталоги `android/` и `ios/` зарезервированы для будущих мобильных приложений. Android-приложение пока не опубликовано: сначала нужна подпись.

## Project structure

- `docker/`: `Dockerfile`, `docker-compose.yml`, `entrypoint.sh`, `proxy.c`, `.dockerignore`.
- `windows/`: `hex_hotkey.py`, `text_correct.py`, `text_fix_ui.py`, `start-hex-dictation.cmd`, `check-hex-dictation.cmd`, `ensure-container.cmd`, `hex.ico`, `sounds/`.
- `android/`, `ios/`: placeholders for future mobile apps.
- `.github/workflows/publish-image.yml`: builds and publishes `ghcr.io/argoagentic/hex-argo:latest`.

## Docker details

The Docker container is named `hex-argo`, uses volume `hex-argo-data`, and exposes the API on `127.0.0.1:47800`. The first start imports GigaAM v4 into the volume. After that the container works without the Internet. The container has restart policy `unless-stopped`, so Docker Desktop starts it again after reboot.

The Windows bridge uses `onnxruntime` only for text correction and `sounddevice` (PortAudio WASAPI) as the modern audio capture fallback. Dictation first tries WinMM (`waveIn`). If the driver rejects it, for example Realtek/Intel SST returns error 11, the bridge automatically switches to WASAPI and converts the recording to 16 kHz mono. Use `--backend auto|winmm|wasapi|browser` to choose the backend and `windows\check-microphone.cmd` to see whether the old WinMM or new WASAPI path is used. If corporate policy permits microphone capture only for the browser (and DION), the installer saves the browser backend: choose «Микрофон в браузере» in the tray menu or open `http://127.0.0.1:47801/` in Edge/Chrome, allow the microphone once and keep the tab open (it can be minimized). Audio goes only to `127.0.0.1`. If DION is running, exit it completely: it may hold the microphone exclusively. The local model is `ai-forever/sage-fredt5-distilled-95m` (MIT, 95M parameters, ONNX int8, about 135 MB compressed). The archive contains the model in `%UserProfile%\hex-argo\model`.

## Android and iOS

The `android/` and `ios/` folders are empty on purpose. Android keyboard and text correction code stays in a local branch until it has a release signing key. iOS support is a future task.

## Upstream

Original project: [anomalyco/hex](https://github.com/anomalyco/hex/).

---

# Hex fork: GigaAM v4 в Docker для Windows

Это форк проекта [anomalyco/hex](https://github.com/anomalyco/hex/).

Форк даёт локальную диктовку и локальную проверку русского текста на Windows. Hex 3.9.1 и модель GigaAM v4 работают в лёгком Docker-контейнере. Python-мост на Windows записывает голос, вставляет текст и показывает всплывающую кнопку `Исправить` при выделении текста.

## Требования

- Windows 10 или 11.
- Docker Desktop с Linux-контейнерами. Docker Compose не нужен.
- Python 3.10–3.14 x64 для локальной проверки текста и WASAPI-захвата. Python 3.15 и 32-битный Python пока не поддерживаются пакетом `onnxruntime`. Установщик проверяет версию Python, пробует установить Python 3.14.6 x64, `onnxruntime` и `sounddevice`, а при неудаче пишет, какую версию нужно поставить.

## Быстрый старт для Windows (3 шага)

1. Скачайте `hex-argo-windows.zip` в разделе [Releases](https://github.com/argoagentic/hex-argo/releases/latest) и запустите `install.cmd` из архива. Скрипт разворачивает файлы в `%UserProfile%\hex-argo`, скачивает Docker-образ, запускает контейнер `hex-argo` командой `docker run` без Docker Compose, создаёт ярлыки «Hex Argo» в меню «Пуск», на рабочем столе и в автозагрузке, включает автозапуск Docker Desktop. Он проверяет версию Python и пробует поставить `onnxruntime` и `sounddevice`; если не получается, диктовка работает, а скрипт пишет нужную версию Python. Чтобы удалить предыдущую установку перед новой, запустите `uninstall.cmd` из корня архива; `uninstall.cmd /y` работает без подтверждения и оставляет Docker-образ для быстрой переустановки. При повторном запуске скрипт сравнивает установленную версию с версией архива, обновляет файлы приложения, модели, Python/onnxruntime/sounddevice, Docker-образ и контейнер, а при актуальном образе оставляет контейнер как есть. При каждой установке он проверяет звуковые устройства, подбирает рабочий драйвер и формат записи, пишет, какой используется — старый WinMM или новый WASAPI, и сохраняет `audio-config.json`; переустановка заново подбирает параметры под текущие устройства. Скачать образ вручную:
   ```powershell
   docker pull ghcr.io/argoagentic/hex-argo:latest
   ```
2. Запустите мост и продиктуйте: через ярлык «Hex Argo» или `%UserProfile%\hex-argo\windows\start-hex-dictation.cmd`. Контейнер и приложение запускаются автоматически после перезагрузки. Удерживайте левый `Alt`, говорите по-русски, отпустите клавишу. Мост вставит текст в активное окно. Значок в трее показывает состояние моста. `Alt+Shift` переключает раскладку как обычно; диктовка для этого сочетания отменяется.
3. Выделите текст в любом окне: в браузере, Блокноте или Word. Нажмите всплывающую кнопку `Исправить`. Проверьте исходный и исправленный текст и нажмите «Применить». Исправленный текст заменит выделение только после подтверждения.

Проверка контейнера вручную:

```powershell
%UserProfile%\hex-argo\windows\check-hex-dictation.cmd --prepare
```

## Описание проекта

### Назначение

Проект даёт локальную диктовку на Windows. Hex работает в Docker-контейнере. Контейнер использует модель GigaAM v4. Python-мост на Windows записывает голос. Мост отправляет звук в контейнер. Контейнер возвращает текст. Мост вставляет текст в активное окно.

Для проверки текста используется локальная модель `ai-forever/sage-fredt5-distilled-95m`. Она исправляет русскую орфографию, пунктуацию и регистр. Модель работает на устройстве и не отправляет текст в интернет. Пользователь подтверждает каждую правку.

### Состав

Папка `docker` содержит файлы контейнера. Dockerfile собирает лёгкий образ из Hex 3.9.1, модели GigaAM v4 и TCP-прокси на C. В контейнере нет Python, curl и лишних пакетов. Контейнер открывает API на `127.0.0.1:47800`.

Папка `windows` содержит мост, проверку текста, всплывающее окно, значок трея и звуки. Мост использует левый `Alt`. Он записывает звук через API микрофона Windows. Он отправляет WAV-файл в контейнер. Он кладёт текст в буфер обмена и вставляет его через `Ctrl+V`. При выделении текста мост читает выделение, проверяет его локальной моделью и показывает кнопку «Исправить». После подтверждения мост заменяет выделение исправленным текстом.

Папки `android` и `ios` пустые. Они зарезервированы для будущих мобильных приложений. Android-приложение пока не опубликовано: сначала нужна подпись.

### Работа

Запустите контейнер через `install.cmd` или командой `docker run` без Docker Compose. Готовый образ скачивается командой `docker pull ghcr.io/argoagentic/hex-argo:latest`. При первом старте контейнер импортирует модель в volume `hex-argo-data`. После первого старта интернет не нужен. Политика перезапуска `unless-stopped` поднимает контейнер после перезагрузки.

Запустите мост через `start-hex-dictation.cmd`. Скрипт запускает мост без окна консоли. Мост показывает значок в трее.

Удерживайте левый `Alt`. Говорите по-русски. Отпустите клавишу. Мост вставит текст в активное окно.

Выделите текст в любом окне и нажмите «Исправить». Дождитесь окна подтверждения. Нажмите «Применить» или «Отмена».

### Ограничения

Контейнер использует CPU для распознавания. Контейнер Docker не имеет прямого доступа к микрофону Windows. Поэтому мост записывает звук на Windows.

Мост сначала пробует старый WinMM (`waveIn`). Если драйвер возвращает ошибку (например, Realtek/Intel SST — код 11), мост переключается на современный WASAPI через `sounddevice` и приводит запись к 16 кГц моно. Ключ `--backend auto|winmm|wasapi|browser` выбирает способ записи, а `windows\check-microphone.cmd` показывает, какой путь сработал: WinMM или WASAPI. Установщик сам проверяет микрофон и сообщает, используется старый или новый драйвер.

Если корпоративная политика разрешает микрофон только браузеру и DION, установщик сохраняет браузерный backend. Нажмите в трее «Микрофон в браузере» или откройте `http://127.0.0.1:47801/` в Edge/Chrome, разрешите микрофон один раз и оставьте вкладку открытой (можно свернуть). Страница шлёт PCM только на `127.0.0.1`, мост приводит его к 16 кГц моно и отправляет в контейнер. Если запущен DION, полностью закройте его: он может занимать микрофон монопольно.

Windows не позволяет добавить свой пункт в контекстное меню чужих программ. Поэтому мост показывает отдельную всплывающую кнопку после выделения мышью. Некоторые программы не отдают выделенный текст через буфер обмена: в них кнопка не появится.

Если на компьютере запущен корпоративный DION, он может занимать микрофон Realtek монопольно: при включённом DION WASAPI возвращает `Invalid device`. Полностью закройте DION перед использованием Hex Argo и при необходимости повторите `install.cmd`.

Модель проверки текста небольшая. Она исправляет типичные ошибки орфографии, пунктуации и регистра, но не заменяет редактора. Пользователь сам подтверждает каждую правку.

## Лицензия модели

Модель `ai-forever/sage-fredt5-distilled-95m` распространяется по лицензии MIT (SberDevices / ai-forever). ONNX-версия модели в архиве получена из открытых весов и сжата до int8.
