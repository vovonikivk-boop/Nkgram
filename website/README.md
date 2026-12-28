# NKgram — сайт мода (`/NKgram`)

Статический сайт для https://bynkzq.ru/NKgram. Тёмная тема, glassmorphism и
stop-motion анимации (`animation-timing-function: steps()`). Данные о релизе
подтягиваются из OTA API, при недоступности сервера показывается заглушка.

## Файлы

| Файл | Назначение |
| --- | --- |
| `index.html` | разметка: логотип, заголовок, changelog, кнопка «Скачать APK» |
| `style.css` | тёмная тема, стеклянные карточки (`backdrop-filter: blur(20px)`), неон, `steps()` |
| `script.js` | `fetch` к `/ota/api/v1/update` (fallback `/ota/api/v1/manifest`), рендер версии/changelog/ссылки |
| `logo.png` | логотип (используется и как favicon) |
| `robots.txt` | разрешает индексацию `/NKgram/` |
| `nginx-nkgram.conf` | готовый nginx-сниппет с `location /NKgram/` |
| `deploy_site.sh` | развёртывание на сервере (файлы + nginx + проверки) |
| `deploy_from_windows.ps1` | заливка по scp с ПК и запуск деплоя одной командой |

## API

- `GET https://bynkzq.ru/ota/api/v1/update?device=<id>&vc=0` — как у приложения
  (`vc=0`, чтобы сервер отдал самый свежий релиз), даёт `version_name`,
  `version_code`, `description`, `url`, `size`, `md5`, `created_at`.
- `GET https://bynkzq.ru/ota/api/v1/manifest` — без волн и без привязки к
  устройству; используется как запасной источник.

Сайт открыт по тому же origin, что и API, поэтому CORS не требуется.
Локальное открытие `index.html` через `file://` даёт заглушку — это ожидаемо.

## Деплой

### С Windows (одна команда)

```powershell
.\website\deploy_from_windows.ps1
# или с другим ключом/сервером:
.\website\deploy_from_windows.ps1 -Server bynkzq.ru -User root -Key "$HOME\.ssh\id_ed25519"
```

Скрипт сам создаёт `/var/www/nkgram-site`, копирует туда файлы по `scp` и
запускает `deploy_site.sh`.

### Вручную (только файлы)

```powershell
ssh root@bynkzq.ru "mkdir -p /var/www/nkgram-site"
scp website/index.html website/style.css website/script.js website/logo.png `
    website/robots.txt website/deploy_site.sh website/nginx-nkgram.conf `
    root@bynkzq.ru:/var/www/nkgram-site/
ssh root@bynkzq.ru "bash /var/www/nkgram-site/deploy_site.sh"
```

### На сервере

```bash
sudo bash /var/www/nkgram-site/deploy_site.sh
# параметры (все необязательные):
sudo DOMAIN=bynkzq.ru SITE_DIR=/var/www/nkgram-site bash deploy_site.sh
sudo NO_RELOAD=1 bash deploy_site.sh     # только конфиг, без reload
```

Что делает `deploy_site.sh`:

1. бэкап `/etc/nginx` и текущего сайта в `/root/nkgram-site-backup-*`;
2. создаёт `/var/www/nkgram-site`, права `root:www-data`, каталоги `755`, файлы `644`;
3. пишет `/etc/nginx/snippets/nkgram-site.conf`;
4. вставляет `include` перед `location / { ... }` в OTA-сниппет
   (`/etc/nginx/snippets/nkgram-ota-locations.conf`) — поэтому `/NKgram/`
   выигрывает у catch-all `return 404`, а `/ota/` не затрагивается;
5. `nginx -t`, `systemctl reload nginx`, самопроверка `curl` (сайт + OTA API).

Повторный запуск безопасен: `include` не дублируется, конфиги бэкапятся,
при ошибке `nginx -t` конфигурация откатывается.

## Проверка после деплоя

```bash
curl -sI https://bynkzq.ru/NKgram/ | head -n 1
curl -s  https://bynkzq.ru/ota/api/v1/ping
```
