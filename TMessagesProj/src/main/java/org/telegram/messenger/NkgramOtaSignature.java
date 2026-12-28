package org.telegram.messenger;

import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * NKgram: цифровая подпись OTA-релиза.
 * <p>
 * Сервер подписывает манифест релиза HMAC-SHA256 и отдаёт его вместе с версией.
 * Манифест включает всё, что важно для установки:
 * <ul>
 *     <li>{@code version_code} и {@code version_name} — чтобы нельзя было подменить версию;</li>
 *     <li>размер и MD5 APK — чтобы нельзя было подменить файл;</li>
 *     <li>SHA-256 сертификата подписи APK — чтобы файл был собран именно нашим ключом.</li>
 * </ul>
 * Приложение проверяет подпись дважды: перед показом окна обновления
 * ({@link NkgramOta}) и после скачивания, уже по самому APK
 * ({@link NkgramOtaSignature#apkSignerSha256(File)}). Второй раз важнее: он
 * ловит подмену файла даже при валидном ответе сервера.
 * <p>
 * Формат манифеста обязан совпадать с {@code release_manifest()} в
 * {@code SERVERSCRIPTS/app.py}.
 */
public final class NkgramOtaSignature {

    /** Версия формата манифеста; менять одновременно с сервером. */
    public static final String MANIFEST_VERSION = "nkgram-ota-v1";

    private NkgramOtaSignature() {
    }

    /**
     * Кэш отпечатков "путь:размер:время" -> sha256. Разбор APK не бесплатный,
     * а загрузчик спрашивает отпечаток на каждом восстановлении состояния.
     */
    private static final Map<String, String> SIGNER_CACHE = new ConcurrentHashMap<>();

    /** Что удалось прочитать из APK: версия и отпечаток сертификата подписи. */
    public static class ApkInfo {
        public boolean valid;
        public String versionName = "";
        public long versionCode;
        public String signerSha256 = "";
        public String error = "";
    }

    /* ============================ Манифест ============================ */

    /**
     * Каноническая строка манифеста. Каждое поле — отдельная строка, без
     * завершающего перевода; md5 и отпечаток — в нижнем регистре.
     */
    public static String canonical(int versionCode, String versionName, long size, String md5, String apkSigner) {
        return MANIFEST_VERSION + "\n"
                + versionCode + "\n"
                + (versionName == null ? "" : versionName.trim()) + "\n"
                + size + "\n"
                + lower(md5) + "\n"
                + lower(apkSigner);
    }

    /** Проверить HMAC-SHA256 подпись манифеста. */
    public static boolean verify(int versionCode, String versionName, long size, String md5,
                                 String apkSigner, String signatureHex) {
        final String expected = lower(signatureHex);
        if (expected.isEmpty()) {
            return false;
        }
        final String actual = hmacSha256Hex(canonical(versionCode, versionName, size, md5, apkSigner));
        return constantTimeEquals(expected, actual);
    }

    /** HMAC-SHA256 манифеста в hex. */
    public static String hmacSha256Hex(String data) {
        try {
            final Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hexToBytes(BuildVars.NKGRAM_OTA_SIGN_KEY), "HmacSHA256"));
            return bytesToHex(mac.doFinal(data.getBytes("UTF-8")));
        } catch (Throwable t) {
            FileLog.e(t);
            return "";
        }
    }

    /* ============================ Сертификат APK ============================ */

    /**
     * SHA-256 сертификата подписи установленного приложения. Это «наша»
     * подпись: релиз на сервере обязан быть подписан тем же ключом, иначе
     * Android всё равно откажется устанавливать обновление.
     */
    public static String installedSignerSha256() {
        try {
            final PackageManager pm = ApplicationLoader.applicationContext.getPackageManager();
            final PackageInfo info = pm.getPackageInfo(
                    ApplicationLoader.applicationContext.getPackageName(), signerFlags());
            return signerSha256(info);
        } catch (Throwable t) {
            return "";
        }
    }

    /** SHA-256 сертификата подписи APK-файла (без установки). */
    public static String apkSignerSha256(File apk) {
        if (apk == null || !apk.exists()) {
            return "";
        }
        final String key = apk.getAbsolutePath() + ":" + apk.length() + ":" + apk.lastModified();
        final String cached = SIGNER_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        final String signer = inspectApk(apk).signerSha256;
        if (!signer.isEmpty()) {
            if (SIGNER_CACHE.size() > 32) {
                SIGNER_CACHE.clear();
            }
            SIGNER_CACHE.put(key, signer);
        }
        return signer;
    }

    /**
     * Прочитать versionName, versionCode и отпечаток сертификата прямо из APK.
     * Админ-панель использует это, чтобы не вводить версию руками.
     */
    public static ApkInfo inspectApk(File apk) {
        final ApkInfo result = new ApkInfo();
        if (apk == null || !apk.exists()) {
            result.error = "file missing";
            return result;
        }
        try {
            final PackageManager pm = ApplicationLoader.applicationContext.getPackageManager();
            final PackageInfo info = pm.getPackageArchiveInfo(apk.getAbsolutePath(), signerFlags());
            if (info == null) {
                result.error = "not an apk";
                return result;
            }
            result.versionName = info.versionName == null ? "" : info.versionName;
            result.versionCode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    ? info.getLongVersionCode() : info.versionCode;
            result.signerSha256 = signerSha256(info);
            result.valid = true;
        } catch (Throwable t) {
            FileLog.e(t);
            result.error = t.getMessage() == null ? "inspect failed" : t.getMessage();
        }
        return result;
    }

    private static int signerFlags() {
        // Оба флага вместе: на API 28+ основной источник — signingInfo, но
        // signatures остаётся запасным для APK без v3-подписи.
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SIGNATURES
                : PackageManager.GET_SIGNATURES;
    }

    private static String signerSha256(PackageInfo info) {
        Signature[] signatures = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.signingInfo != null) {
            signatures = info.signingInfo.hasMultipleSigners()
                    ? info.signingInfo.getApkContentsSigners()
                    : info.signingInfo.getSigningCertificateHistory();
        }
        if (signatures == null || signatures.length == 0) {
            signatures = info.signatures;
        }
        if (signatures == null || signatures.length == 0) {
            return "";
        }
        // Для APK с несколькими подписантами отпечаток считается по первому:
        // в наших сборках подписант всегда один.
        return bytesToHex(sha256(signatures[0].toByteArray()));
    }

    /** Совпадают ли два отпечатка (пустая строка — «неизвестно», не совпадает). */
    public static boolean isSameSigner(String first, String second) {
        final String a = lower(first);
        final String b = lower(second);
        return !a.isEmpty() && a.equals(b);
    }

    /** Короткий отпечаток для интерфейса: AB12CD34…WXYZ. */
    public static String shortFingerprint(String hex) {
        final String value = lower(hex);
        if (value.isEmpty()) {
            return "";
        }
        final int length = value.length();
        if (length <= 16) {
            return value.toUpperCase(Locale.US);
        }
        return (value.substring(0, 8) + "…" + value.substring(length - 4)).toUpperCase(Locale.US);
    }

    /* ============================ Утилиты ============================ */

    public static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (Throwable t) {
            FileLog.e(t);
            return new byte[0];
        }
    }

    public static String bytesToHex(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        final StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.US, "%02x", b));
        }
        return sb.toString();
    }

    private static byte[] hexToBytes(String hex) {
        final String raw = hex == null ? "" : hex.trim();
        // Пробелы внутри hex сервер (bytes.fromhex) игнорирует — повторяем это,
        // чтобы ключ нельзя было задать с пробелами только на одной стороне.
        final String compact = raw.replaceAll("\\s+", "");
        if (compact.isEmpty() || (compact.length() & 1) != 0) {
            return raw.getBytes(StandardCharsets.UTF_8);
        }
        final byte[] out = new byte[compact.length() / 2];
        for (int i = 0; i < out.length; i++) {
            final int hi = Character.digit(compact.charAt(i * 2), 16);
            final int lo = Character.digit(compact.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                // Не hex — ключ задан строкой; это должно совпадать с сервером
                // (там _sign_key() берёт строку как есть).
                return raw.getBytes(StandardCharsets.UTF_8);
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    private static String lower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.US);
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a.length() != b.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < a.length(); i++) {
            diff |= a.charAt(i) ^ b.charAt(i);
        }
        return diff == 0;
    }
}
