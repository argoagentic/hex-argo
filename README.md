# Hex ArgoA: GigaAM v4 dictation and Russian text fix for Windows and Android

This is a fork of the [anomalyco/hex](https://github.com/anomalyco/hex/) project.

The fork gives you local speech dictation and local Russian and English text correction on Windows and Android. On Windows, Hex 3.9.1 and the GigaAM v4 model run in a lightweight Docker container; a Python bridge records your voice, inserts the transcript, and shows a popup `Fix spelling` / `Исправить` button when you select text. On Android, the app provides the Hex keyboard with `✨` text correction for selected text (Russian on the Russian keyboard, English on the English one), GigaAM v4 model choice for Russian dictation, clipboard history and an offline text editor. Corrected and translated text avoids introduced AI-writing tics such as em dashes and stock phrases.

## Requirements

- Windows 10 or 11.
- Docker Desktop with Linux containers. Docker Compose is not required.
- Python 3.10–3.14 x64 for local text correction. Python 3.15 and 32-bit Python are not supported by `onnxruntime` yet. The installer checks the Python version, tries to install Python 3.14.6 x64 and `onnxruntime`, and shows what to install if it cannot.

## Quick start for Windows (3 steps)

1. Download `hex-argo-windows.zip` from [Releases](https://github.com/argoagentic/hex-argo/releases/latest) and run `install.cmd` inside the archive. The script deploys files to `%UserProfile%\hex-argo`, pulls the Docker image, starts the `hex-argo` container with `docker run` (no Docker Compose), creates `Hex ArgoA` shortcuts in the Start menu, Desktop and Startup, and enables Docker Desktop autostart. It checks the Python version and tries to install `onnxruntime` and `sounddevice`; if that fails, dictation still works and the script shows the required Python version. To remove the previous installation before installing again, run `uninstall.cmd` from the archive root; `uninstall.cmd /y` runs without confirmation and keeps the Docker image for faster reinstall. On repeat runs it compares the installed and archive versions, updates app files, model files, Python/onnxruntime/sounddevice, the Docker image and the container, and keeps the container when its image is already up to date. During every install it probes audio devices, picks the working backend and format, reports whether old WinMM or new WASAPI is used, and writes `audio-config.json`; reinstall repeats the probe for the current devices. You can also pull the image manually:
   ```powershell
   docker pull ghcr.io/argoagentic/hex-argo:latest
   ```
2. Start the bridge and dictate: use the `Hex ArgoA` shortcut or run `%UserProfile%\hex-argo\windows\start-hex-dictation.cmd`. The container and the app start automatically after reboot. Hold the left `Alt` key, speak in Russian, and release the key. The bridge inserts the text into the active window. A tray icon shows the bridge status. `Alt+Shift` switches the keyboard layout as usual; dictation is cancelled for that chord.
3. Select text in any window, for example in a browser, Notepad, or Word. Click the popup `Fix spelling` / `Исправить` button. Check the original and corrected text, then click `Apply` / `Применить`. The corrected text replaces the selection only after confirmation.

You can also check the container manually:

```powershell
%UserProfile%\hex-argo\windows\check-hex-dictation.cmd --prepare
```

## Quick start for Android

1. Download `hex-argo-android-0.2.23.apk` from [Releases](https://github.com/argoagentic/hex-argo/releases/latest) and open it on the phone (Android 12 or later, arm64). Allow installation from this source when Android asks.
2. Open Hex and enable the Hex keyboard in Android input settings; switch to it with the globe key. Open Settings → Keyboard → Download spelling model and choose the Russian model (about 135 MB) or the English model (about 91 MB); each is downloaded once and works offline. `✨` picks the model by the keyboard language and offers the matching download if it is missing.
3. On the first launch Hex ArgoA picks and downloads the GigaAM v4 model for Russian dictation from the phone's RAM: 8 GB and more Full F16, 6 GB Balanced Q8_0, 4 GB Compact Q6_K, 2 GB Light Q4_K_M. You can change it in Settings → Dictation → GigaAM v4. After an app update, if the chosen model differs from the recommended one, the app asks Yes or No: Yes downloads and activates the recommended model and deletes the other GigaAM models; No keeps the current model and asks again on the next update.
4. Fix text:
   - select text in an input field, tap `✨` in the keyboard strip, check the corrected text and tap `Insert text` / «Вставить текст»;
   - tap `📋` in the strip: with one kept text it inserts immediately, otherwise it opens the last copied texts (10 by default; Settings → Keyboard → Clipboard history depth changes the count) and a tap inserts one at the cursor;
   - the left hexagon opens a sliding tools drawer with `✨` text check, clipboard history, the `Donuts` button (opens `https://boosty.to/argoagentic`) and the `...` menu; the right button is the microphone for dictation; a cursor move in text or a selection opens the hexagon tools drawer; the keyboard hint reads `Tap the hexagon or microphone` / «Нажми гексагон или микрофон»; the in-app mark shows the sailboat in a hexagon; from 25 December to 8 January the keyboard strip has a New Year garland and one short snowfall per day, and the `...` menu has Message instead of the New Year card; the keyboard shows a clickable message from the latest release's message.json on the first and every tenth keyboard launch of the day and on the `...` Message page; typing or opening a menu hides it, and clicks go through the counted argoagentic.com/m/ link; suggestions use the current field's previous words and 30-day word pairs; frequent words are highlighted in the suggestion strip and in the field while the current word is typed; the microphone shows Speak (Говорите) in the strip while recording and closes an open menu; typing, Delete and a swipe close the hexagon drawer, while a cursor move or selection opens it; clipboard history with more than one text has a Back button; the `...` menu Statistics screen shows manual and voice typing counts, average typing speed, approximate time saved and the cached current release download count, and can reset them; for up to 30 days Hex ArgoA keeps local words and word pairs to rank suggestions, highlight frequent words and pick contextual messages, excluded in password and no-learning fields;
   - open Settings → Text check to paste or type text, fix it and copy the result;
   - share text to Hex ArgoA through Android's share sheet, or choose `Fix spelling` in the text selection menu of apps that support Android's text actions.

## Что умеет

- Локальная диктовка по удержанию левого `Alt`: Hex 3.9.1 и GigaAM v4 Q8_0 в Docker-контейнере, захват микрофона и вставка текста в Windows-мосте.
- Проверка русской орфографии, пунктуации и регистра выделенного текста: локальная модель `ai-forever/sage-fredt5-distilled-95m` в формате ONNX int8, без интернета во время проверки. Исправление применяется только после подтверждения.
- Всплывающая кнопка `Исправить` после выделения текста мышью в любом окне Windows. Если окно не отдаёт выделенный текст, пункт остаётся недоступен для этого окна.
- Лёгкий Docker-образ: только Hex, модель, минимальные runtime-библиотеки и TCP-прокси на C. Python, curl и CA-сертификаты из контейнера убраны.
- Звуки старта и остановки записи, значок в трее, меню «Открыть лог» и «Выход».
- Android-приложение: клавиатура Hex с кнопкой `✨` «Исправить» для выделенного текста, кнопка `📋` с историей последних копий, редактор «Проверка текста», приём текста через «Поделиться» и пункт «Исправить» в меню выделения там, где его поддерживает приложение. Модель `sage-fredt5` ONNX int8 скачивается в приложение один раз (около 135 МБ) и работает без интернета.
- Подписанный APK публикуется в Releases; исходники Android лежат в `android/`.

## Project structure

- `docker/`: `Dockerfile`, `docker-compose.yml`, `entrypoint.sh`, `proxy.c`, `.dockerignore`.
- `windows/`: `hex_hotkey.py`, `text_correct.py`, `text_fix_ui.py`, `start-hex-dictation.cmd`, `check-hex-dictation.cmd`, `ensure-container.cmd`, `hex.ico`, `sounds/`.
- `android/`: Android app source (Hex keyboard, local text correction, clipboard history, Android Gradle project).
- `resources/audio/sounds/`, `tests/fixtures/hex-words/`, `ios/HEXShared/FullKeyboard/Emoji/emoji-index-en.txt`: fixtures the Android build and unit tests read.
- `.github/workflows/publish-image.yml`: builds and publishes `ghcr.io/argoagentic/hex-argo:latest`.

The Docker image downloads the upstream Hex 3.9.1 Linux binary (MIT) from GitHub releases at build time. Android builds fetch whisper.cpp from ggml-org and transcribe.cpp (MIT, upstream anomalyco/transcribe.cpp) from this project's mirrored release deps-transcribe-cpp-e5570b1.

## Docker details

The Docker container is named `hex-argo`, uses volume `hex-argo-data`, and exposes the API on `127.0.0.1:47800`. The first start imports GigaAM v4 into the volume. After that the container works without the Internet. The container has restart policy `unless-stopped`, so Docker Desktop starts it again after reboot.

The Windows bridge uses `onnxruntime` only for text correction and `sounddevice` (PortAudio WASAPI) as the modern audio capture fallback. Dictation first tries WinMM (`waveIn`). If the driver rejects it, for example Realtek/Intel SST returns error 11, the bridge automatically switches to WASAPI and converts the recording to 16 kHz mono. Use `--backend auto|winmm|wasapi|browser` to choose the backend and `windows\check-microphone.cmd` to see whether the old WinMM or new WASAPI path is used. If corporate policy permits microphone capture only for the browser (and DION), the installer saves the browser backend: choose «Микрофон в браузере» in the tray menu or open `http://127.0.0.1:47801/` in Edge/Chrome, allow the microphone once and keep the tab open (it can be minimized). Audio goes only to `127.0.0.1`. If DION is running, exit it completely: it may hold the microphone exclusively. The local model is `ai-forever/sage-fredt5-distilled-95m` (MIT, 95M parameters, ONNX int8, about 135 MB compressed). The archive contains the model in `%UserProfile%\hex-argo\model`.

## Android

The Android app is built from the `android/` Gradle project (Kotlin, Jetpack Compose, minSdk 31, arm64-v8a). Its launcher label is `Hex ArgoA` and its applicationId is `com.argoagentic.hex`, so it can be installed alongside the official Hex app. Release packaging needs a local upload keystore at `~/.config/hex-android/keystore.properties` or `HEX_ANDROID_KEYSTORE_PROPERTIES`; the key and passwords are kept outside the repository. The release APK is attached to Releases together with `text-model-ru-int8.zip` and `text-model-en-int8.zip`, which the app downloads on request from the latest release URL. Settings → Dictation → GigaAM v4 stores the selected quantization and downloads it from the pinned `handy-computer/gigaam-v4-e2e-rnnt-gguf` revision; the first launch selects the model by RAM, and an update asks Yes or No when the chosen model differs from the recommended one. Keyboard counters and durations are local only; words and word pairs are kept locally for 30 days for suggestions and contextual messages, never field names, clipboard content or transcripts; the GitHub download count is cached for one day. Message links go through a Cloudflare Worker at argoagentic.com/m/<id> that counts clicks only. Settings → Send feedback opens the project's GitHub Issues in the browser; the app does not upload feedback.

Clipboard history is stored only on the phone in the app's no-backup folder. It skips clips marked sensitive, Hex's own copies, copies made in password or no-learning fields, and keeps unpinned texts for one hour (up to the configured depth, 10 by default).

iOS is not built; only the emoji index fixture needed by Android unit tests is kept under `ios/`.

## Upstream

Original project: [anomalyco/hex](https://github.com/anomalyco/hex/).

---

# Hex ArgoA: GigaAM v4 для Windows и Android

Это форк проекта [anomalyco/hex](https://github.com/anomalyco/hex/).

Форк даёт локальную диктовку и локальную проверку русского текста на Windows и Android. На Windows Hex 3.9.1 и модель GigaAM v4 работают в лёгком Docker-контейнере, Python-мост записывает голос, вставляет текст и показывает всплывающую кнопку `Исправить` при выделении текста. На Android приложение добавляет клавиатуру Hex с кнопкой `✨` «Исправить» для выделенного текста, историей буфера обмена и офлайн-редактором «Проверка текста».

## Требования

- Windows 10 или 11.
- Docker Desktop с Linux-контейнерами. Docker Compose не нужен.
- Python 3.10–3.14 x64 для локальной проверки текста и WASAPI-захвата. Python 3.15 и 32-битный Python пока не поддерживаются пакетом `onnxruntime`. Установщик проверяет версию Python, пробует установить Python 3.14.6 x64, `onnxruntime` и `sounddevice`, а при неудаче пишет, какую версию нужно поставить.

## Быстрый старт для Windows (3 шага)

1. Скачайте `hex-argo-windows.zip` в разделе [Releases](https://github.com/argoagentic/hex-argo/releases/latest) и запустите `install.cmd` из архива. Скрипт разворачивает файлы в `%UserProfile%\hex-argo`, скачивает Docker-образ, запускает контейнер `hex-argo` командой `docker run` без Docker Compose, создаёт ярлыки «Hex ArgoA» в меню «Пуск», на рабочем столе и в автозагрузке, включает автозапуск Docker Desktop. Он проверяет версию Python и пробует поставить `onnxruntime` и `sounddevice`; если не получается, диктовка работает, а скрипт пишет нужную версию Python. Чтобы удалить предыдущую установку перед новой, запустите `uninstall.cmd` из корня архива; `uninstall.cmd /y` работает без подтверждения и оставляет Docker-образ для быстрой переустановки. При повторном запуске скрипт сравнивает установленную версию с версией архива, обновляет файлы приложения, модели, Python/onnxruntime/sounddevice, Docker-образ и контейнер, а при актуальном образе оставляет контейнер как есть. При каждой установке он проверяет звуковые устройства, подбирает рабочий драйвер и формат записи, пишет, какой используется — старый WinMM или новый WASAPI, и сохраняет `audio-config.json`; переустановка заново подбирает параметры под текущие устройства. Скачать образ вручную:
   ```powershell
   docker pull ghcr.io/argoagentic/hex-argo:latest
   ```
2. Запустите мост и продиктуйте: через ярлык «Hex ArgoA» или `%UserProfile%\hex-argo\windows\start-hex-dictation.cmd`. Контейнер и приложение запускаются автоматически после перезагрузки. Удерживайте левый `Alt`, говорите по-русски, отпустите клавишу. Мост вставит текст в активное окно. Значок в трее показывает состояние моста. `Alt+Shift` переключает раскладку как обычно; диктовка для этого сочетания отменяется.
3. Выделите текст в любом окне: в браузере, Блокноте или Word. Нажмите всплывающую кнопку `Исправить`. Проверьте исходный и исправленный текст и нажмите «Применить». Исправленный текст заменит выделение только после подтверждения.

Проверка контейнера вручную:

```powershell
%UserProfile%\hex-argo\windows\check-hex-dictation.cmd --prepare
```

## Быстрый старт для Android

1. Скачайте `hex-argo-android-0.2.23.apk` в разделе [Releases](https://github.com/argoagentic/hex-argo/releases/latest) и откройте на телефоне (Android 12 или новее, arm64). Разрешите установку из этого источника, когда Android спросит.
2. Откройте Hex, включите клавиатуру Hex в настройках ввода Android и выберите её кнопкой глобуса. Откройте «Настройки → Клавиатура → Загрузить модель для проверки орфографии» и выберите русскую модель (около 135 МБ) или английскую (около 91 МБ); каждая скачивается один раз и работает без интернета. Кнопка `✨` выбирает модель по языку клавиатуры и предлагает скачать нужную, если её нет.
3. При первом запуске Hex ArgoA сам выбирает и скачивает модель GigaAM v4 для русской диктовки по памяти телефона: 8 ГБ и больше — полная F16, 6 ГБ — сбалансированная Q8_0, 4 ГБ — компактная Q6_K, 2 ГБ — лёгкая Q4_K_M. Модель можно сменить в «Настройки → Диктовка → GigaAM v4». После обновления приложения, если выбранная модель отличается от рекомендуемой, приложение спрашивает «Да» или «Нет»: «Да» скачивает и включает рекомендуемую модель и удаляет остальные модели GigaAM; «Нет» оставляет текущую модель и повторяет вопрос при следующем обновлении.
4. Исправление текста:
   - выделите текст в поле ввода, нажмите `✨` в полосе клавиатуры, проверьте исправление и нажмите «Вставить текст»;
   - нажмите `📋` в полосе клавиатуры: если в истории один текст, он вставится сразу; иначе откроются последние скопированные тексты (по умолчанию 10; «Настройки → Клавиатура → Глубина истории буфера» меняет число), и нажатие на нужный вставит его в позицию курсора;
   - гексагон слева открывает выезжающую вправо панель: `✨` проверка текста, история буфера, кнопка `Donuts` (открывает `https://boosty.to/argoagentic`) и меню `...`; справа — микрофон для диктовки; перемещение курсора в тексте или выделение текста открывает меню гексагона; подсказка над клавиатурой — «Нажми гексагон или микрофон», значок в приложении — парусник в гексагоне; с 25 декабря по 8 января на полосе клавиатуры появляется новогодняя гирлянда и один короткий снегопад в день, а в меню `...` пункт «Сообщение» заменил «Открытку»; клавиатура показывает кликабельное сообщение из message.json последнего релиза GitHub при первом и каждом 10-м запуске за день и на странице «Сообщение» в меню; ввод и открытие меню убирают сообщение, переход идёт через счётчик argoagentic.com/m/; подсказки учитывают предыдущие слова поля и пары слов за 30 дней; частые слова подсвечиваются в полосе подсказок и в поле при наборе; во время записи в полосе слева показывается «Говорите», нажатие на микрофон закрывает открытое меню; набор, удаление и свайп закрывают меню гексагона, а перемещение курсора или выделение открывают его; в истории буфера при нескольких текстах есть кнопка «Назад»; экран «Статистика» в меню `...` показывает ручной и голосовой ввод, среднюю скорость набора, примерную экономию времени и кэшированное число скачиваний текущего релиза, а также сбрасывает статистику и слова; до 30 дней слова и пары слов хранятся только на телефоне для подсказок, подсветки и контекстных сообщений, без парольных полей и полей с запретом обучения;
   - откройте «Настройки → Проверка текста», чтобы вставить или ввести текст, исправить его и скопировать результат;
   - отправьте текст в Hex ArgoA через «Поделиться» или выберите «Исправить» в меню выделения в приложениях, которые поддерживают системные действия с текстом.

## Описание проекта

### Назначение

Проект даёт локальную диктовку на Windows. Hex работает в Docker-контейнере. Контейнер использует модель GigaAM v4. Python-мост на Windows записывает голос. Мост отправляет звук в контейнер. Контейнер возвращает текст. Мост вставляет текст в активное окно.

Для проверки текста используется локальная модель `ai-forever/sage-fredt5-distilled-95m`. Она исправляет русскую орфографию, пунктуацию и регистр. Модель работает на устройстве и не отправляет текст в интернет. Пользователь подтверждает каждую правку.

### Состав

Папка `docker` содержит файлы контейнера. Dockerfile собирает лёгкий образ из Hex 3.9.1, модели GigaAM v4 и TCP-прокси на C. В контейнере нет Python, curl и лишних пакетов. Контейнер открывает API на `127.0.0.1:47800`.

Папка `windows` содержит мост, проверку текста, всплывающее окно, значок трея и звуки. Мост использует левый `Alt`. Он записывает звук через API микрофона Windows. Он отправляет WAV-файл в контейнер. Он кладёт текст в буфер обмена и вставляет его через `Ctrl+V`. При выделении текста мост читает выделение, проверяет его локальной моделью и показывает кнопку «Исправить». После подтверждения мост заменяет выделение исправленным текстом.

Папка `android` содержит исходники Android-приложения: клавиатуру Hex, локальную проверку текста через ONNX Runtime и историю буфера обмена. Название приложения — `Hex ArgoA`, applicationId — `com.argoagentic.hex`, поэтому оно ставится рядом с официальным Hex. Подписанный APK публикуется в Releases. История буфера обмена хранится только на телефоне в no-backup папке приложения, пропускает чувствительные копии, пароли и поля с запретом обучения, а незакреплённые тексты хранятся час (до выбранной глубины, по умолчанию 10). Папка `ios` не собирается; в ней лежит только файл индекса эмодзи для юнит-тестов Android.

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

Если на компьютере запущен корпоративный DION, он может занимать микрофон Realtek монопольно: при включённом DION WASAPI возвращает `Invalid device`. Полностью закройте DION перед использованием Hex ArgoA и при необходимости повторите `install.cmd`.

Модель проверки текста небольшая. Она исправляет типичные ошибки орфографии, пунктуации и регистра, но не заменяет редактора. Пользователь сам подтверждает каждую правку.

## Лицензия модели

Модель `ai-forever/sage-fredt5-distilled-95m` распространяется по лицензии MIT (SberDevices / ai-forever). ONNX-версия модели в архиве получена из открытых весов и сжата до int8.

Английская модель проверки текста — `Unbabel/gec-t5_small` (Apache License 2.0), ONNX int8-конверсия из `TonyRaju/gec-t5-small-coedit-onnx-int8`. Модель скачивается по запросу в приложении; текст не покидает телефон.
