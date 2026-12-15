# NKgram

**NKgram** — независимый Android-клиент Telegram на базе официального открытого кода [Telegram Android](https://github.com/DrKLO/Telegram) (DrKLO). Это не официальный клиент Telegram: у него свой пакет, своя подпись и собственные доработки.

## Что нового в 14.0.0

- **Свой пакет `org.nkgram.messenger`** — NKgram ставится рядом с обычным Telegram, с отдельными данными и настройками.
- **Огоньки (streak)** — серия дней общей переписки с другом: огонёк и число справа от ника в чате, профиле и списке чатов. Красный — серия продлена сегодня, серый — сегодня ещё не писали, жёлтый — у друга нет NKgram.
- **Скоро: плагины** — расширения для тем, эффектов и команд без пересборки приложения.
- **Исходный код на GitHub** — форкайте, собирайте и присылайте пулл-реквесты.

## Возможности

- пакет `org.nkgram.messenger`, собственная подпись и OTA-обновления;
- материал-дизайн M3, стекло, свечение, светлячки на фоне чатов;
- темы, шрифты, формы аватаров и пузырей, Wrapped (итоги года);
- сохранение удалённых сообщений в отдельный архив;
- огоньки (streak), краш-репортёр, админ-панель OTA;
- сборка: `gradlew :TMessagesProj_App:assembleAfatRelease`.

## Сборка

Требования:

- Android Studio с установленным Android SDK (compileSdk 36, build-tools 36.0.0) и NDK 27.2.12479018;
- JDK 17+ (подходит JBR из Android Studio);
- инициализированные git-сабмодули (`git submodule update --init --recursive`);
- файл `local.properties` с `sdk.dir`.

Пример:

```powershell
$env:JAVA_HOME="C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat :TMessagesProj_App:assembleAfatRelease --console=plain --no-parallel
```

Release-подпись настраивается через `keystore.properties` в корне (файл в `.gitignore`):

```properties
storeFile=C:/path/to/your-release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

**Не используйте ключи и пароли из этого репозитория.** Для публичной сборки создайте собственный keystore и своего бота/Firebase-проект.

## Серверная часть

В `SERVERSCRIPTS/` — опциональный Flask-сервер для OTA-обновлений, краш-логов, огоньков (streak) и админки. Пароль админки и ключ подписи манифеста задаются только через переменные окружения (`NKGRAM_OTA_PASSWORD`, `NKGRAM_OTA_SIGN_KEY` и т.д.), в исходниках их по умолчанию нет. Инструкция — в `SERVERSCRIPTS/README.txt`.

## Лицензия и благодарности

- Основа — официальный исходный код [Telegram Android](https://github.com/DrKLO/Telegram) (GPLv2, см. `LICENSE`).
- Используются сторонние библиотеки и подмодули (FFmpeg, WebRTC, media3 и др.) на условиях их собственных лицензий.
- Telegram — торговая марка Telegram FZ-LLC; NKgram не связан с Telegram.

NKgram — неофициальный клиент. Не используйте логотипы и название Telegram способом, вводящим пользователей в заблуждение.
