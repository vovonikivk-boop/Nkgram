/* ============================================================================
   NKgram — сайт мода.
   Тянет последний релиз из OTA API и рисует changelog + кнопку скачивания.
   Если сервер недоступен — показывает аккуратную заглушку, страница не ломается.
   ========================================================================== */

(function () {
    'use strict';

    // База OTA-сервиса (nginx проксирует /ota/ -> Flask).
    var API_BASE = 'https://bynkzq.ru/ota';
    var UPDATE_URL = API_BASE + '/api/v1/update';
    var MANIFEST_URL = API_BASE + '/api/v1/manifest';
    var DEVICE_KEY = 'nkgram-web-device';

    // Демо-релиз: показывается, если сервер не ответил.
    var FALLBACK = {
        version_name: '13.3.1',
        version_code: 73071,
        size: 0,
        md5: '',
        created_at: 0,
        description: [
            'Material 3: тональные поверхности, динамические цвета, контраст.',
            'Стеклянные панели, живые пузыри сообщений и пилюля ввода.',
            'Quick Peek: чат открывается карточкой, не отмечая прочитанным.',
            'Обновления по воздуху с подписью манифеста и проверкой APK.'
        ].join('\n'),
        url: ''
    };

    function $(id) {
        return document.getElementById(id);
    }

    /* ------------------------------- утилиты ------------------------------- */

    /** Стабильный анонимный id устройства для статистики волн. */
    function deviceId() {
        try {
            var saved = window.localStorage.getItem(DEVICE_KEY);
            if (saved && saved.length >= 8) {
                return saved;
            }
            var id = 'web-' + Math.random().toString(36).slice(2, 10) + Date.now().toString(36).slice(-4);
            window.localStorage.setItem(DEVICE_KEY, id);
            return id;
        } catch (e) {
            // приватный режим: id не сохранится, но запрос сделать можно
            return 'web-' + Math.random().toString(36).slice(2, 12);
        }
    }

    function formatSize(bytes) {
        var value = Number(bytes);
        if (!isFinite(value) || value <= 0) {
            return '—';
        }
        if (value >= 1024 * 1024 * 1024) {
            return (value / (1024 * 1024 * 1024)).toFixed(2) + ' ГБ';
        }
        if (value >= 1024 * 1024) {
            return (value / (1024 * 1024)).toFixed(1) + ' МБ';
        }
        return Math.round(value / 1024) + ' КБ';
    }

    function formatDate(unixSeconds) {
        var value = Number(unixSeconds);
        if (!isFinite(value) || value <= 0) {
            return '—';
        }
        try {
            return new Date(value * 1000).toLocaleString('ru-RU', {
                day: '2-digit',
                month: 'long',
                year: 'numeric'
            });
        } catch (e) {
            return '—';
        }
    }

    /** Текст описания -> список пунктов без пустых строк и маркеров. */
    function splitDescription(text) {
        if (!text || typeof text !== 'string') {
            return [];
        }
        return text
            .split(/\r?\n|•|·/)
            .map(function (line) {
                return line.replace(/^\s*[-*–—]\s*/, '').trim();
            })
            .filter(function (line) {
                return line.length > 0;
            })
            .slice(0, 24);
    }

    /* -------------------------------- запросы ------------------------------- */

    /**
     * Порядок: сначала «как у приложения» /api/v1/update (vc=0, чтобы сервер
     * отдал самый свежий релиз), затем /api/v1/manifest — он без волн и без
     * привязки к устройству.
     */
    function loadRelease() {
        if (window.location.protocol === 'file:') {
            // file:// -> запросы к API режет CORS, сразу честная заглушка
            return Promise.resolve(null);
        }

        var updateRequest = fetch(UPDATE_URL + '?device=' + encodeURIComponent(deviceId()) + '&vc=0', {
            cache: 'no-store',
            credentials: 'omit'
        })
            .then(function (response) {
                if (!response.ok) {
                    throw new Error('update: ' + response.status);
                }
                return response.json();
            })
            .then(function (data) {
                if (data && data.ok && data.update) {
                    return data;
                }
                throw new Error('update: no release');
            });

        return updateRequest
            .catch(function () {
                return fetch(MANIFEST_URL, {cache: 'no-store', credentials: 'omit'})
                    .then(function (response) {
                        if (!response.ok) {
                            throw new Error('manifest: ' + response.status);
                        }
                        return response.json();
                    })
                    .then(function (data) {
                        if (data && data.ok && data.update) {
                            return data;
                        }
                        throw new Error('manifest: no release');
                    });
            })
            .catch(function () {
                return null;
            });
    }

    /* -------------------------------- рендер -------------------------------- */

    function renderChangelog(release, isFallback) {
        var list = $('changelog');
        if (!list) {
            return;
        }
        var items = splitDescription(release.description);
        list.textContent = '';

        if (items.length === 0) {
            var empty = document.createElement('li');
            empty.className = 'changelog__item changelog__item--skeleton';
            empty.textContent = 'Список изменений появится после публикации релиза.';
            list.appendChild(empty);
        } else {
            items.forEach(function (text, index) {
                var item = document.createElement('li');
                item.className = 'changelog__item';
                item.textContent = text;
                item.style.animationDelay = (index * 0.06) + 's';
                list.appendChild(item);
            });
        }

        var note = $('changelog-note');
        if (note) {
            if (isFallback) {
                note.hidden = false;
                note.textContent = 'Сервер обновлений недоступен — показан демонстрационный список.';
            } else {
                note.hidden = true;
                note.textContent = '';
            }
        }
    }

    function renderFacts(release) {
        var version = release.version_name ? 'v' + release.version_name : '—';

        var pillText = $('release-pill-text');
        if (pillText) {
            pillText.textContent = version;
        }

        var tag = $('changelog-version');
        if (tag) {
            tag.textContent = version;
        }

        setText('fact-version', release.version_name || '—');
        setText('fact-code', release.version_code ? String(release.version_code) : '—');
        setText('fact-size', formatSize(release.size));
        setText('fact-date', formatDate(release.created_at));

        var md5 = (release.md5 || '').toLowerCase();
        setText('fact-md5', md5 || '—');
        var md5Node = $('fact-md5');
        if (md5Node) {
            md5Node.title = md5 || '—';
        }
    }

    function setText(id, value) {
        var node = $(id);
        if (node) {
            node.textContent = value;
        }
    }

    function renderButton(release, isFallback) {
        var button = $('download-btn');
        var meta = $('download-meta');
        if (!button || !meta) {
            return;
        }

        var url = (release.url || '').trim();
        var size = formatSize(release.size);

        if (url) {
            button.href = url;
            button.removeAttribute('aria-disabled');
            meta.textContent = (release.version_name ? 'v' + release.version_name : 'APK') +
                (size !== '—' ? ' · ' + size : '');
        } else {
            button.href = '#';
            button.setAttribute('aria-disabled', 'true');
            meta.textContent = isFallback ? 'сервер недоступен' : 'файл ещё не загружен';
        }
    }

    function renderStatus(ok, detail) {
        var status = $('server-status');
        if (!status) {
            return;
        }
        status.classList.toggle('card__note--error', !ok);
        status.textContent = detail;
    }

    /* --------------------------------- старт -------------------------------- */

    function apply(release, isFallback) {
        renderFacts(release);
        renderChangelog(release, isFallback);
        renderButton(release, isFallback);

        if (isFallback) {
            renderStatus(false, 'Сервер обновлений не отвечает. Показаны демонстрационные данные — ' +
                'попробуйте обновить страницу позже.');
        } else {
            renderStatus(true, 'Данные получены с OTA-сервера: релиз ' +
                (release.version_name ? 'v' + release.version_name : 'актуален') + '.');
        }
    }

    function boot() {
        loadRelease().then(function (release) {
            if (release) {
                apply(release, false);
            } else {
                apply(FALLBACK, true);
            }
        });
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', boot);
    } else {
        boot();
    }
})();
