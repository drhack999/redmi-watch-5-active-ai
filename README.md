# Redmi Watch 5 Active - AI Companion (`Watch AI`)

![Kotlin](https://img.shields.io/badge/Kotlin-2.1.0-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack_Compose-OLED_UI-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Android](https://img.shields.io/badge/Android-8.0--15_(HyperOS_2)-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![Protocol](https://img.shields.io/badge/Xiaomi-SPP_V2_%2F_Protobuf-00D1FF?style=for-the-badge&logo=bluetooth&logoColor=white)
![Device](https://img.shields.io/badge/Redmi_Watch_5_Active-fw_2.2.111-111116?style=for-the-badge)

Открытый Android-клиент (Kotlin + Jetpack Compose) с тёмным OLED-интерфейсом, десктопным ресивером для презентаций и кастомным пиксельным циферблатом для **Redmi Watch 5 Active** (`lchz.watch.n65agl`) поверх зашифрованного протокола **Xiaomi SPP V2** без зависимости от проприетарного Mi Fitness.

## Скачать готовые файлы

Готовые сборки и бинарник циферблата лежат в разделе GitHub [**Releases (`v1.0.1`)**](https://github.com/drhack999/redmi-watch-5-active-ai/releases/tag/v1.0.1):

- **Android 8.0 - 15 (APK):** [`WatchAI-v1.0.1.apk`](https://github.com/drhack999/redmi-watch-5-active-ai/releases/download/v1.0.1/WatchAI-v1.0.1.apk)
- **Кастомный циферблат 320x385:** [`NothingRus_V2.bin`](https://github.com/drhack999/redmi-watch-5-active-ai/releases/download/v1.0.1/NothingRus_V2.bin) (также лежит в [watchface/NothingRus_V2.bin](watchface/NothingRus_V2.bin) и уже вшит в APK во вкладке «Циферб.»)

---

## Скриншоты и циферблат

| Ассистент (Alexa + Пульт) | Конструктор кнопок | Циферблаты + Погода |
| :---: | :---: | :---: |
| <img src="docs/screenshots/01_assistant.png" width="240" alt="Вкладка Ассистент" /> | <img src="docs/screenshots/02_buttons.png" width="240" alt="Вкладка Кнопки" /> | <img src="docs/screenshots/03_watchfaces.png" width="240" alt="Вкладка Циферблаты" /> |

| Настройки и HyperOS | Live Bluetooth Log (`WF`) | Циферблат `NothingRus V2` |
| :---: | :---: | :---: |
| <img src="docs/screenshots/04_settings.png" width="240" alt="Вкладка Настройки" /> | <img src="docs/screenshots/05_logs.png" width="240" alt="Журнал пакетов" /> | <img src="docs/screenshots/watchface_nothing_v2.png" width="240" alt="NothingRus V2 320x385" /> |

---

## Возможности

- **Русскоязычная нейросеть прямо во вкладке Amazon Alexa:**
  - Перехват живого голосового потока по `Channel 3` (Opus Wideband 16 kHz mono CBR), потоковый расчёт RMS / VAD через Android `MediaCodec`, упаковка в WAV и Ogg/Opus.
  - Вывод текстового ответа прямо в штатный UI экрана Alexa на часах (`Command.type = 19, subtype = 0, resultType = 262`) плюс опциональный дубль уведомлением (`type = 7`) или озвучка в Bluetooth-динамик через Android TTS.
  - Поддержка провайдеров **Groq** (`whisper-large-v3-turbo` + `llama-3.3-70b`), **Google Gemini** (единый мультимодальный аудио-запрос), **OpenAI**, **OpenRouter** и любого OpenAI-compatible URL.
- **Штатная музыка без конфликтов + 3 профиля экрана «Музыка» (`type = 18`):**
  - **`Музыка`**: экран «Музыка» управляет реальным плеером телефона (`MediaSessionManager` / `AudioManager`), названия треков синхронизируются на часы.
  - **`Пульт` (Конструктор кнопок)**: перебинд кнопок `Prev`, `Play/Pause`, `Next`, `Vol+`, `Vol-`, а также глобальных кнопок `Найти телефон (2,17)` и `Камера (HID / 2,8)` на 20+ действий (ИИ-голос, перемотка, фонарик, фото, скриншот, диктофон, таймер 5-25 мин, переключение звука, сообщение в Telegram, HTTP Webhook, запуск приложений, команды ПК).
  - **`Слайды` (ПК-кликер)**: управление PowerPoint, Google Slides, PDF и браузером с экрана часов через HTTP-сервер [pc-presenter/presenter.py](pc-presenter/presenter.py) на Windows. Быстрое переключение режимов доступно также из шторки уведомлений и тайла Быстрых настроек.
- **Прямая установка циферблатов + погода Open-Meteo:**
  - Встроенный установщик `.bin` / `.face` напрямую через SPP V2 (`4,4` -> `22,0` -> `Channel 2` Mass Upload -> `4,5` -> `4,1`) с отображением списка тем на часах, переключением и удалением.
  - Автоматическая синхронизация погоды с **Open-Meteo** по названию города на экран часов и циферблат (`Command.type = 10`).
- **Минималистичный циферблат `NothingRus V2` (320x385, стабильная ревизия `ID 167210066`):**
  - 24-часовое крупное время без AM/PM, русские дни недели в круге (`ПН`..`ВС`), батарея %, шаги, дистанция в `КМ`, калории, текущая температура и пиксельные иконки погоды (`0..35` под все коды Xiaomi).
  - Исправлен краш рендера прошивки: все числовые виджеты (`Shape=32`) используют изолированные таблицы спрайтов с чётной шириной глифа (`20x27` / `14x20`) и точным расчётом ширины. Генератор и компиляция лежат в [watchface/generate_watchface.py](watchface/generate_watchface.py).
- **Бронебойный фоновый сервис под HyperOS / Android 15:**
  - Foreground-сервис (`connectedDevice`), Keep-Alive пинг раз в 45 с (`GetBattery 2,1`), реакция на пробуждение/BT/экран, экспоненциальный backoff-реконнект и Quick Settings Tile.

---

## Протокол Redmi Watch 5 Active (SPP V2 + Protobuf)

Подробная расшифровка кадров собрана в [PROTOCOL_NOTES.md](PROTOCOL_NOTES.md), здесь главное:

- **Транспорт**: Bluetooth Classic RFCOMM (`00001101-0000-1000-8000-00805f9b34fb`, сервис `BTS2 SPPA`), старт с V1 version probe и переход на SPP V2 (`0xA5 0xA5`, CRC-16/ARC).
- **Шифрование**: открытая авторизация `Command(1, 26)` и `Command(1, 27)` -> вывод ключей HKDF-SHA256 (`info = "miwear-auth"`), затем `AES-128-CTR` (`op = 2`) на каналах `1` (Protobuf) и `3` (Voice/Alexa).
- **Голос (`Channel 3`)**: `00 01 00 01 00` (старт записи) -> пакеты `00 02 <len>` по 5 фреймов Opus 80 байт -> `00 03` (стоп) / `00 04` (отмена). Ответ нейросети возвращается на часы через `Command(19, 0)` с `resultType = 262`.
- **Установка циферблата (`4,4` и `22,0`)**:
  - На прошивке `2.2.111` запрос `4,4` обязан передавать `version_code = 65536` в `prepare_info(6)` (`field 3`), а статус готовности часы возвращают во вложенном сообщении **`Watchface.9`**: `{1: id, 2: status(0), 4: expectedSliceLength(4096)}`.
  - После ответа `0` отправляется `MassRequest(22, 0, type = 16, md5, size)` -> пакеты передаются в открытом виде (`op = 1`) по **`Channel 2`** с 22-байтным Mass-заголовком и CRC32 в конце -> финал `(4, 5)` и активация `(4, 1)`.

---

## Быстрый старт для владельцев Redmi Watch 5 Active

1. **Узнайте 16-байтный Auth Key (32 hex-символа) часов:**
   - Либо выгрузите ключ привязки через утилиту [PiotrMachowski/Xiaomi-cloud-tokens-extractor](https://github.com/PiotrMachowski/Xiaomi-cloud-tokens-extractor) / бэкап Mi Fitness,
   - Либо снимите `btsnoop_hci.log` с телефона при подключении в Mi Fitness и расшифруйте трафик через [scripts/decrypt_btsnoop.py](scripts/decrypt_btsnoop.py).
2. **Получите бесплатный API-ключ нейросети:**
   - **Groq** (`console.groq.com`): Whisper v3 Turbo (распознавание речи) + Llama 3.3 70B (ответы), работает очень быстро.
   - **Google Gemini** (`aistudio.google.com`): отправляет аудио напрямую в модель одним мультимодальным запросом.
3. **Настройте приложение и защиту HyperOS / Android 15:**
   - Установите APK, выдайте разрешения `Bluetooth (Устройства поблизости)`, `Уведомления`, при необходимости `Микрофон`, `Спец. возможности` (для HID-кнопки камеры/скриншотов) и доступ к уведомлениям (для трансляции треков).
   - Во вкладке **Настройки** выберите часы из сопряжённых (или вставьте MAC и 32-hex Auth Key), вставьте API Key, задайте город погоды и нажмите **Найти** -> **Применить и переподключить SPP**.
   - Чтобы HyperOS не убивал фоновый сервис: поставьте **Контроль активности: Нет ограничений**, **Автозапуск**, закрепите приложение замком в Недавних. Если на телефоне остался Mi Fitness, отключите в его разрешениях только **Устройства поблизости** (сами часы не отвязывайте), чтобы два клиента не дрались за RFCOMM-сокет.
4. *(Опционально)* **Для кликера презентаций ПК**:
   - Установите Python-зависимости (`pip install pillow qrcode pywin32`) и запустите [pc-presenter/run_presenter.bat](pc-presenter/run_presenter.bat) на ПК в одной Wi-Fi сети с телефоном, затем укажите IP ПК в Настройках.

---

## Структура проекта ("что где лежит")

```text
redmi-watch-ai/
├── LICENSE                                  # Лицензия MIT
├── PROTOCOL_NOTES.md                        # Подробная спецификация разобранного протокола SPP V2
├── build_and_install.ps1                    # Скрипт сборки, прогона юнит-тестов и установки по ADB
├── docs/screenshots/                        # Скриншоты экранов приложения и превью циферблата
├── scripts/
│   └── decrypt_btsnoop.py                   # CLI-дешифратор btsnoop_hci.log для Xiaomi SPP V2
├── pc-presenter/                            # Windows-сервер для управления слайдами / PDF с часов
│   ├── presenter.py                         # HTTP-сервер, GUI + системный трей, Win32 SendInput и QR
│   ├── presenter_config.json                # Настройки профилей клавиш и порта (8765)
│   └── run_presenter.bat                    # Быстрый запуск ресивера на Windows
├── watchface/                               # Материалы кастомного циферблата NothingRus V2 (320x385)
│   ├── generate_watchface.py                # Генератор пиксельных спрайтов, валидатор и сборка V2
│   ├── NothingRus_V2.fprj                   # XML-проект для EasyFace Gen2
│   ├── NothingRus_V2.bin                    # Готовый стабильный бинарник (ID 167210066)
│   ├── assets/                              # Базовые мини-иконки (шаги, стрелка, огонь)
│   └── previews/                            # Рендеры вариантов и проверки кириллицы
└── android/                                 # Нативное Android-приложение (Kotlin + Jetpack Compose)
    └── app/src/
        ├── test/java/dev/slava/watchai/
        │   └── XiaomiProtocolTest.kt        # Юнит-тесты SPP V2, HKDF, AES-CTR/CCM, Opus, Mass, Weather
        └── main/
            ├── AndroidManifest.xml          # Разрешения BT/FGS/MediaListener/Accessibility/Tile
            ├── assets/watchfaces/           # Встроенный NothingRus_V2.bin и preview_v2.png
            └── java/dev/slava/watchai/
                ├── MainActivity.kt          # Корневой экран с 5 вкладками и запросом прав
                ├── WatchAiApp.kt            # Инициализация AppStore и уведомлений
                ├── data/                    # AppStore, AppSettings, ButtonModels, WatchRuntimeState
                ├── protocol/                # XiaomiSppCodec, XiaomiCrypto, ProtoWire, XiaomiMessages, WatchfacePackageParser
                ├── service/                 # WatchAssistantService, AutoConnectReceiver, Tile, MediaListener, Accessibility HID
                ├── audio/                   # OpusOggCodec, WatchHfpRecorder, WatchTtsSpeaker, WatchAudioStorage
                ├── ai/AiPipeline.kt         # Клиент Groq / Gemini / OpenAI / OpenRouter + VAD audio pipeline
                ├── actions/WatchActionExecutor.kt # Исполнитель макросов кнопок (Telegram, Webhook, свет, фото, слайды)
                ├── presenter/PcPresenterClient.kt # HTTP-клиент для pc-presenter
                ├── weather/WeatherSyncClient.kt   # Open-Meteo геокодинг и погода
                └── ui/                      # AssistantTab, ButtonsTab, WatchfacesTab, SettingsTab, DebugTab, HistoryTab, Theme
```

---

## Сборка из исходников

Требуется JDK 17/21 и Android SDK (API 35).

```powershell
cd android
.\gradlew.bat testDebugUnitTest assembleDebug
```

Или на Windows через PowerShell:

```powershell
powershell -ExecutionPolicy Bypass -File .\build_and_install.ps1
```

---

## Благодарности и справочные проекты

- [Freeyourgadget/Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) - базовая документация и открытые `.proto`-описания Xiaomi SPP V2, HKDF и Mass Upload.
- [adomerle/xiaomi_protobuf_extractor](https://github.com/adomerle/xiaomi_protobuf_extractor) - схема сообщений Protobuf для носимых устройств Xiaomi.
- [m0tral/EasyFace](https://github.com/m0tral/EasyFace) - компилятор циферблатов Gen2 (`EasyFace Gen2`) для Redmi Watch 5 Active.
- [AstralSightDev/AstroBox-NG](https://github.com/AstralSightDev/AstroBox-NG) - референсные поля `prepare_info` для новых HyperOS/Vela прошивок.
