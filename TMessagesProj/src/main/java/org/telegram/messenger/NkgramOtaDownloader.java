package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * NKgram: единое состояние загрузки OTA-обновления.
 * <p>
 * Один экземпляр на процесс, поэтому диалог обновления, экран настроек и
 * foreground-сервис видят одну и ту же загрузку и не мешают друг другу:
 * <ul>
 *     <li>{@link #prepare(NkgramOta.CheckResult)} — принять версию с сервера и понять,
 *     что с ней делать (уже установлена / файл уже скачан / есть недокачанный
 *     {@code .part}, с которого можно продолжить);</li>
 *     <li>{@link #start(boolean)} — запустить (или продолжить) загрузку и поднять
 *     foreground-сервис, чтобы она жила в фоне;</li>
 *     <li>{@link #pause()} — остановить поток, сохранив {@code .part} для докачки;</li>
 *     <li>{@link #install(Activity)} — отдать готовый APK системному установщику.</li>
 * </ul>
 * Состояние и параметры релиза лежат в prefs, поэтому после смерти процесса загрузка
 * продолжается с того же байта, а не начинается заново.
 */
public class NkgramOtaDownloader {

    public static final int STATE_IDLE = 0;
    public static final int STATE_DOWNLOADING = 1;
    public static final int STATE_PAUSED = 2;
    public static final int STATE_VERIFYING = 3;
    public static final int STATE_READY = 4;
    public static final int STATE_ERROR = 5;
    public static final int STATE_INSTALLED = 6;

    /** Подписка на изменения: экран сам перерисует прогресс и подписи. */
    public interface Listener {
        void onOtaDownloadChanged();
    }

    private static final String PREFS = "nkgram_ota_download";
    private static final String KEY_STATE = "state";
    private static final String KEY_AUTO_RESUME = "auto_resume";
    private static final String KEY_VERSION_CODE = "version_code";
    private static final String KEY_VERSION_NAME = "version_name";
    private static final String KEY_URL = "url";
    private static final String KEY_SIZE = "size";
    private static final String KEY_MD5 = "md5";
    private static final String KEY_APK_SIGNER = "apk_signer";
    private static final String KEY_SIGNATURE = "release_signature";
    private static final String KEY_DESCRIPTION = "description";

    private static volatile NkgramOtaDownloader instance;

    private final SharedPreferences prefs;
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private NkgramOta.CheckResult info;
    private int state = STATE_IDLE;
    private long downloaded;
    private long total;
    private float speed;
    private long speedTime;
    private long speedBytes;
    private String error;
    private NkgramOta.DownloadSession session;
    /** true — загрузку прервали не мы (смерть процесса), её нужно продолжить самим. */
    private boolean autoResume;
    /** Тяжёлая сверка с диском/PackageManager выполняется один раз и только в фоне. */
    private final AtomicBoolean reconciled = new AtomicBoolean(false);

    private NkgramOtaDownloader() {
        prefs = ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        restore();
        // APK-файлы, PackageManager и проверка подписи — не для главного потока на старте.
        // Состояние уже поднято из prefs, поэтому экраны сразу видят осмысленные данные.
        Utilities.globalQueue.postRunnable(this::ensureReconciled);
    }

    public static NkgramOtaDownloader getInstance() {
        NkgramOtaDownloader local = instance;
        if (local == null) {
            synchronized (NkgramOtaDownloader.class) {
                local = instance;
                if (local == null) {
                    local = new NkgramOtaDownloader();
                    instance = local;
                }
            }
        }
        return local;
    }

    /* ============================ Состояние ============================ */

    public int getState() {
        return state;
    }

    public boolean isDownloading() {
        return state == STATE_DOWNLOADING;
    }

    public boolean isReady() {
        return state == STATE_READY;
    }

    public boolean isInstalled() {
        return state == STATE_INSTALLED;
    }

    public NkgramOta.CheckResult getInfo() {
        return info;
    }

    public long getDownloaded() {
        return downloaded;
    }

    public long getTotal() {
        return total;
    }

    public float getSpeed() {
        return speed;
    }

    public String getError() {
        return error;
    }

    /** Прогресс 0..1; -1 — размер ещё неизвестен (рисуем «бегущую» волну). */
    public float getProgress() {
        if (total <= 0) {
            return downloaded > 0 ? -1f : 0f;
        }
        return Math.max(0f, Math.min(1f, downloaded / (float) total));
    }

    public int getPercent() {
        if (total <= 0) {
            return -1;
        }
        return (int) (Math.min(1f, downloaded / (float) total) * 100f);
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    private void notifyListeners() {
        // Storage-поток и background-очередь тоже зовут этот метод. Слушатели — View/Activity,
        // поэтому всегда доставляем событие в главный поток.
        if (Looper.myLooper() != Looper.getMainLooper()) {
            AndroidUtilities.runOnUIThread(this::notifyListeners);
            return;
        }
        for (Listener listener : listeners) {
            try {
                listener.onOtaDownloadChanged();
            } catch (Throwable t) {
                FileLog.e(t);
            }
        }
    }

    /* ============================ Восстановление после перезапуска ============================ */

    private void restore() {
        final int versionCode = prefs.getInt(KEY_VERSION_CODE, 0);
        if (versionCode <= 0) {
            state = STATE_IDLE;
            return;
        }
        final NkgramOta.CheckResult result = new NkgramOta.CheckResult();
        result.update = true;
        result.eligible = true;
        result.versionCode = versionCode;
        result.versionName = prefs.getString(KEY_VERSION_NAME, "");
        result.url = prefs.getString(KEY_URL, "");
        result.size = prefs.getLong(KEY_SIZE, 0);
        result.md5 = prefs.getString(KEY_MD5, "");
        result.apkSigner = prefs.getString(KEY_APK_SIGNER, "");
        result.signature = prefs.getString(KEY_SIGNATURE, "");
        result.description = prefs.getString(KEY_DESCRIPTION, "");
        // Подпись восстанавливаем из prefs: иначе после перезапуска уже
        // скачанный APK нельзя было бы установить (install() требует verified).
        result.verified = NkgramOtaSignature.verify(result.versionCode, result.versionName,
                result.size, result.md5, result.apkSigner, result.signature);
        info = result;
        autoResume = prefs.getBoolean(KEY_AUTO_RESUME, false);
        error = null;
        speed = 0;

        // Лёгкое состояние из prefs: без обращения к диску и PackageManager.
        // Точную сверку (файл, подпись, установленная версия) делает ensureReconciled() в фоне.
        final int saved = prefs.getInt(KEY_STATE, STATE_IDLE);
        state = saved == STATE_DOWNLOADING || saved == STATE_VERIFYING ? STATE_PAUSED : saved;
        downloaded = 0;
        total = result.size > 0 ? result.size : 0;
    }

    /**
     * NKgram: тяжёлая часть восстановления — только из {@link Utilities#globalQueue}.
     * Проверяет, не установлена ли уже версия, цел ли скачанный APK и сколько байт
     * осталось в {@code .part}. Результат публикуется в UI через {@link #notifyListeners()}.
     */
    private void ensureReconciled() {
        if (!reconciled.compareAndSet(false, true)) {
            return;
        }
        try {
            NkgramOta.confirmInstallIfNeeded();
            NkgramOta.cleanupAllDownloads();
            if (info == null) {
                state = STATE_IDLE;
                downloaded = 0;
                persist();
                return;
            }
            if (NkgramOta.isVersionInstalled(info.versionCode)) {
                state = STATE_INSTALLED;
                downloaded = total = 0;
                autoResume = false;
                persist();
                return;
            }
            final File target = NkgramOta.downloadTarget(info.versionCode);
            if (isCompleteFile(target, info.size) && isSignerOk(target, info)) {
                state = STATE_READY;
                downloaded = total = target.length();
                autoResume = false;
                NkgramOta.cleanupDownloads(info.versionCode);
                persist();
                return;
            }
            final long part = NkgramOta.partialSize(info.versionCode);
            downloaded = part;
            total = info.size > 0 ? info.size : 0;
            state = part > 0 ? STATE_PAUSED : STATE_IDLE;
            persist();
        } catch (Throwable t) {
            FileLog.e(t);
        } finally {
            notifyListeners();
        }
    }

    /**
     * Вызывается при старте приложения: подтверждает установку, прибирает старые APK
     * и сама продолжает загрузку, если она оборвалась вместе с процессом.
     */
    public void resumeIfNeeded() {
        Utilities.globalQueue.postRunnable(() -> {
            ensureReconciled();
            if (state == STATE_DOWNLOADING) {
                // Загрузка уже идёт в этом процессе — не трогаем её.
                return;
            }
            if (autoResume && info != null && (state == STATE_PAUSED || state == STATE_IDLE)) {
                start(false);
            }
        });
    }

    /* ============================ Подготовка к загрузке ============================ */

    /**
     * Принять ответ сервера. Повторный вызов для той же версии во время загрузки
     * ничего не сбрасывает — просто обновляет данные релиза.
     */
    public void prepare(NkgramOta.CheckResult result) {
        if (result == null || !result.update) {
            return;
        }
        if (state == STATE_DOWNLOADING && info != null && info.versionCode == result.versionCode) {
            info = result;
            persist();
            return;
        }
        if (state == STATE_DOWNLOADING) {
            // Пришла другая версия, пока шла загрузка: останавливаем старую сессию.
            // Иначе её колбэк увидел бы уже новый info и выставил READY не тому релизу.
            final NkgramOta.DownloadSession current = session;
            session = null;
            if (current != null) {
                current.cancel();
            }
        }
        info = result;
        error = null;
        speed = 0;
        speedTime = 0;
        speedBytes = 0;

        if (NkgramOta.isVersionInstalled(result.versionCode)) {
            // Этот файл уже установлен — второй раз не качаем.
            state = STATE_INSTALLED;
            downloaded = total = 0;
            autoResume = false;
            NkgramOta.deleteDownloads(result.versionCode);
            NkgramOta.cleanupAllDownloads();
            persist();
            notifyListeners();
            return;
        }

        final File target = NkgramOta.downloadTarget(result.versionCode);
        if (isCompleteFile(target, result.size) && isSignerOk(target, result)) {
            state = STATE_READY;
            downloaded = total = target.length();
            autoResume = false;
            NkgramOta.cleanupDownloads(result.versionCode);
            persist();
            notifyListeners();
            return;
        }
        if (target.exists()) {
            // Файл не того размера (оборванная старая загрузка) — начинаем заново.
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }

        final long part = NkgramOta.partialSize(result.versionCode);
        downloaded = part;
        total = result.size > 0 ? result.size : 0;
        state = part > 0 ? STATE_PAUSED : STATE_IDLE;
        autoResume = false;
        // APK прошлых версий больше не нужны.
        NkgramOta.cleanupDownloads(result.versionCode);
        persist();
        notifyListeners();
    }

    private boolean isCompleteFile(File file, long expectedSize) {
        if (file == null || !file.exists() || file.length() == 0) {
            return false;
        }
        return expectedSize <= 0 || file.length() == expectedSize;
    }

    /**
     * Файл действительно подписан тем сертификатом, который заявлен в
     * манифесте релиза. Если проверка подписи обязательна, а отпечатка нет
     * (старый релиз), файл не принимается: такой релиз надо перезалить.
     */
    private boolean isSignerOk(File file, NkgramOta.CheckResult release) {
        if (release == null) {
            return true;
        }
        final String expected = release.apkSigner == null ? "" : release.apkSigner;
        if (expected.isEmpty()) {
            return !BuildVars.NKGRAM_OTA_REQUIRE_SIGNATURE;
        }
        final String actual = NkgramOtaSignature.apkSignerSha256(file);
        return NkgramOtaSignature.isSameSigner(expected, actual);
    }

    /* ============================ Загрузка ============================ */

    /**
     * Запустить или продолжить загрузку.
     *
     * @param requireVpn {@code true} для явного действия пользователя: без VPN не стартуем
     *                   (так требует политика обновлений). Для автоматического
     *                   продолжения передаём {@code false}: если VPN пропал, загрузка
     *                   просто упрётся в сеть и останется с сохранённым {@code .part}.
     */
    public void start(boolean requireVpn) {
        if (info == null || info.url == null || info.url.isEmpty()) {
            return;
        }
        if (state == STATE_DOWNLOADING || state == STATE_VERIFYING) {
            return;
        }
        if (NkgramOta.isVersionInstalled(info.versionCode)) {
            state = STATE_INSTALLED;
            downloaded = total = 0;
            autoResume = false;
            persist();
            notifyListeners();
            return;
        }
        final File target = NkgramOta.downloadTarget(info.versionCode);
        if (isCompleteFile(target, info.size) && isSignerOk(target, info)) {
            state = STATE_READY;
            downloaded = total = target.length();
            autoResume = false;
            persist();
            notifyListeners();
            return;
        }
        if (requireVpn && !NkgramOta.isVpnActive(ApplicationLoader.applicationContext)) {
            state = STATE_PAUSED;
            error = "vpn";
            autoResume = false;
            persist();
            notifyListeners();
            return;
        }

        error = null;
        state = STATE_DOWNLOADING;
        autoResume = true;
        downloaded = NkgramOta.partialSize(info.versionCode);
        total = info.size > 0 ? info.size : 0;
        speed = 0;
        speedTime = 0;
        speedBytes = downloaded;
        persist();
        notifyListeners();

        NkgramOtaService.start(ApplicationLoader.applicationContext);
        launchDownload();
    }

    private void launchDownload() {
        final NkgramOta.CheckResult current = info;
        final File target = NkgramOta.downloadTarget(current.versionCode);
        final NkgramOta.DownloadSession currentSession = new NkgramOta.DownloadSession();
        session = currentSession;

        NkgramOta.download(current.url, target, currentSession,
                (done, tot) -> {
                    if (session != currentSession) {
                        return;
                    }
                    downloaded = done;
                    if (tot > 0) {
                        total = tot;
                    }
                    updateSpeed(done);
                    notifyListeners();
                },
                (file, err) -> {
                    if (session != currentSession) {
                        // Загрузку уже остановили (пауза/отмена) — состояние не трогаем.
                        return;
                    }
                    session = null;
                    if (err != null) {
                        if (state == STATE_DOWNLOADING) {
                            state = STATE_ERROR;
                            error = err;
                            autoResume = false;
                        }
                        speed = 0;
                        persist();
                        notifyListeners();
                        return;
                    }
                    verifyDownloadedFile(file, current);
                });
    }

    private void verifyDownloadedFile(File file, NkgramOta.CheckResult current) {
        if (file == null || !file.exists()) {
            state = STATE_ERROR;
            error = "file missing";
            autoResume = false;
            persist();
            notifyListeners();
            return;
        }
        state = STATE_VERIFYING;
        speed = 0;
        downloaded = file.length();
        total = current.size > 0 ? current.size : file.length();
        persist();
        notifyListeners();

        Utilities.globalQueue.postRunnable(() -> {
            boolean ok;
            boolean signerMismatch = false;
            try {
                ok = NkgramOta.isDownloadedFileReady(file, current.md5, current.size);
                if (ok && !isSignerOk(file, current)) {
                    // Файл целый, но подписан не нашим ключом — это уже подмена.
                    ok = false;
                    signerMismatch = true;
                }
            } catch (Throwable t) {
                ok = false;
            }
            final boolean good = ok;
            final boolean badSigner = signerMismatch;
            AndroidUtilities.runOnUIThread(() -> {
                if (state != STATE_VERIFYING) {
                    return;
                }
                if (!good) {
                    //noinspection ResultOfMethodCallIgnored
                    file.delete();
                    //noinspection ResultOfMethodCallIgnored
                    NkgramOta.partialTarget(current.versionCode).delete();
                    state = STATE_ERROR;
                    error = badSigner ? "signature" : "checksum";
                    downloaded = 0;
                    total = current.size > 0 ? current.size : 0;
                    autoResume = false;
                } else {
                    state = STATE_READY;
                    downloaded = total = file.length();
                    error = null;
                    autoResume = false;
                    NkgramOta.cleanupDownloads(current.versionCode);
                }
                persist();
                notifyListeners();
            });
        });
    }

    private void updateSpeed(long bytes) {
        final long now = SystemClock.elapsedRealtime();
        if (speedTime == 0) {
            speedTime = now;
            speedBytes = bytes;
            return;
        }
        final long dt = now - speedTime;
        if (dt < 400) {
            return;
        }
        long delta = bytes - speedBytes;
        if (delta < 0) {
            delta = 0;
        }
        final float instant = delta * 1000f / dt;
        speed = speed <= 0 ? instant : speed * 0.65f + instant * 0.35f;
        speedTime = now;
        speedBytes = bytes;
    }

    /** Пауза: поток останавливается, {@code .part} остаётся на диске. */
    public void pause() {
        if (state == STATE_VERIFYING) {
            return;
        }
        if (state != STATE_DOWNLOADING && state != STATE_IDLE) {
            return;
        }
        final NkgramOta.DownloadSession current = session;
        session = null;
        if (current != null) {
            current.cancel();
        }
        state = STATE_PAUSED;
        autoResume = false;
        speed = 0;
        downloaded = info != null ? Math.max(downloaded, NkgramOta.partialSize(info.versionCode)) : downloaded;
        persist();
        notifyListeners();
    }

    /** Отмена: пауза + удаление недокачанного файла. */
    public void cancel() {
        final NkgramOta.DownloadSession current = session;
        session = null;
        if (current != null) {
            current.cancel();
        }
        if (info != null) {
            NkgramOta.deleteDownloads(info.versionCode);
        }
        state = STATE_IDLE;
        error = null;
        autoResume = false;
        speed = 0;
        downloaded = 0;
        total = info != null && info.size > 0 ? info.size : 0;
        persist();
        notifyListeners();
    }

    /** Повторить после ошибки: недокачанный файл сохраняется, качаем с того же места. */
    public void retry() {
        if (state == STATE_ERROR || state == STATE_PAUSED || state == STATE_IDLE) {
            error = null;
            persist();
            start(true);
        }
    }

    /* ============================ Установка ============================ */

    public File getInstalledApkFile() {
        return info != null ? NkgramOta.downloadTarget(info.versionCode) : null;
    }

    /**
     * Отдать скачанный APK системному установщику. После установки приложение
     * перезапустится, и {@link #resumeIfNeeded()} зафиксирует новую версию.
     */
    public boolean install(Activity activity) {
        if (activity == null || info == null) {
            return false;
        }
        // Неподписанный/непроверенный релиз устанавливать нельзя, даже если
        // файл уже лежит на диске (флаг можно ослабить в BuildVars).
        if (BuildVars.NKGRAM_OTA_REQUIRE_SIGNATURE && !info.verified) {
            return false;
        }
        final File file = NkgramOta.downloadTarget(info.versionCode);
        if (!file.exists() || file.length() == 0) {
            state = STATE_IDLE;
            downloaded = 0;
            persist();
            notifyListeners();
            return false;
        }
        // Страховка: файл мог быть подмечён между скачиванием и установкой.
        if (!isSignerOk(file, info)) {
            NkgramOta.deleteDownloads(info.versionCode);
            state = STATE_ERROR;
            error = "signature";
            persist();
            notifyListeners();
            return false;
        }
        if (!NkgramOta.canRequestInstall(activity)) {
            return false;
        }
        NkgramOtaService.cancelNotifications(activity);
        NkgramOta.install(activity, file, info.versionCode);
        return true;
    }

    /* ============================ Сохранение ============================ */

    private void persist() {
        try {
            final SharedPreferences.Editor editor = prefs.edit();
            editor.putInt(KEY_STATE, state);
            editor.putBoolean(KEY_AUTO_RESUME, autoResume);
            if (info != null) {
                editor.putInt(KEY_VERSION_CODE, info.versionCode);
                editor.putString(KEY_VERSION_NAME, info.versionName == null ? "" : info.versionName);
                editor.putString(KEY_URL, info.url == null ? "" : info.url);
                editor.putLong(KEY_SIZE, info.size);
                editor.putString(KEY_MD5, info.md5 == null ? "" : info.md5);
                editor.putString(KEY_APK_SIGNER, info.apkSigner == null ? "" : info.apkSigner);
                editor.putString(KEY_SIGNATURE, info.signature == null ? "" : info.signature);
                editor.putString(KEY_DESCRIPTION, info.description == null ? "" : info.description);
            }
            editor.apply();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    /** Подпись состояния для уведомления и экранов. */
    public String describeState() {
        final String size = NkgramOta.formatBytes(total);
        switch (state) {
            case STATE_DOWNLOADING: {
                final int percent = getPercent();
                final String speedText = NkgramOta.formatSpeed(speed);
                if (percent >= 0 && !size.isEmpty()) {
                    return "Загрузка · " + percent + "%"
                            + (speedText.isEmpty() ? "" : " · " + speedText);
                }
                return "Загрузка…" + (speedText.isEmpty() ? "" : " · " + speedText);
            }
            case STATE_PAUSED: {
                final int percent = getPercent();
                return percent > 0 ? "Пауза · " + percent + "%" : "Загрузка приостановлена";
            }
            case STATE_VERIFYING:
                return "Проверка файла…";
            case STATE_READY:
                return size.isEmpty() ? "Готово к установке" : "Готово к установке · " + size;
            case STATE_ERROR:
                return error == null ? "Ошибка загрузки" : "Ошибка: " + error;
            case STATE_INSTALLED:
                return "Обновление уже установлено";
            default:
                return size.isEmpty() ? "Готово к загрузке" : "Готово к загрузке · " + size;
        }
    }

    /** Отладочная строка: состояние + прогресс. */
    @Override
    public String toString() {
        return String.format(Locale.US, "NkgramOtaDownloader{state=%d, %d/%d}", state, downloaded, total);
    }
}
