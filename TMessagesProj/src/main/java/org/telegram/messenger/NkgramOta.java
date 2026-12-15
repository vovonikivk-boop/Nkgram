package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import org.json.JSONObject;
import org.telegram.ui.NkgramUpdateDialog;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;

/**
 * NKgram: OTA-обновления с собственного сервера.
 * <p>
 * Устроено максимально просто и без внешних библиотек:
 * <ul>
 *     <li>у устройства есть стабильный анонимный {@code device_id} (UUID в prefs);</li>
 *     <li>приложение спрашивает у сервера {@code /api/v1/update?device=..&vc=..};</li>
 *     <li>сервер сам решает, дошла ли до этого устройства волна рассылки
 *     (по 10 человек за волну), и отдаёт версию, описание и ссылку на APK;</li>
 *     <li>скачивание идёт в {@code .part}-файл с докачкой по HTTP {@code Range}
 *     (после обрыва, перезапуска приложения или паузы загрузка продолжается с того же
 *     места), после — проверка MD5 и установка через {@link FileProvider}
 *     (нужно разрешение «Установка из неизвестных источников»).</li>
 * </ul>
 * Обновление разрешено только при активном VPN: сервер не может это проверить,
 * поэтому контроль на клиенте — {@link #isVpnActive(Context)}. Без VPN не отправляется
 * даже запрос версии: device_id и установленный versionCode не должны уходить в сеть.
 * <p>
 * Файл, который уже установлен, повторно не скачивается: {@link #isVersionInstalled(int)}
 * сравнивает versionCode установленного пакета с версией обновления, а
 * {@link NkgramOtaDownloader} дополнительно проверяет готовый APK по MD5.
 * <p>
 * Ответ сервера — подписанный манифест (см. {@link NkgramOtaSignature}):
 * если HMAC-подпись не сходится или релиз подписан чужим сертификатом,
 * обновление не предлагается вообще. При совпадении версии и подписи
 * приложение так и говорит: обновление не требуется.
 */
public final class NkgramOta {

    private NkgramOta() {
    }

    private static final String PREFS = "nkgram_ota";
    private static final String KEY_DEVICE = "device_id";
    private static final String KEY_LAST_CHECK = "last_check";
    private static final String KEY_DISMISSED = "dismissed_version";
    /** Версия, установку которой мы запускали последней. */
    private static final String KEY_INSTALL_REQUESTED = "install_requested_version";
    /** Версия, которая реально установлена (подтверждено сменой versionCode). */
    private static final String KEY_INSTALLED_VERSION = "installed_version";
    private static final String KEY_INSTALLED_AT = "installed_at";

    private static final String FILE_PREFIX = "nkgram-";
    private static final String FILE_SUFFIX = ".apk";
    private static final String PART_SUFFIX = ".part";

    /** Как часто автоматически проверять обновления. */
    public static final long CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L;
    /** Задержка первой проверки после запуска: не мешаем старту приложения. */
    public static final long AUTO_CHECK_DELAY_MS = 8000L;

    public interface CheckCallback {
        void onResult(CheckResult result, String error);
    }

    public interface ProgressCallback {
        void onProgress(long downloaded, long total);
    }

    public interface DownloadCallback {
        void onDone(File file, String error);
    }

    public interface ManifestCallback {
        void onResult(Manifest manifest);
    }

    /**
     * Манифест последнего релиза без волн: нужен, чтобы сверить версию и
     * подпись с сервером и показать «обновление не требуется».
     */
    public static class Manifest {
        public boolean update;
        public String versionName = "";
        public int versionCode;
        public long size;
        /** Картинка релиза (URL из манифеста) — показывается в окне обновления. */
        public String image = "";
        public String md5 = "";
        public String apkSigner = "";
        public String signature = "";
        public String signKeyId = "";
        public boolean verified;
        public String error = "";
    }

    /** Ответ сервера по конкретному устройству. */
    public static class CheckResult {
        public boolean update;
        public boolean eligible;
        public String versionName = "";
        public int versionCode;
        public String description = "";
        public String url = "";
        /**
         * Картинка релиза: необязательный URL в манифесте ({@code image}, а также
         * {@code image_url} для совместимости). Клиент качает её через обычный
         * ImageLoader и кеширует, поэтому повторно окно открывается уже с картинкой.
         */
        public String image = "";
        public long size;
        public String md5 = "";
        /** SHA-256 сертификата подписи APK из манифеста релиза. */
        public String apkSigner = "";
        /** HMAC-SHA256 подпись манифеста релиза. */
        public String signature = "";
        public String signKeyId = "";
        /** Подпись проверена ключом из этой сборки. */
        public boolean verified;
        public int wave;
        public long waveAt;
        public int waveSize;
        public int devices;
    }

    /**
     * Ручка активной загрузки: {@link #cancel()} останавливает поток, не удаляя
     * {@code .part}, поэтому следующая попытка продолжит с того же места.
     */
    public static class DownloadSession {
        private volatile boolean cancelled;
        private volatile HttpURLConnection connection;

        public void cancel() {
            cancelled = true;
            // Рвём соединение, чтобы заблокированный read() вышел сразу, а не через
            // readTimeout: иначе старый поток мог бы ещё писать в .part, пока новый
            // уже докачивает тот же файл.
            final HttpURLConnection current = connection;
            if (current != null) {
                try {
                    current.disconnect();
                } catch (Throwable ignore) {
                }
            }
        }

        public boolean isCancelled() {
            return cancelled;
        }

        private void attach(HttpURLConnection value) {
            connection = value;
            if (cancelled && value != null) {
                try {
                    value.disconnect();
                } catch (Throwable ignore) {
                }
            }
        }

        private void detach(HttpURLConnection value) {
            if (connection == value) {
                connection = null;
            }
        }
    }

    /**
     * Загрузки идут строго по одной: иначе два потока писали бы в один и тот же
     * {@code .part} при быстром «пауза → продолжить».
     */
    private static final DispatchQueue downloadQueue = new DispatchQueue("nkgramOtaDownloadQueue");

    /* ============================ Настройки / идентификаторы ============================ */

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Стабильный анонимный идентификатор устройства — только для подсчёта волн. */
    public static String deviceId() {
        SharedPreferences p = prefs();
        String id = p.getString(KEY_DEVICE, null);
        if (id == null || id.length() < 8) {
            id = UUID.randomUUID().toString().replace("-", "");
            p.edit().putString(KEY_DEVICE, id).apply();
        }
        return id;
    }

    /** Код установленной версии — база для сравнения на сервере. */
    public static int installedVersionCode() {
        try {
            PackageInfo info = ApplicationLoader.applicationContext.getPackageManager()
                    .getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0);
            return info.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    public static String installedVersionName() {
        try {
            PackageInfo info = ApplicationLoader.applicationContext.getPackageManager()
                    .getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0);
            return info.versionName == null ? "" : info.versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    /* ============================ Что уже установлено ============================ */

    /**
     * Установлена ли у нас уже эта версия. Именно эта проверка отвечает на вопрос
     * «а не ставил ли я уже этот файл»: versionCode пакета — единственный надёжный
     * признак, потому что он меняется ровно после успешной установки.
     */
    public static boolean isVersionInstalled(int versionCode) {
        return versionCode > 0 && installedVersionCode() >= versionCode;
    }

    /** Запомнить, что мы запускали установку этой версии. */
    public static void markInstallRequested(int versionCode) {
        if (versionCode <= 0) {
            return;
        }
        prefs().edit().putInt(KEY_INSTALL_REQUESTED, versionCode).apply();
    }

    /** Версия, установку которой запускали последней (0 — не запускали). */
    public static int installRequestedVersion() {
        return prefs().getInt(KEY_INSTALL_REQUESTED, 0);
    }

    /**
     * Подтвердить установку: вызывается, когда versionCode приложения стал не меньше
     * версии обновления. Нужно только для истории и для уборки старых APK.
     */
    public static void markUpdateInstalled(int versionCode) {
        if (versionCode <= 0) {
            return;
        }
        final SharedPreferences p = prefs();
        if (p.getInt(KEY_INSTALLED_VERSION, 0) >= versionCode) {
            return;
        }
        p.edit()
                .putInt(KEY_INSTALLED_VERSION, versionCode)
                .putLong(KEY_INSTALLED_AT, System.currentTimeMillis())
                .remove(KEY_INSTALL_REQUESTED)
                .apply();
    }

    /** Последняя подтверждённо установленная OTA-версия (0 — ещё не обновлялись). */
    public static int lastInstalledUpdateVersion() {
        return prefs().getInt(KEY_INSTALLED_VERSION, 0);
    }

    /**
     * Если versionCode приложения уже дорос до версии, установку которой мы запускали,
     * значит обновление реально встало — фиксируем это и прибираем APK.
     */
    public static void confirmInstallIfNeeded() {
        final int requested = installRequestedVersion();
        if (requested <= 0) {
            return;
        }
        if (isVersionInstalled(requested)) {
            markUpdateInstalled(requested);
        }
    }

    /* ============================ VPN ============================ */

    /** Включён ли сейчас VPN любого типа (системный или сторонний клиент). */
    public static boolean isVpnActive(Context context) {
        if (context == null) {
            return false;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                Network[] networks = cm.getAllNetworks();
                if (networks != null) {
                    for (Network network : networks) {
                        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                        if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return false;
    }

    /** Открыть системные настройки VPN. */
    public static void openVpnSettings(Context context) {
        try {
            Intent intent = new Intent(Settings.ACTION_VPN_SETTINGS);
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
        } catch (Throwable t) {
            try {
                Intent intent = new Intent(Settings.ACTION_SETTINGS);
                if (!(context instanceof Activity)) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
                context.startActivity(intent);
            } catch (Throwable ignore) {
            }
        }
    }

    /* ============================ Проверка обновления ============================ */

    public static void check(CheckCallback callback) {
        Utilities.globalQueue.postRunnable(() -> {
            CheckResult result = null;
            String error = null;
            try {
                result = checkSync();
            } catch (Throwable t) {
                error = t.getMessage() == null ? "connection failed" : t.getMessage();
            }
            final CheckResult r = result;
            final String e = error;
            AndroidUtilities.runOnUIThread(() -> callback.onResult(r, e));
        });
    }

    private static CheckResult checkSync() throws Exception {
        // Без VPN не ходим на сервер вообще: иначе раскрывали бы device_id и
        // версию в открытый интернет, а скачать релиз всё равно нельзя.
        if (!isVpnActive(ApplicationLoader.applicationContext)) {
            throw new IllegalStateException("включите VPN — без него проверка обновлений недоступна");
        }
        final int vc = installedVersionCode();
        final String url = BuildVars.NKGRAM_OTA_URL + "/api/v1/update?device="
                + URLEncoder.encode(deviceId(), "UTF-8") + "&vc=" + vc;
        JSONObject json = new JSONObject(httpGet(url, 15000));
        if (!json.optBoolean("ok", true)) {
            throw new IllegalStateException(json.optString("error", "server error"));
        }
        CheckResult result = new CheckResult();
        result.update = json.optBoolean("update", false);
        if (!result.update) {
            return result;
        }
        result.eligible = json.optBoolean("eligible", false);
        result.versionName = json.optString("version_name", "");
        result.versionCode = json.optInt("version_code", 0);
        result.description = json.optString("description", "");
        result.url = json.optString("url", "");
        result.image = json.optString("image", json.optString("image_url", ""));
        result.size = json.optLong("size", 0);
        result.md5 = json.optString("md5", "");
        result.apkSigner = json.optString("apk_signer", "");
        result.signature = json.optString("signature", "");
        result.signKeyId = json.optString("sign_key_id", "");
        result.wave = json.optInt("wave", 0);
        result.waveAt = json.optLong("wave_at", 0);
        result.waveSize = json.optInt("wave_size", 10);
        result.devices = json.optInt("devices", 0);
        verifySignature(result);
        return result;
    }

    /**
     * Проверить подпись манифеста и совпадение сертификата с установленным
     * приложением. Бросает исключение — значит обновление предлагать нельзя.
     */
    private static void verifySignature(CheckResult result) throws Exception {
        // Ключ на сервере мог смениться — скажем об этом прямо, а не «подпись не совпала».
        if (result.signKeyId != null && !result.signKeyId.isEmpty()
                && !result.signKeyId.equals(BuildVars.NKGRAM_OTA_SIGN_KEY_ID)) {
            throw new IllegalStateException("ключ подписи сервера не совпадает с клиентом");
        }
        result.verified = NkgramOtaSignature.verify(result.versionCode, result.versionName,
                result.size, result.md5, result.apkSigner, result.signature);
        if (!result.verified) {
            if (BuildVars.NKGRAM_OTA_REQUIRE_SIGNATURE) {
                throw new IllegalStateException(result.signature == null || result.signature.isEmpty()
                        ? "релиз не подписан сервером" : "подпись релиза не совпала");
            }
            return;
        }
        if (BuildVars.NKGRAM_OTA_REQUIRE_SIGNATURE && result.apkSigner.isEmpty()) {
            // Без отпечатка нельзя проверить, что APK собран нашим ключом.
            throw new IllegalStateException("в релизе нет отпечатка подписи APK");
        }
        // Релиз должен быть собран тем же ключом, что и установленное приложение:
        // иначе Android откажется его устанавливать, а подмена APK — это атака.
        final String installed = NkgramOtaSignature.installedSignerSha256();
        if (!result.apkSigner.isEmpty() && !installed.isEmpty()
                && !NkgramOtaSignature.isSameSigner(result.apkSigner, installed)) {
            throw new IllegalStateException("релиз подписан другим ключом");
        }
    }

    /**
     * Сверить версию и подпись с сервером без привязки к волне рассылки.
     * Используется на экране «Обновления», чтобы показать состояние подписи.
     */
    public static void checkManifest(ManifestCallback callback) {
        Utilities.globalQueue.postRunnable(() -> {
            final Manifest manifest = new Manifest();
            try {
                JSONObject json = new JSONObject(httpGet(BuildVars.NKGRAM_OTA_URL + "/api/v1/manifest", 15000));
                if (!json.optBoolean("ok", true)) {
                    throw new IllegalStateException(json.optString("error", "server error"));
                }
                manifest.update = json.optBoolean("update", false);
                if (manifest.update) {
                    manifest.versionName = json.optString("version_name", "");
                    manifest.versionCode = json.optInt("version_code", 0);
                    manifest.size = json.optLong("size", 0);
                    manifest.image = json.optString("image", json.optString("image_url", ""));
                    manifest.md5 = json.optString("md5", "");
                    manifest.apkSigner = json.optString("apk_signer", "");
                    manifest.signature = json.optString("signature", "");
                    manifest.signKeyId = json.optString("sign_key_id", "");
                    manifest.verified = NkgramOtaSignature.verify(manifest.versionCode,
                            manifest.versionName, manifest.size, manifest.md5,
                            manifest.apkSigner, manifest.signature);
                }
            } catch (Throwable t) {
                manifest.error = t.getMessage() == null ? "connection failed" : t.getMessage();
            }
            AndroidUtilities.runOnUIThread(() -> callback.onResult(manifest));
        });
    }

    /* ============================ Автопроверка после запуска ============================ */

    public static void scheduleAutoCheck(Activity activity) {
        if (activity == null) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> maybeAutoCheck(activity), AUTO_CHECK_DELAY_MS);
    }

    private static void maybeAutoCheck(Activity activity) {
        try {
            if (activity == null || activity.isFinishing()) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && activity.isDestroyed()) {
                return;
            }
            if (!UserConfig.getInstance(UserConfig.selectedAccount).isClientActivated()) {
                return;
            }
            final long now = System.currentTimeMillis();
            if (now - prefs().getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) {
                return;
            }
            check((result, error) -> {
                // Отметку времени ставим только при успешном ответе сервера:
                // иначе одна неудачная попытка (нет VPN) глушила бы проверки на 6 часов.
                if (result != null) {
                    prefs().edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply();
                }
                if (result == null || !result.update || !result.eligible) {
                    return;
                }
                // Эта версия уже установлена — ничего не предлагаем.
                if (isVersionInstalled(result.versionCode)) {
                    return;
                }
                if (prefs().getInt(KEY_DISMISSED, -1) == result.versionCode) {
                    return;
                }
                if (activity.isFinishing()) {
                    return;
                }
                new NkgramUpdateDialog(activity, result).show();
            });
        } catch (Throwable ignore) {
        }
    }

    public static void markDismissed(int versionCode) {
        prefs().edit().putInt(KEY_DISMISSED, versionCode).apply();
    }

    /* ============================ Файлы загрузки ============================ */

    /** Куда качать APK: cache/updates (этот путь прописан в provider_paths.xml). */
    public static File updatesDir() {
        File dir = new File(ApplicationLoader.applicationContext.getCacheDir(), "updates");
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static File downloadTarget(int versionCode) {
        return new File(updatesDir(), FILE_PREFIX + versionCode + FILE_SUFFIX);
    }

    /** Недокачанный файл: именно он позволяет продолжить загрузку с того же места. */
    public static File partialTarget(int versionCode) {
        return new File(updatesDir(), FILE_PREFIX + versionCode + FILE_SUFFIX + PART_SUFFIX);
    }

    /** Сколько уже скачано (до байта, без обращения к сети). */
    public static long partialSize(int versionCode) {
        File part = partialTarget(versionCode);
        return part.exists() ? part.length() : 0;
    }

    /** Удалить APK и {@code .part} этой версии. */
    public static void deleteDownloads(int versionCode) {
        if (versionCode <= 0) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        downloadTarget(versionCode).delete();
        //noinspection ResultOfMethodCallIgnored
        partialTarget(versionCode).delete();
    }

    /**
     * Убрать APK прошлых версий: после установки они занимают десятки мегабайт.
     * Файлы (и {@code .part}) текущей версии остаются.
     */
    public static void cleanupDownloads(int keepVersionCode) {
        File[] files = updatesDir().listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            String name = file.getName();
            if (name == null || !name.startsWith(FILE_PREFIX)) {
                continue;
            }
            int version = versionFromName(name);
            if (version <= 0 || version == keepVersionCode) {
                continue;
            }
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    /** Убрать всё, что осталось от прошлых релизов, включая установленные версии. */
    public static void cleanupAllDownloads() {
        File[] files = updatesDir().listFiles();
        if (files == null) {
            return;
        }
        final int installed = installedVersionCode();
        for (File file : files) {
            String name = file.getName();
            if (name == null || !name.startsWith(FILE_PREFIX)) {
                continue;
            }
            int version = versionFromName(name);
            // Всё, что не новее установленной версии, уже бесполезно.
            if (version > 0 && version <= installed) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    private static int versionFromName(String name) {
        try {
            int start = name.indexOf(FILE_PREFIX) + FILE_PREFIX.length();
            int end = name.indexOf('.', start);
            if (end < 0) {
                end = name.length();
            }
            return Integer.parseInt(name.substring(start, end));
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Подходит ли готовый файл: есть, не пустой и (если сервер дал MD5) совпадает
     * по контрольной сумме. Так мы не качаем второй раз один и тот же APK.
     */
    public static boolean isDownloadedFileReady(File file, String expectedMd5, long expectedSize) {
        if (file == null || !file.exists() || file.length() == 0) {
            return false;
        }
        if (expectedSize > 0 && file.length() != expectedSize) {
            return false;
        }
        final String expected = expectedMd5 == null ? "" : expectedMd5.trim().toLowerCase(Locale.US);
        if (expected.isEmpty()) {
            return true;
        }
        return expected.equals(md5(file).toLowerCase(Locale.US));
    }

    /* ============================ Скачивание с докачкой ============================ */

    /**
     * Загрузка APK с докачкой.
     * <p>
     * Данные пишутся в {@code <target>.part}; при следующем запуске отправляем
     * {@code Range: bytes=<размер .part>-} и продолжаем ровно с этого места.
     * Если сервер не умеет Range (ответ 200, а не 206) — честно начинаем заново,
     * чтобы не получить битый APK.
     */
    public static void download(String url, File target, DownloadSession session, ProgressCallback progress, DownloadCallback callback) {
        downloadQueue.postRunnable(() -> {
            File resultFile = null;
            String error = null;
            try {
                resultFile = downloadWithResume(url, target, session, progress);
            } catch (Throwable t) {
                error = t.getMessage() == null ? "download failed" : t.getMessage();
            }
            final File f = resultFile;
            final String e = error;
            AndroidUtilities.runOnUIThread(() -> callback.onDone(f, e));
        });
    }

    private static File downloadWithResume(String url, File target, DownloadSession session,
                                           ProgressCallback progress) throws Exception {
        final File part = new File(target.getPath() + PART_SUFFIX);
        final File dir = part.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            throw new IOException("не удалось создать папку загрузки");
        }

        int attempt = 0;
        while (true) {
            if (isCancelled(session)) {
                throw new IOException("cancelled");
            }
            long downloaded = part.exists() ? part.length() : 0;
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(60000);
                connection.setRequestProperty("Accept", "application/octet-stream");
                connection.setInstanceFollowRedirects(true);
                if (session != null) {
                    session.attach(connection);
                }
                if (downloaded > 0) {
                    connection.setRequestProperty("Range", "bytes=" + downloaded + "-");
                }
                final int code = connection.getResponseCode();

                if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
                        || code == 307 || code == 308) {
                    throw new IOException("HTTP redirect " + code);
                }
                if (code == 416 && downloaded > 0) {
                    // Сервер говорит, что качать больше нечего: .part уже полный.
                    break;
                }
                long total;
                if (code == HttpURLConnection.HTTP_PARTIAL) {
                    final long rangeStart = parseContentRangeStart(connection.getHeaderField("Content-Range"));
                    if (rangeStart >= 0 && rangeStart != downloaded) {
                        // Отдал не тот кусок, который просили — начинаем честно с нуля.
                        truncate(part);
                        throw new IOException("range mismatch");
                    }
                    final long rangeTotal = parseContentRangeTotal(connection.getHeaderField("Content-Range"));
                    final long contentLength = parseLength(connection.getHeaderField("Content-Length"));
                    if (rangeTotal > 0) {
                        total = rangeTotal;
                    } else if (contentLength >= 0) {
                        total = downloaded + contentLength;
                    } else {
                        total = -1;
                    }
                } else if (code == HttpURLConnection.HTTP_OK) {
                    if (downloaded > 0) {
                        // Range не поддерживается — перекачиваем целиком.
                        truncate(part);
                        downloaded = 0;
                    }
                    total = parseLength(connection.getHeaderField("Content-Length"));
                } else {
                    throw new IOException("HTTP " + code);
                }

                reportProgress(progress, downloaded, total);

                try (InputStream input = connection.getInputStream();
                     FileOutputStream output = new FileOutputStream(part, true)) {
                    final byte[] buffer = new byte[64 * 1024];
                    long lastReport = 0;
                    int read;
                    while ((read = input.read(buffer)) != -1) {
                        if (isCancelled(session)) {
                            throw new IOException("cancelled");
                        }
                        output.write(buffer, 0, read);
                        downloaded += read;
                        final long now = System.currentTimeMillis();
                        if (now - lastReport > 100) {
                            lastReport = now;
                            reportProgress(progress, downloaded, total);
                        }
                    }
                    output.flush();
                }

                final long partLength = part.length();
                if (total > 0 && partLength < total) {
                    throw new IOException("недокачано " + partLength + " из " + total);
                }
                if (total <= 0 && partLength == 0) {
                    throw new IOException("пустой ответ сервера");
                }
                reportProgress(progress, partLength, partLength);
                return finishDownload(part, target);
            } catch (IOException e) {
                if (isCancelled(session)) {
                    throw e;
                }
                attempt++;
                if (attempt > 3) {
                    throw e;
                }
                try {
                    Thread.sleep(600L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            } finally {
                if (session != null) {
                    session.detach(connection);
                }
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }

        // Сюда попадаем только после ответа 416: считаем, что .part уже полный.
        if (!part.exists() || part.length() == 0) {
            throw new IOException("файл не скачан");
        }
        reportProgress(progress, part.length(), part.length());
        return finishDownload(part, target);
    }

    private static File finishDownload(File part, File target) throws IOException {
        if (target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
        }
        if (!part.renameTo(target)) {
            copyFile(part, target);
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
        return target;
    }

    private static void copyFile(File from, File to) throws IOException {
        try (InputStream input = new FileInputStream(from);
             FileOutputStream output = new FileOutputStream(to)) {
            final byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            output.flush();
        }
    }

    private static void truncate(File file) {
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            raf.setLength(0);
        } catch (Throwable ignore) {
        }
    }

    private static boolean isCancelled(DownloadSession session) {
        return session != null && session.isCancelled();
    }

    private static long parseLength(String value) {
        try {
            return value == null ? -1 : Long.parseLong(value.trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Начало диапазона из заголовка вида {@code bytes 1000-9999/10000}. */
    private static long parseContentRangeStart(String value) {
        try {
            final int space = value.indexOf(' ');
            final int dash = value.indexOf('-', space + 1);
            return Long.parseLong(value.substring(space + 1, dash).trim());
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Полный размер файла из заголовка вида {@code bytes 1000-9999/10000}. */
    private static long parseContentRangeTotal(String value) {
        try {
            final int slash = value.lastIndexOf('/');
            final String total = value.substring(slash + 1).trim();
            if ("*".equals(total)) {
                return -1;
            }
            return Long.parseLong(total);
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void reportProgress(ProgressCallback progress, long done, long total) {
        if (progress == null) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> progress.onProgress(done, total));
    }

    /* ============================ Установка ============================ */

    /** Можно ли ставить APK из приложения (Android 8+: разрешение на источник). */
    public static boolean canRequestInstall(Context context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                return context.getPackageManager().canRequestPackageInstalls();
            }
        } catch (Throwable ignore) {
        }
        return true;
    }

    /** Открыть настройки «Установка из неизвестных источников» для этого приложения. */
    public static void openInstallSettings(Context context) {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
            intent.setData(Uri.parse("package:" + context.getPackageName()));
            if (!(context instanceof Activity)) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(intent);
        } catch (Throwable t) {
            try {
                Intent intent = new Intent(Settings.ACTION_SECURITY_SETTINGS);
                if (!(context instanceof Activity)) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
                context.startActivity(intent);
            } catch (Throwable ignore) {
            }
        }
    }

    /**
     * Запустить системный установщик. Перед этим запоминаем версию: когда приложение
     * перезапустится уже новой версией, {@link #confirmInstallIfNeeded()} поймёт,
     * что установка удалась, и приберёт APK.
     */
    public static void install(Context context, File apk, int versionCode) {
        markInstallRequested(versionCode);
        Uri uri = FileProvider.getUriForFile(context,
                ApplicationLoader.getApplicationId() + ".provider", apk);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    /** Старая сигнатура на случай внешних вызовов. */
    public static void install(Context context, File apk) {
        install(context, apk, 0);
    }

    /* ============================ Утилиты ============================ */

    public static String md5(File file) {
        try (InputStream input = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(String.format(Locale.US, "%02x", b));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    public static String formatBytes(long bytes) {
        if (bytes <= 0) {
            return "";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.0f КБ", bytes / 1024f);
        }
        return String.format(Locale.US, "%.1f МБ", bytes / (1024f * 1024f));
    }

    /** Скорость загрузки для подписи под прогрессом. */
    public static String formatSpeed(float bytesPerSecond) {
        if (bytesPerSecond <= 0) {
            return "";
        }
        if (bytesPerSecond < 1024f * 1024f) {
            return String.format(Locale.US, "%.0f КБ/с", bytesPerSecond / 1024f);
        }
        return String.format(Locale.US, "%.1f МБ/с", bytesPerSecond / (1024f * 1024f));
    }

    public static String formatWaveTime(long unixSeconds) {
        if (unixSeconds <= 0) {
            return "";
        }
        try {
            java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
            return format.format(new java.util.Date(unixSeconds * 1000L));
        } catch (Throwable t) {
            return "";
        }
    }

    private static String httpGet(String url, int timeoutMs) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", "NKgram-OTA/1.0");
            connection.setInstanceFollowRedirects(true);
            int code = connection.getResponseCode();
            InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String body = readStream(stream);
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code + (body.isEmpty() ? "" : ": " + body));
            }
            return body;
        } finally {
            connection.disconnect();
        }
    }

    public static String readStream(InputStream stream) throws IOException {
        if (stream == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
