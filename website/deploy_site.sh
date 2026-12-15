#!/usr/bin/env bash
# =============================================================================
#  NKgram — сайт мода. Развёртывание одной командой (Ubuntu / Debian)
# =============================================================================
#  Что делает скрипт:
#    1. создаёт /var/www/nkgram-site и раскладывает туда файлы сайта;
#    2. выставляет права (root:www-data, каталоги 755, файлы 644);
#    3. пишет nginx-сниппет /etc/nginx/snippets/nkgram-site.conf;
#    4. подключает его (include) в server-блок домена, рядом с /ota/;
#    5. nginx -t, reload и самопроверка через curl.
#
#  Использование:
#      sudo bash deploy_site.sh
#      sudo DOMAIN=bynkzq.ru bash deploy_site.sh
#      sudo SITE_DIR=/var/www/nkgram-site bash deploy_site.sh
#
#  Файлы сайта можно:
#    * залить заранее в /var/www/nkgram-site (scp) и запустить скрипт оттуда;
#    * либо держать рядом со скриптом (в его каталоге) — тогда он их скопирует.
#
#  Повторный запуск безопасен: настройки nginx бэкапятся, include не дублируется.
# =============================================================================

set -Eeuo pipefail

# ----------------------------- параметры ------------------------------------
DOMAIN="${DOMAIN:-bynkzq.ru}"
SITE_DIR="${SITE_DIR:-/var/www/nkgram-site}"
SNIPPET="${SNIPPET:-/etc/nginx/snippets/nkgram-site.conf}"
SITE_URL_PATH="${SITE_URL_PATH:-/NKgram}"
WEB_GROUP="${WEB_GROUP:-www-data}"
NO_RELOAD="${NO_RELOAD:-0}"

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
TS="$(date +%Y%m%d-%H%M%S)"
BACKUP="/root/nkgram-site-backup-${TS}"

# ----------------------------- оформление -----------------------------------
c_ok()   { printf '\033[1;32m%s\033[0m\n' "$*"; }
c_info() { printf '\033[1;36m%s\033[0m\n' "$*"; }
c_warn() { printf '\033[1;33m%s\033[0m\n' "$*"; }
c_err()  { printf '\033[1;31m%s\033[0m\n' "$*" >&2; }
step()   { printf '\n\033[1;35m==> %s\033[0m\n' "$*"; }

on_error() {
    c_err "Ошибка на строке $1."
    c_err "Бэкап (если создан): ${BACKUP}"
    exit 1
}
trap 'on_error $LINENO' ERR

usage() {
    sed -n '2,24p' "$0" | sed 's/^# \{0,1\}//'
    exit 0
}

case "${1:-}" in
    -h|--help) usage ;;
esac

# ----------------------------- проверки -------------------------------------
if [ "$(id -u)" -ne 0 ]; then
    c_err "Запускать нужно от root:  sudo bash $0"
    exit 1
fi

if ! command -v nginx >/dev/null 2>&1; then
    c_err "nginx не установлен. Сначала поднимите OTA-сервер: SERVERSCRIPTS/nkgram-ota-setup.sh"
    exit 1
fi

if [ ! -d "${SITE_DIR}" ] && [ ! -f "${SCRIPT_DIR}/index.html" ]; then
    c_err "Не найдены файлы сайта."
    c_err "Залийте их в ${SITE_DIR} (scp) или положите рядом со скриптом index.html/style.css/script.js/logo.png."
    exit 1
fi

# ----------------------------- 0. бэкап -------------------------------------
step "0/6  Бэкап конфигурации"
mkdir -p "${BACKUP}"
if [ -d /etc/nginx ]; then
    cp -a /etc/nginx "${BACKUP}/nginx"
fi
if [ -d "${SITE_DIR}" ]; then
    cp -a "${SITE_DIR}" "${BACKUP}/site"
fi
c_ok "Бэкап: ${BACKUP}"

# ----------------------------- 1. файлы сайта -------------------------------
step "1/6  Каталог сайта: ${SITE_DIR}"
install -d -o root -g "${WEB_GROUP}" -m 0755 "${SITE_DIR}"

if [ "${SCRIPT_DIR}" != "${SITE_DIR}" ] && [ -f "${SCRIPT_DIR}/index.html" ]; then
    c_info "Копирую файлы из ${SCRIPT_DIR}"
    if command -v rsync >/dev/null 2>&1; then
        rsync -a --delete \
            --exclude '.git' --exclude '*.tmp' \
            "${SCRIPT_DIR}/" "${SITE_DIR}/"
    else
        cp -a "${SCRIPT_DIR}/." "${SITE_DIR}/"
    fi
fi

if [ ! -f "${SITE_DIR}/index.html" ]; then
    c_err "В ${SITE_DIR} нет index.html — деплой остановлен."
    exit 1
fi

# права: читать должен никто-кроме-nginx лишнего не умеет, поэтому 644/755
chown -R root:"${WEB_GROUP}" "${SITE_DIR}"
find "${SITE_DIR}" -type d -exec chmod 0755 {} +
find "${SITE_DIR}" -type f -exec chmod 0644 {} +
# сам деплой-скрипт не обязан быть исполняемым на сервере, но пусть будет
if [ -f "${SITE_DIR}/deploy_site.sh" ]; then
    chmod 0755 "${SITE_DIR}/deploy_site.sh"
fi

c_ok "Файлы на месте ($(find "${SITE_DIR}" -maxdepth 1 -type f | wc -l) шт.)"

# ----------------------------- 2. nginx-сниппет ------------------------------
step "2/6  nginx-сниппет: ${SNIPPET}"
install -d -m 0755 "$(dirname "${SNIPPET}")"

if [ -f "${SCRIPT_DIR}/nginx-nkgram.conf" ]; then
    install -m 0644 -o root -g root "${SCRIPT_DIR}/nginx-nkgram.conf" "${SNIPPET}"
else
    cat > "${SNIPPET}" <<'NGINX_EOF'
location = /NKgram {
    return 301 /NKgram/;
}

location /NKgram/ {
    alias /var/www/nkgram-site/;
    index index.html;
    try_files $uri $uri/ =404;
    charset utf-8;
    autoindex off;
    expires 5m;
}

location = /NKgram/style.css { alias /var/www/nkgram-site/style.css; expires 7d; }
location = /NKgram/script.js { alias /var/www/nkgram-site/script.js; expires 7d; }
location = /NKgram/logo.png  { alias /var/www/nkgram-site/logo.png;  expires 30d; }
NGINX_EOF
fi

# путь сайта в сниппете всегда соответствует SITE_DIR (на случай нестандартного каталога)
if [ "${SITE_DIR}" != "/var/www/nkgram-site" ]; then
    sed -i "s|/var/www/nkgram-site/|${SITE_DIR}/|g" "${SNIPPET}"
fi

c_ok "Сниппет записан"

# ----------------------------- 3. include -----------------------------------
step "3/6  Подключаю /NKgram к server-блоку домена ${DOMAIN}"

# Куда вставлять include: сначала сниппет OTA (он включается в оба server-блока),
# затем конфиг сайта, затем дефолтный сайт.
find_target() {
    local candidate
    for candidate in \
        "/etc/nginx/snippets/nkgram-ota-locations.conf" \
        "/etc/nginx/sites-available/nkgram-ota" \
        "/etc/nginx/conf.d/nkgram-ota.conf" \
        "/etc/nginx/sites-available/default" \
        "/etc/nginx/conf.d/default.conf"
    do
        if [ -f "${candidate}" ] && grep -qE '^[[:space:]]*location[[:space:]]+/[[:space:]]*\{' "${candidate}"; then
            printf '%s' "${candidate}"
            return 0
        fi
    done
    return 1
}

TARGET="$(find_target || true)"
if [ -z "${TARGET}" ]; then
    c_err "Не нашёл server-блок, куда подключить ${SNIPPET}."
    c_err "Добавьте строку вручную в нужный server {} блок:"
    c_err "    include ${SNIPPET};"
    exit 1
fi

c_info "Целевой конфиг: ${TARGET}"

if grep -qF "include ${SNIPPET};" "${TARGET}"; then
    c_ok "include уже присутствует — ничего не меняю"
else
    cp -a "${TARGET}" "${BACKUP}/$(basename "${TARGET}").${TS}"

    awk -v inc="include ${SNIPPET};" '
        !inserted && $0 ~ /^[[:space:]]*location[[:space:]]+\/[[:space:]]*\{/ {
            print "    " inc
            print ""
            inserted = 1
        }
        { print }
    ' "${TARGET}" > "${TARGET}.nkgram-tmp"

    if ! grep -qF "include ${SNIPPET};" "${TARGET}.nkgram-tmp"; then
        rm -f "${TARGET}.nkgram-tmp"
        c_err "Не удалось автоматически вставить include (шаблон не совпал)."
        c_err "Добавьте вручную: include ${SNIPPET};"
        exit 1
    fi

    mv "${TARGET}.nkgram-tmp" "${TARGET}"
    c_ok "include добавлен перед location /"
fi

# ----------------------------- 4. проверка nginx ----------------------------
step "4/6  Проверка конфигурации nginx"
if ! nginx -t; then
    c_err "nginx -t не прошёл. Откат конфигов из ${BACKUP}."
    cp -a "${BACKUP}/nginx/." /etc/nginx/ || true
    exit 1
fi
c_ok "Конфигурация корректна"

# ----------------------------- 5. reload ------------------------------------
step "5/6  Перезагрузка nginx"
if [ "${NO_RELOAD}" = "1" ]; then
    c_warn "NO_RELOAD=1 — перезагрузка пропущена"
else
    systemctl enable nginx >/dev/null 2>&1 || true
    systemctl reload nginx
    c_ok "nginx перезагружен"
fi

# ----------------------------- 6. самопроверка ------------------------------
step "6/6  Самопроверка"

code_local="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 \
    -H "Host: ${DOMAIN}" "http://127.0.0.1${SITE_URL_PATH}/" || true)"
if [ "${code_local}" = "200" ]; then
    c_ok "Локально: HTTP ${code_local}"
else
    c_warn "Локально: HTTP ${code_local:-нет ответа}. Проверьте: nginx -t; systemctl status nginx; tail -n 50 /var/log/nginx/error.log"
fi

code_api="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 \
    -H "Host: ${DOMAIN}" "http://127.0.0.1/ota/api/v1/ping" || true)"
if [ "${code_api}" = "200" ]; then
    c_ok "OTA API не задет: HTTP ${code_api}"
else
    c_warn "OTA API вернул HTTP ${code_api:-нет ответа} — проверьте, что /ota/ по-прежнему проксируется."
fi

code_public="$(curl -s -o /dev/null -w '%{http_code}' --max-time 15 \
    "https://${DOMAIN}${SITE_URL_PATH}/" || true)"
if [ "${code_public}" = "200" ]; then
    c_ok "Публично: HTTP ${code_public}"
else
    c_warn "Публичная проверка: HTTP ${code_public:-нет ответа} (DNS/сертификат?)"
fi

cat <<EOF

$(c_ok "Готово.")

  Сайт:        https://${DOMAIN}${SITE_URL_PATH}/
  Файлы:       ${SITE_DIR}
  Nginx:       ${SNIPPET}
  Include:     ${TARGET}
  Бэкап:       ${BACKUP}

  Обновить сайт:   залить файлы в ${SITE_DIR} и повторить этот скрипт
  Логи nginx:      tail -f /var/log/nginx/error.log
  Проверить OTA:   curl -s https://${DOMAIN}/ota/api/v1/ping

EOF
