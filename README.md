# NKgram

**NKgram** — независимый Android-клиент Telegram на базе официального открытого кода [Telegram Android](https://github.com/DrKLO/Telegram) (DrKLO). Это не официальный клиент Telegram: у него свой пакет, своя подпись и собственные доработки.

Проект создаётся с помощью нейросетей — и мы этого не скрываем.

## Что нового в 14.1.0

- **Fluent** — третий дизайн в духе Windows 11: акрил, тонкие рамки, квадратные формы 4 dp в карточках, профилях, настройках, списке чатов и сообщениях. Выбирается в «Вид приложения» рядом с «Классикой» и «Material 3».
- **Пилюли Material 3 переделаны** — без стекла и преломления: плотные тональные капсулы; Liquid Glass остался отдельной темой.
- **Python-плагины и магазин** — движок на Chaquopy, установка из каталога в один тап, кнопка «Запустить» после установки. Свои плагины можно загрузить на `bynkzq.ru/ota/plugins`, промпт для нейросетей — в магазине.
- **Profile Info** — плагин показывает в профиле ID, имя, username, телефон, Premium и общие чаты (данные, которые знает приложение).
- **Квадратные сообщения** — в Fluent пузыри и элементы сообщений используют радиус 4 dp.
- **Обновления** — новая версия доступна на GitHub и в NKstore.

## Возможности

- пакет `org.nkgram.messenger`, собственная подпись и OTA-обновления;
- три дизайна: «Классика», Material 3 и Fluent (акрил, квадратные формы), стекло, свечение, светлячки на фоне чатов;
- темы, шрифты, формы аватаров и пузырей, Wrapped (итоги года);
- сохранение удалённых сообщений в отдельный архив;
- Python-плагины и магазин плагинов (Chaquopy), огоньки (streak), краш-репортёр, админ-панель OTA;
- сборка: `gradlew :TMessagesProj_App:assembleAfatRelease`.

## Сборка

Требования:

- Android Studio с установленным Android SDK (compileSdk 36, build-tools 36.0.0) и NDK 27.2.12479018;
- JDK 17+ (подходит JBR из Android Studio);
- Python 3.11 (для Chaquopy; путь можно задать переменной `NKGRAM_BUILD_PYTHON`, по умолчанию `python`);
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

## Контрибьюторы

- **NKZQ** ([vovonikivk-boop](https://github.com/vovonikivk-boop)) — автор проекта, идея, дизайн и релизы.
- **DeepSeek** ([deepseek-ai](https://github.com/deepseek-ai)) — AI-ассистент: код, архитектура, дизайн, плагины, релизы и документация.

Мод создан с помощью нейросетей — мы этого не скрываем.

## Лицензия и благодарности

- Основа — официальный исходный код [Telegram Android](https://github.com/DrKLO/Telegram) (GPLv2, см. `LICENSE`).
- Используются сторонние библиотеки и подмодули (FFmpeg, WebRTC, media3 и др.) на условиях их собственных лицензий.
- Telegram — торговая марка Telegram FZ-LLC; NKgram не связан с Telegram.

NKgram — неофициальный клиент. Не используйте логотипы и название Telegram способом, вводящим пользователей в заблуждение.
