package org.telegram.ui;

import android.app.Activity;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.NkgramOta;
import org.telegram.messenger.NkgramOtaDownloader;
import org.telegram.messenger.NkgramOtaSignature;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.NkgramSnakeProgress;

/**
 * NKgram: всплывающее окно обновления в Material 3.
 * <p>
 * Показывает заголовок «ОБНОВЛЕНИЕ · версия», описание от админа, состояние
 * цифровой подписи и M3-змейку загрузки. Загрузка живёт в
 * {@link NkgramOtaDownloader}: окно можно закрыть — файл продолжит качаться
 * в фоне (foreground-уведомление), а после перезапуска приложения докачка
 * пойдёт с того же места.
 * <p>
 * Показывается только когда сервер уже отдал волну этому устройству и
 * подпись релиза сошлась. Если установлена та же версия и подпись совпадает,
 * окно честно пишет «обновление не требуется».
 */
public class NkgramUpdateDialog {

    private final Activity activity;
    private final NkgramOta.CheckResult info;
    private final NkgramOtaDownloader downloader;

    private AlertDialog dialog;
    private TextView actionButton;
    private TextView statusView;
    private TextView hintView;
    private TextView vpnView;
    private NkgramSnakeProgress progressView;

    private final NkgramOtaDownloader.Listener listener = this::refreshState;

    public NkgramUpdateDialog(Activity activity, NkgramOta.CheckResult info) {
        this.activity = activity;
        this.info = info;
        this.downloader = NkgramOtaDownloader.getInstance();
    }

    public void show() {
        if (activity == null || activity.isFinishing()) {
            return;
        }

        final LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(4), dp(24), dp(4));

        final TextView header = new TextView(activity);
        header.setText(info.versionName == null || info.versionName.isEmpty()
                ? "ОБНОВЛЕНИЕ" : ("ОБНОВЛЕНИЕ · v" + info.versionName));
        header.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        header.setTypeface(AndroidUtilities.bold());
        header.setLetterSpacing(0.12f);
        header.setTextColor(NkgramM3Colors.primary());
        content.addView(header, wrap());

        final TextView title = new TextView(activity);
        title.setText("NKgram");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(NkgramM3Colors.onSurface());
        content.addView(title, wrap(0, 4, 0, 0));

        final TextView sizeView = new TextView(activity);
        sizeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        sizeView.setTextColor(NkgramM3Colors.onSurfaceVariant());
        sizeView.setText(buildSizeLine());
        content.addView(sizeView, wrap(0, 2, 0, 4));

        // Состояние подписи: главный признак того, что обновление наше.
        final TextView signatureView = new TextView(activity);
        signatureView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        signatureView.setLineSpacing(dp(2), 1f);
        signatureView.setTextColor(info.verified ? NkgramM3Colors.primary() : 0xFFE0A030);
        signatureView.setText(buildSignatureLine());
        content.addView(signatureView, wrap(0, 0, 0, 10));

        if (info.description != null && !info.description.isEmpty()) {
            final TextView description = new TextView(activity);
            description.setText(info.description);
            description.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            description.setTextColor(NkgramM3Colors.onSurface());
            description.setLineSpacing(dp(3), 1f);
            content.addView(description, wrap(0, 0, 0, 12));
        }

        vpnView = new TextView(activity);
        vpnView.setText("Для установки обновления включите VPN — без него загрузка заблокирована.");
        vpnView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        vpnView.setTextColor(0xFFE0A030);
        vpnView.setLineSpacing(dp(2), 1f);
        content.addView(vpnView, wrap(0, 0, 0, 10));

        progressView = new NkgramSnakeProgress(activity);
        content.addView(progressView, height(14, 0, 6, 0, 0));

        statusView = new TextView(activity);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        statusView.setTextColor(NkgramM3Colors.onSurfaceVariant());
        statusView.setLineSpacing(dp(2), 1f);
        content.addView(statusView, wrap(0, 8, 0, 0));

        hintView = new TextView(activity);
        hintView.setText("Загрузка идёт в фоне — окно можно закрыть.");
        hintView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        hintView.setTextColor(NkgramM3Colors.onSurfaceVariantSoft());
        hintView.setLineSpacing(dp(2), 1f);
        content.addView(hintView, wrap(0, 4, 0, 0));

        /*
         * Постер релиза: админ загружает картинку в манифест (поле {@code image}),
         * клиент качает её тем же ImageLoader'ом, что и всё остальное, и кеширует.
         * Место — ровно над кнопкой «Загрузить», как постер в окне обновления Google Play.
         */
        if (info.image != null && !info.image.isEmpty()) {
            final FrameLayout imageCard = new FrameLayout(activity);
            imageCard.setBackground(NkgramM3.shape(NkgramM3Colors.surfaceContainer(), 20));

            final BackupImageView imageView = new BackupImageView(activity);
            imageView.setRoundRadius(dp(20));
            imageView.setContentDescription("Изображение обновления");
            imageView.setImage(info.image, null, null);
            imageCard.addView(imageView, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

            content.addView(imageCard, height(150, 0, 10, 0, 12));
        }

        actionButton = new TextView(activity);
        actionButton.setText("ЗАГРУЗИТЬ");
        actionButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        actionButton.setTypeface(AndroidUtilities.bold());
        actionButton.setGravity(Gravity.CENTER);
        actionButton.setTextColor(NkgramM3Colors.onPrimary());
        actionButton.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(24), NkgramM3Colors.primary(), NkgramM3.alpha(NkgramM3Colors.primary(), 0.82f)));
        actionButton.setOnClickListener(v -> onActionClick());
        content.addView(actionButton, height(48, 0, 16, 0, 4));

        // Принять версию: загрузчик сам поймёт, что файл уже скачан или уже установлен.
        downloader.prepare(info);
        downloader.addListener(listener);
        refreshState();

        final AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setView(content);
        builder.setNegativeButton("Позже", null);
        dialog = builder.create();
        dialog.setOnDismissListener(d -> {
            downloader.removeListener(listener);
            final int state = downloader.getState();
            // Пока загрузка идёт (или файл готов), «Позже» не должно
            // отменять её насовсем: иначе авто-проверка больше не предложит версию.
            if (state != NkgramOtaDownloader.STATE_READY
                    && state != NkgramOtaDownloader.STATE_INSTALLED
                    && state != NkgramOtaDownloader.STATE_DOWNLOADING
                    && state != NkgramOtaDownloader.STATE_VERIFYING) {
                NkgramOta.markDismissed(info.versionCode);
            }
        });
        dialog.show();
        animateIn(content);
    }

    /** Всплывающее окно: лёгкий подъём и масштаб, как у M3 bottom sheet. */
    private void animateIn(View content) {
        if (content == null || !NkgramM3.animationsEnabled()) {
            return;
        }
        content.setAlpha(0f);
        content.setScaleX(0.92f);
        content.setScaleY(0.92f);
        content.setTranslationY(dp(18));
        content.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(260)
                .setInterpolator(NkgramM3.emphasizedDecelerate())
                .start();
    }

    /* ============================ Состояния ============================ */

    private void refreshState() {
        if (statusView == null || actionButton == null) {
            return;
        }
        final int state = downloader.getState();
        statusView.setText(buildStatusLine());

        final boolean vpn = NkgramOta.isVpnActive(activity);
        if (vpnView != null) {
            // VPN предупреждаем только там, где он реально мешает: до старта
            // или после паузы/ошибки именно из-за VPN.
            final boolean showVpn = !vpn && (state == NkgramOtaDownloader.STATE_IDLE
                    || state == NkgramOtaDownloader.STATE_PAUSED
                    || (state == NkgramOtaDownloader.STATE_ERROR
                    && "vpn".equals(downloader.getError())));
            vpnView.setVisibility(showVpn ? View.VISIBLE : View.GONE);
        }

        if (progressView != null) {
            progressView.setVisibility(state == NkgramOtaDownloader.STATE_INSTALLED ? View.GONE : View.VISIBLE);
        }
        if (hintView != null) {
            hintView.setVisibility(state == NkgramOtaDownloader.STATE_DOWNLOADING
                    || state == NkgramOtaDownloader.STATE_VERIFYING ? View.VISIBLE : View.GONE);
        }

        float progress = downloader.getProgress();
        if (progress < 0f) {
            progress = 0f;
        }
        switch (state) {
            case NkgramOtaDownloader.STATE_DOWNLOADING:
                progressView.setState(NkgramSnakeProgress.STATE_ACTIVE);
                progressView.setIndeterminate(downloader.getTotal() <= 0);
                progressView.setProgress(progress, true);
                actionButton.setText("ПАУЗА");
                break;
            case NkgramOtaDownloader.STATE_VERIFYING:
                progressView.setState(NkgramSnakeProgress.STATE_ACTIVE);
                progressView.setIndeterminate(true);
                actionButton.setText("ПРОВЕРКА…");
                break;
            case NkgramOtaDownloader.STATE_PAUSED:
                progressView.setState(NkgramSnakeProgress.STATE_PAUSED);
                progressView.setIndeterminate(false);
                progressView.setProgress(progress, false);
                actionButton.setText(downloader.getPercent() > 0 ? "ПРОДОЛЖИТЬ" : "ЗАГРУЗИТЬ");
                break;
            case NkgramOtaDownloader.STATE_READY:
                progressView.setState(NkgramSnakeProgress.STATE_COMPLETE);
                progressView.setIndeterminate(false);
                progressView.setProgress(1f, true);
                actionButton.setText("УСТАНОВИТЬ");
                break;
            case NkgramOtaDownloader.STATE_ERROR:
                progressView.setState(NkgramSnakeProgress.STATE_ERROR);
                progressView.setIndeterminate(false);
                progressView.setProgress(progress, false);
                actionButton.setText("ПОВТОРИТЬ");
                break;
            case NkgramOtaDownloader.STATE_INSTALLED:
                actionButton.setText("ЗАКРЫТЬ");
                break;
            default:
                progressView.setState(NkgramSnakeProgress.STATE_IDLE);
                progressView.setIndeterminate(false);
                progressView.setProgress(0f, false);
                actionButton.setText("ЗАГРУЗИТЬ");
                break;
        }
        final boolean busy = state == NkgramOtaDownloader.STATE_VERIFYING;
        actionButton.setEnabled(!busy);
        actionButton.setAlpha(busy ? 0.6f : 1f);
    }

    private String buildSignatureLine() {
        if (!info.verified) {
            return "Подпись релиза не подтверждена — установка отключена";
        }
        final StringBuilder sb = new StringBuilder("Подпись подтверждена");
        final String keyId = info.signKeyId == null || info.signKeyId.isEmpty()
                ? BuildVars.NKGRAM_OTA_SIGN_KEY_ID : info.signKeyId;
        if (!keyId.isEmpty()) {
            sb.append(" · ").append(keyId);
        }
        final String fingerprint = NkgramOtaSignature.shortFingerprint(info.apkSigner);
        if (!fingerprint.isEmpty()) {
            sb.append(" · ").append(fingerprint);
        }
        return sb.toString();
    }

    private String buildSizeLine() {
        final StringBuilder sb = new StringBuilder();
        if (info.size > 0) {
            sb.append(NkgramOta.formatBytes(info.size));
        }
        if (info.waveSize > 0) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append("волна ").append(info.wave + 1);
            if (info.devices > 0) {
                sb.append(" из ").append((info.devices + info.waveSize - 1) / info.waveSize);
            }
            sb.append(", по ").append(info.waveSize).append(" чел.");
        }
        return sb.toString();
    }

    private String buildStatusLine() {
        final int state = downloader.getState();
        final int percent = downloader.getPercent();
        final String total = NkgramOta.formatBytes(downloader.getTotal());
        final String done = NkgramOta.formatBytes(downloader.getDownloaded());
        final String speed = NkgramOta.formatSpeed(downloader.getSpeed());
        switch (state) {
            case NkgramOtaDownloader.STATE_DOWNLOADING: {
                final StringBuilder sb = new StringBuilder("Загрузка");
                if (percent >= 0) {
                    sb.append(" · ").append(percent).append('%');
                }
                if (!done.isEmpty() && !total.isEmpty()) {
                    sb.append(" · ").append(done).append(" из ").append(total);
                }
                if (!speed.isEmpty()) {
                    sb.append(" · ").append(speed);
                }
                return sb.toString();
            }
            case NkgramOtaDownloader.STATE_PAUSED: {
                if (percent > 0) {
                    return "Приостановлено · " + percent + "%"
                            + (!done.isEmpty() && !total.isEmpty() ? " · " + done + " из " + total : "");
                }
                return total.isEmpty() ? "Готово к загрузке" : "Готово к загрузке · " + total;
            }
            case NkgramOtaDownloader.STATE_VERIFYING:
                return "Проверка файла…";
            case NkgramOtaDownloader.STATE_READY:
                return total.isEmpty() ? "Готово к установке" : "Готово к установке · " + total;
            case NkgramOtaDownloader.STATE_ERROR: {
                final String error = downloader.getError();
                if ("checksum".equals(error)) {
                    return "Файл повреждён (не сошлась контрольная сумма). Попробуйте ещё раз.";
                }
                if ("signature".equals(error)) {
                    return "APK подписан не нашим ключом — установка заблокирована.";
                }
                if ("vpn".equals(error)) {
                    return "Для загрузки нужен VPN.";
                }
                return error == null || error.isEmpty() ? "Ошибка загрузки" : "Ошибка загрузки: " + error;
            }
            case NkgramOtaDownloader.STATE_INSTALLED:
                return "Обновление не требуется — установлена последняя версия";
            default:
                return total.isEmpty() ? "Готово к загрузке" : "Готово к загрузке · " + total;
        }
    }

    /* ============================ Действия ============================ */

    private void onActionClick() {
        final int state = downloader.getState();
        if (state == NkgramOtaDownloader.STATE_INSTALLED) {
            if (dialog != null) {
                dialog.dismiss();
            }
            return;
        }
        if (state == NkgramOtaDownloader.STATE_READY) {
            install();
            return;
        }
        if (state == NkgramOtaDownloader.STATE_DOWNLOADING) {
            downloader.pause();
            return;
        }
        if (state == NkgramOtaDownloader.STATE_VERIFYING) {
            return;
        }
        if (!NkgramOta.isVpnActive(activity)) {
            showVpnWarning();
            return;
        }
        if (state == NkgramOtaDownloader.STATE_ERROR) {
            downloader.retry();
        } else {
            downloader.start(true);
        }
    }

    private void showVpnWarning() {
        final AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("Нужен VPN");
        builder.setMessage("Обновления NKgram скачиваются только при включённом VPN. "
                + "Включите VPN и нажмите «Загрузить» ещё раз.");
        builder.setPositiveButton("Открыть VPN", (d, w) -> NkgramOta.openVpnSettings(activity));
        builder.setNegativeButton("Отмена", null);
        builder.show();
    }

    private void install() {
        // Установку VPN-ом не ограничиваем: файл уже скачан, локальная
        // установка не ходит в сеть. VPN нужен был только для загрузки.
        if (BuildVars.NKGRAM_OTA_REQUIRE_SIGNATURE && !info.verified) {
            showSignatureBlocked();
            return;
        }
        if (!NkgramOta.canRequestInstall(activity)) {
            showInstallPermission();
            return;
        }
        if (downloader.install(activity) && dialog != null) {
            dialog.dismiss();
        }
    }

    private void showInstallPermission() {
        final AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("Разрешение на установку");
        builder.setMessage("Чтобы установить обновление, разрешите NKgram установку приложений "
                + "в настройках Android.");
        builder.setPositiveButton("Открыть настройки", (d, w) -> NkgramOta.openInstallSettings(activity));
        builder.setNegativeButton("Отмена", null);
        builder.show();
    }

    /** Страховка на случай, если в сборке отключён обязательный контроль подписи. */
    private void showSignatureBlocked() {
        final AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("Подпись не подтверждена");
        builder.setMessage("Приложение не смогло подтвердить цифровую подпись релиза, "
                + "поэтому установка заблокирована. Проверьте обновление ещё раз.");
        builder.setPositiveButton("Закрыть", null);
        builder.show();
    }

    /* ============================ Layout helpers ============================ */

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private static LinearLayout.LayoutParams wrap(int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams params = wrap();
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return params;
    }

    private static LinearLayout.LayoutParams height(int heightDp, int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(heightDp));
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return params;
    }
}
