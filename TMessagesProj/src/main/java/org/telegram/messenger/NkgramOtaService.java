package org.telegram.messenger;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import org.telegram.ui.LaunchActivity;

/**
 * NKgram: foreground-сервис загрузки OTA-обновления.
 * <p>
 * Нужен ровно для одного: пока идёт загрузка, процесс не должен быть убит, а
 * пользователь должен видеть прогресс и уметь поставить его на паузу из шторки.
 * Сама сеть живёт в {@link NkgramOtaDownloader} — сервис только держит foreground
 * и рисует уведомление, поэтому пауза/резюме и экраны работают и без него.
 * <p>
 * После перезапуска процесса системой ({@code intent == null}) сервис просит
 * загрузчик продолжить с сохранённого {@code .part}.
 */
public class NkgramOtaService extends Service implements NkgramOtaDownloader.Listener {

    public static final String ACTION_START = "org.telegram.messenger.NkgramOtaService.START";
    public static final String ACTION_PAUSE = "org.telegram.messenger.NkgramOtaService.PAUSE";

    /** Открыть экран «Обновления» по нажатию на уведомление. */
    public static final String EXTRA_OTA_SCREEN = "nkgram_ota_screen";

    private static final int ID_PROGRESS = 7;
    private static final int ID_READY = 8;
    private static final int ID_ERROR = 9;

    /** Не чаще двух обновлений в секунду: прогресс приходит каждые ~100 мс. */
    private static final long NOTIFICATION_UPDATE_INTERVAL_MS = 500;

    private NotificationCompat.Builder builder;
    private boolean foregroundStarted;
    private long lastNotifyTime;
    private int lastNotifiedState = -1;
    private int lastPermille = -1;
    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        NkgramOtaDownloader.getInstance().addListener(this);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /* ============================ Запуск / остановка ============================ */

    public static void start(Context context) {
        if (context == null) {
            return;
        }
        try {
            final Intent intent = new Intent(context, NkgramOtaService.class).setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable t) {
            // Android 12+ может запретить старт FGS из фона: загрузка всё равно
            // продолжится, пока жив процесс, — просто без уведомления.
            FileLog.e(t);
        }
    }

    public static void stop(Context context) {
        if (context == null) {
            return;
        }
        try {
            context.stopService(new Intent(context, NkgramOtaService.class));
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    /** Убрать все уведомления обновления (например, перед установкой). */
    public static void cancelNotifications(Context context) {
        if (context == null) {
            return;
        }
        try {
            final NotificationManagerCompat manager = NotificationManagerCompat.from(context);
            manager.cancel(ID_PROGRESS);
            manager.cancel(ID_READY);
            manager.cancel(ID_ERROR);
        } catch (Throwable ignore) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationsController.checkOtherNotificationsChannel();

        final String action = intent != null ? intent.getAction() : null;
        if (ACTION_PAUSE.equals(action)) {
            NkgramOtaDownloader.getInstance().pause();
            stopForegroundSafe();
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureForeground();

        // intent == null — сервис подняли после смерти процесса. Продолжаем то,
        // что не успели докачать.
        if (intent == null) {
            NkgramOtaDownloader.getInstance().resumeIfNeeded();
        }
        final NkgramOtaDownloader downloader = NkgramOtaDownloader.getInstance();
        final int downloadState = downloader.getState();
        if (downloadState != NkgramOtaDownloader.STATE_DOWNLOADING
                && downloadState != NkgramOtaDownloader.STATE_VERIFYING) {
            // Качать нечего — не держим foreground и уведомление зря.
            cancelProgressNotification();
            stopSelf();
            return START_NOT_STICKY;
        }
        updateNotification();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        NkgramOtaDownloader.getInstance().removeListener(this);
        stopForegroundSafe();
        releaseWakeLock();
        try {
            NotificationManagerCompat.from(this).cancel(ID_PROGRESS);
        } catch (Throwable ignore) {
        }
        builder = null;
        super.onDestroy();
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        // Лимит dataSync исчерпан (Android 15+): сервис обязан остановиться.
        FileLog.d("NkgramOtaService timeout, type = " + fgsType);
        NkgramOtaDownloader.getInstance().pause();
        stopForegroundSafe();
        stopSelf();
    }

    /* ============================ Состояние загрузки ============================ */

    @Override
    public void onOtaDownloadChanged() {
        final NkgramOtaDownloader downloader = NkgramOtaDownloader.getInstance();
        switch (downloader.getState()) {
            case NkgramOtaDownloader.STATE_DOWNLOADING:
            case NkgramOtaDownloader.STATE_VERIFYING:
                ensureForeground();
                updateNotification();
                break;
            case NkgramOtaDownloader.STATE_READY:
                cancelProgressNotification();
                postReadyNotification(downloader);
                stopSelf();
                break;
            case NkgramOtaDownloader.STATE_ERROR:
                cancelProgressNotification();
                postErrorNotification(downloader);
                stopSelf();
                break;
            default:
                cancelProgressNotification();
                stopSelf();
                break;
        }
    }

    private void ensureForeground() {
        if (foregroundStarted) {
            return;
        }
        try {
            startForeground(ID_PROGRESS, buildProgressNotification().build());
            foregroundStarted = true;
            acquireWakeLock();
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    /**
     * Держим CPU, пока качаем: foreground-сервис сам по себе не мешает устройству
     * уйти в сон, а загрузка на 50 МБ иначе легко замирает до следующего включения экрана.
     */
    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                final PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm == null) {
                    return;
                }
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "nkgram:ota_download");
                wakeLock.setReferenceCounted(false);
            }
            if (!wakeLock.isHeld()) {
                wakeLock.acquire(15 * 60 * 1000L);
            }
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignore) {
        }
        wakeLock = null;
    }

    private void stopForegroundSafe() {
        if (!foregroundStarted) {
            return;
        }
        foregroundStarted = false;
        try {
            stopForeground(true);
        } catch (Throwable ignore) {
        }
        releaseWakeLock();
    }

    private void cancelProgressNotification() {
        stopForegroundSafe();
        try {
            NotificationManagerCompat.from(this).cancel(ID_PROGRESS);
        } catch (Throwable ignore) {
        }
    }

    /* ============================ Уведомления ============================ */

    private NotificationCompat.Builder baseBuilder() {
        if (builder == null) {
            NotificationsController.checkOtherNotificationsChannel();
            builder = new NotificationCompat.Builder(this, NotificationsController.OTHER_NOTIFICATIONS_CHANNEL);
            builder.setSmallIcon(android.R.drawable.stat_sys_download);
            builder.setChannelId(NotificationsController.OTHER_NOTIFICATIONS_CHANNEL);
            builder.setContentTitle("Обновление NKgram");
            builder.setOnlyAlertOnce(true);
            builder.setShowWhen(false);
            builder.setSilent(true);
            builder.setPriority(NotificationCompat.PRIORITY_LOW);
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC);
            builder.setCategory(NotificationCompat.CATEGORY_PROGRESS);
        }
        return builder;
    }

    private NotificationCompat.Builder buildProgressNotification() {
        final NkgramOtaDownloader downloader = NkgramOtaDownloader.getInstance();
        final NotificationCompat.Builder b = baseBuilder();
        b.setSmallIcon(android.R.drawable.stat_sys_download);
        b.setContentTitle("Обновление NKgram");
        b.setContentText(progressText(downloader));
        b.setContentIntent(openOtaScreenIntent());
        b.setOngoing(true);
        b.setProgress(0, 0, false);
        b.clearActions();
        b.addAction(0, "Пауза", pauseIntent());
        applyProgress(b, downloader);
        return b;
    }

    private void updateNotification() {
        if (!foregroundStarted) {
            return;
        }
        final NkgramOtaDownloader downloader = NkgramOtaDownloader.getInstance();
        final long now = SystemClock.elapsedRealtime();
        final int state = downloader.getState();
        if (state == lastNotifiedState && now - lastNotifyTime < NOTIFICATION_UPDATE_INTERVAL_MS) {
            return;
        }
        lastNotifyTime = now;
        lastNotifiedState = state;
        acquireWakeLock();
        try {
            final NotificationCompat.Builder b = baseBuilder();
            b.setSmallIcon(android.R.drawable.stat_sys_download);
            b.setContentTitle("Обновление NKgram");
            b.setContentText(progressText(downloader));
            b.setContentIntent(openOtaScreenIntent());
            b.setOngoing(true);
            b.clearActions();
            b.addAction(0, "Пауза", pauseIntent());
            applyProgress(b, downloader);
            NotificationManagerCompat.from(this).notify(ID_PROGRESS, b.build());
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private void applyProgress(NotificationCompat.Builder b, NkgramOtaDownloader downloader) {
        if (downloader.getState() == NkgramOtaDownloader.STATE_VERIFYING) {
            b.setProgress(0, 0, true);
            lastPermille = -1;
            return;
        }
        final long total = downloader.getTotal();
        if (total <= 0) {
            b.setProgress(0, 0, true);
            lastPermille = -1;
            return;
        }
        final int permille = (int) Math.min(1000, Math.max(0, downloader.getDownloaded() * 1000L / total));
        b.setProgress(1000, permille, false);
        lastPermille = permille;
    }

    private String progressText(NkgramOtaDownloader downloader) {
        if (downloader.getState() == NkgramOtaDownloader.STATE_VERIFYING) {
            return "Проверка файла…";
        }
        final long done = downloader.getDownloaded();
        final long total = downloader.getTotal();
        final int percent = downloader.getPercent();
        final StringBuilder text = new StringBuilder("Загрузка");
        if (percent >= 0) {
            text.append(" · ").append(percent).append('%');
        }
        final String doneText = NkgramOta.formatBytes(done);
        final String totalText = NkgramOta.formatBytes(total);
        if (!doneText.isEmpty() && !totalText.isEmpty()) {
            text.append(" · ").append(doneText).append(" из ").append(totalText);
        }
        final String speed = NkgramOta.formatSpeed(downloader.getSpeed());
        if (!speed.isEmpty()) {
            text.append(" · ").append(speed);
        }
        return text.toString();
    }

    private void postReadyNotification(NkgramOtaDownloader downloader) {
        try {
            final NkgramOta.CheckResult info = downloader.getInfo();
            final String version = info == null || info.versionName == null || info.versionName.isEmpty()
                    ? "" : " v" + info.versionName;
            final NotificationCompat.Builder b = new NotificationCompat.Builder(this, NotificationsController.OTHER_NOTIFICATIONS_CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Обновление NKgram" + version)
                    .setContentText("Загружено — нажмите, чтобы установить")
                    .setContentIntent(openOtaScreenIntent())
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .addAction(0, "Открыть", openOtaScreenIntent());
            NotificationManagerCompat.from(this).notify(ID_READY, b.build());
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private void postErrorNotification(NkgramOtaDownloader downloader) {
        try {
            final String error = downloader.getError();
            final String text = error == null || error.isEmpty()
                    ? "Не удалось скачать обновление"
                    : "Не удалось скачать обновление: " + error;
            final NotificationCompat.Builder b = new NotificationCompat.Builder(this, NotificationsController.OTHER_NOTIFICATIONS_CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle("Обновление NKgram")
                    .setContentText(text)
                    .setContentIntent(openOtaScreenIntent())
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC);
            NotificationManagerCompat.from(this).notify(ID_ERROR, b.build());
        } catch (Throwable t) {
            FileLog.e(t);
        }
    }

    private PendingIntent openOtaScreenIntent() {
        final Intent intent = new Intent(this, LaunchActivity.class)
                .putExtra(EXTRA_OTA_SCREEN, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(this, 0, intent, flags);
    }

    private PendingIntent pauseIntent() {
        final Intent intent = new Intent(this, NkgramOtaService.class).setAction(ACTION_PAUSE);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getService(this, 1, intent, flags);
    }
}
