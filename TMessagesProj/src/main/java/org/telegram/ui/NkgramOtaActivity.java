package org.telegram.ui;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NkgramOta;
import org.telegram.messenger.NkgramOtaDownloader;
import org.telegram.messenger.NkgramOtaSignature;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramCircularProgress;
import org.telegram.ui.Components.NkgramSnakeProgress;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * NKgram: экран «Обновления».
 * <p>
 * Две роли в одном месте:
 * <ul>
 *     <li>пользователь — видит установленную версию и может проверить обновление вручную;</li>
 *     <li>админ (после пароля) — загружает APK на сервер: версия и отпечаток
 *     подписи считываются из самого APK, описание и расписание волн задаёт он:
 *     первая волна через N минут, дальше по 10 человек с выбранным интервалом.</li>
 * </ul>
 * Пароль проверяется и здесь (чтобы экран не открывался зря), и на сервере
 * (заголовок {@code X-Admin-Password}) — без него API ничего не принимает.
 * Сервер сам подписывает манифест релиза, поэтому цифры версии не надо
 * подбирать вручную.
 */
public class NkgramOtaActivity extends NKgramSettingsBase {

    private static final int REQ_PICK_APK = 7801;
    /** Выбор картинки обновления (постер над кнопкой «Загрузить»). */
    private static final int REQ_PICK_POSTER = 7802;

    /** Разблокировано ли админ-меню в текущей сессии. */
    private static boolean sAdminUnlocked;
    /** Пароль сессии: нужен для запросов к админ-API. */
    private static String sAdminPassword = "";

    /* ==== Доступ для других админ-экранов (значки) ==== */

    public static boolean isAdminUnlocked() {
        return sAdminUnlocked;
    }

    public static String adminPassword() {
        return sAdminPassword == null ? "" : sAdminPassword;
    }

    private EditText versionNameInput;
    private EditText versionCodeInput;
    private EditText descriptionInput;
    private EditText waveSizeInput;
    private EditText waveIntervalInput;
    private EditText firstWaveInput;

    private ValueRow apkRow;
    private ValueRow statusRow;

    private TextView downloadStatus;
    private TextView downloadSubtitle;
    private TextView downloadAction;
    private NkgramSnakeProgress downloadProgress;
    /** M3 segmented circular: показывается, пока проверяется подпись APK. */
    private NkgramCircularProgress verifyProgress;

    private final NkgramOtaDownloader.Listener downloadListener = this::refreshDownloadCard;

    private Uri pickedApkUri;
    private String pickedApkName;
    /** Приватная копия выбранного APK: из неё читаем версию и подпись. */
    private File pickedApkFile;
    private String pickedApkSigner = "";
    /** Картинка обновления: необязательна, показывается над кнопкой «Загрузить». */
    private Uri pickedPosterUri;
    private String pickedPosterName;
    private ValueRow posterRow;
    private int lastReleaseId;

    @Override
    public android.view.View createView(android.content.Context context) {
        buildSettingsView(context, "Обновления");

        addHeader("Версия");
        addInfo("Установлено: NKgram " + BuildVars.BUILD_VERSION_STRING
                + " · код " + NkgramOta.installedVersionCode());

        addDownloadCard();

        addSettingsCell("Проверить обновления", "вручную", this::manualCheck);
        addInfo("Версия и отпечаток подписи определяются автоматически по выбранному APK: "
                + "цифры вручную менять не нужно. Сервер подписывает релиз, а приложение "
                + "проверяет подпись и её совпадение с установленным ключом. Если версия та же "
                + "и подпись сходится, приложение пишет «обновление не требуется». "
                + "Скачивание — только при включённом VPN.");

        addHeader("Администрирование");

        if (!sAdminUnlocked) {
            addSettingsCell("Войти в админ-панель", "пароль", this::askPassword);
            addInfo("Здесь можно загрузить APK на сервер, указать версию и описание, "
                    + "задать время первой волны рассылки. Каждая волна — 10 человек, "
                    + "остальные получают обновление по расписанию.");
        } else {
            buildAdminSection();
        }

        return fragmentView;
    }

    /* ============================ Админ-форма ============================ */

    private void buildAdminSection() {
        addInfo("Выберите APK — версия и отпечаток сертификата подтянутся сами. "
                + "Файл должен быть подписан тем же ключом, что и установленное приложение, "
                + "иначе Android не даст обновить приложение.");

        versionNameInput = addInput("Версия (определится из APK)", "", false, false);
        versionCodeInput = addInput("versionCode (определится из APK)",
                String.valueOf(NkgramOta.installedVersionCode() + 1), true, false);
        /*
         * NKgram: черновик «Что нового» сразу с текстом этой сборки — админу остаётся
         * проверить и, если нужно, поправить. Он же показывается в окне обновления.
         */
        descriptionInput = addInput("Что нового в этой версии",
                "• NKgram вместо Telegram: свой вордмарк над историями, переименованные служебные аккаунты "
                        + "и подмена бренда в строках с сервера; ссылки telegram.org и t.me рабочие.\n"
                        + "• Стекло V2: превью меню в «Эффектах» собрано настоящим движком, ползунки "
                        + "преломления, отражения и кромки двигают его сразу, широкий блик убран.\n"
                        + "• Формы аватаров: вращение без просадок, в профиле форма не обрезается кругом, "
                        + "кольцо историй идёт точно по контуру.",
                false, true);
        waveSizeInput = addInput("Размер волны, человек", "10", true, false);
        waveIntervalInput = addInput("Интервал между волнами, минут", "60", true, false);
        firstWaveInput = addInput("Первая волна через, минут (0 — сразу)", "0", true, false);

        apkRow = addSettingsCell("APK-файл", "не выбран", this::pickApk);
        posterRow = addSettingsCell("Картинка обновления", "не выбрана", this::pickPoster);
        addSettingsCell("Опубликовать обновление", "загрузить на сервер", this::confirmUpload);

        statusRow = addSettingsCell("Статус релиза", "обновить", this::loadStatus);
        addSettingsCell("Остановить рассылку", "выключить активный релиз", () -> setActive(false));
        addSettingsCell("Возобновить рассылку", "включить активный релиз", () -> setActive(true));
        addSettingsCell("Удалить релиз", "с сервера и из списка", this::confirmDelete);

        // Значки живут рядом с обновлениями: тот же пароль, тот же сервер.
        addSettingsCell("Значки", "выдать значок по username",
                () -> presentFragment(new NkgramBadgesActivity()));

        // Логи вылетов — там же: пользователь присылает отчёт сам, админ читает и комментирует.
        addSettingsCell("Логи вылетов", "кто упал и почему · комментарий",
                () -> presentFragment(new NkgramCrashLogsActivity()));

        loadStatus();
    }

    private void askPassword() {
        if (getParentActivity() == null) {
            return;
        }
        final EditText input = new EditText(ctx);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("Пароль");
        input.setTextColor(NkgramM3Colors.onSurface());
        input.setHintTextColor(NkgramM3Colors.onSurfaceVariant());
        input.setBackground(null);
        input.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8));

        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Админ-панель");
        builder.setView(input);
        builder.setPositiveButton("Войти", (d, w) -> {
            final String password = input.getText().toString();
            if (BuildVars.NKGRAM_OTA_ADMIN_PASSWORD.equals(password)) {
                sAdminUnlocked = true;
                sAdminPassword = password;
                rebuildScreen();
            } else {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Неверный пароль").show();
            }
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void rebuildScreen() {
        AndroidUtilities.runOnUIThread(() -> {
            if (getParentActivity() == null) {
                return;
            }
            finishFragment();
            presentFragment(new NkgramOtaActivity());
        }, 80);
    }

    /* ============================ Проверка обновления ============================ */

    /**
     * Карточка текущей загрузки: волновой прогресс, состояние и главная кнопка.
     * Диалог обновления делает то же самое, но карточка живёт на экране постоянно —
     * удобно вернуться к загрузке, даже если окно давно закрыто.
     */
    private void addDownloadCard() {
        final LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(14), AndroidUtilities.dp(20), AndroidUtilities.dp(14));

        final LinearLayout headerRow = new LinearLayout(ctx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        final TextView title = new TextView(ctx);
        title.setText("Обновление");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(NkgramM3Colors.onSurface());
        headerRow.addView(title, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        verifyProgress = new NkgramCircularProgress(ctx);
        verifyProgress.setVisibility(View.GONE);
        final LinearLayout.LayoutParams verifyParams = new LinearLayout.LayoutParams(
                AndroidUtilities.dp(22), AndroidUtilities.dp(22));
        verifyParams.gravity = Gravity.CENTER_VERTICAL;
        verifyParams.rightMargin = AndroidUtilities.dp(8);
        headerRow.addView(verifyProgress, verifyParams);

        downloadStatus = new TextView(ctx);
        downloadStatus.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        downloadStatus.setTextColor(NkgramM3Colors.onSurfaceVariant());
        headerRow.addView(downloadStatus, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        card.addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        downloadProgress = new NkgramSnakeProgress(ctx);
        card.addView(downloadProgress, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 10, 0, 10, 0, 0));

        downloadSubtitle = new TextView(ctx);
        downloadSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        downloadSubtitle.setTextColor(NkgramM3Colors.onSurfaceVariant());
        downloadSubtitle.setLineSpacing(AndroidUtilities.dp(2), 1f);
        card.addView(downloadSubtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 0));

        downloadAction = new TextView(ctx);
        downloadAction.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        downloadAction.setTypeface(AndroidUtilities.bold());
        downloadAction.setGravity(Gravity.CENTER);
        downloadAction.setTextColor(NkgramM3Colors.onPrimary());
        downloadAction.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                AndroidUtilities.dp(20), NkgramM3Colors.primary(), NkgramM3.alpha(NkgramM3Colors.primary(), 0.82f)));
        downloadAction.setOnClickListener(v -> onDownloadCardAction());
        card.addView(downloadAction, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 40, 0, 12, 0, 0));

        cards.addView(card, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void refreshDownloadCard() {
        if (downloadStatus == null || downloadAction == null || downloadProgress == null) {
            return;
        }
        final NkgramOtaDownloader downloader = NkgramOtaDownloader.getInstance();
        final int state = downloader.getState();
        final int percent = downloader.getPercent();
        final String total = NkgramOta.formatBytes(downloader.getTotal());
        final String done = NkgramOta.formatBytes(downloader.getDownloaded());
        final String speed = NkgramOta.formatSpeed(downloader.getSpeed());
        final boolean hasRelease = downloader.getInfo() != null;

        String statusText;
        String subtitle;
        String actionText = null;
        boolean progressVisible = true;
        int waveState = NkgramSnakeProgress.STATE_IDLE;
        boolean indeterminate = false;
        float progress = Math.max(0f, downloader.getProgress());

        switch (state) {
            case NkgramOtaDownloader.STATE_DOWNLOADING:
                statusText = percent >= 0 ? percent + "%" : "…";
                subtitle = "Загрузка";
                if (!done.isEmpty() && !total.isEmpty()) {
                    subtitle += " · " + done + " из " + total;
                }
                if (!speed.isEmpty()) {
                    subtitle += " · " + speed;
                }
                subtitle += " · идёт в фоне";
                actionText = "ПАУЗА";
                waveState = NkgramSnakeProgress.STATE_ACTIVE;
                indeterminate = downloader.getTotal() <= 0;
                break;
            case NkgramOtaDownloader.STATE_VERIFYING:
                statusText = "…";
                subtitle = "Проверка файла…";
                waveState = NkgramSnakeProgress.STATE_ACTIVE;
                indeterminate = true;
                break;
            case NkgramOtaDownloader.STATE_PAUSED:
                statusText = percent > 0 ? percent + "%" : "—";
                if (percent > 0 && !done.isEmpty() && !total.isEmpty()) {
                    subtitle = "Приостановлено · " + done + " из " + total;
                } else {
                    subtitle = "Готово к загрузке";
                }
                actionText = percent > 0 ? "ПРОДОЛЖИТЬ" : "ЗАГРУЗИТЬ";
                waveState = NkgramSnakeProgress.STATE_PAUSED;
                break;
            case NkgramOtaDownloader.STATE_READY:
                statusText = "готово";
                subtitle = total.isEmpty() ? "Готово к установке" : "Готово к установке · " + total;
                actionText = "УСТАНОВИТЬ";
                waveState = NkgramSnakeProgress.STATE_COMPLETE;
                break;
            case NkgramOtaDownloader.STATE_ERROR:
                statusText = "ошибка";
                if ("checksum".equals(downloader.getError())) {
                    subtitle = "Файл повреждён — попробуйте скачать ещё раз";
                } else if ("signature".equals(downloader.getError())) {
                    subtitle = "APK подписан не нашим ключом — установка заблокирована";
                } else if ("vpn".equals(downloader.getError())) {
                    subtitle = "Нужен VPN — загрузка приостановлена";
                } else {
                    subtitle = "Ошибка загрузки, можно продолжить с того же места";
                }
                actionText = "ПОВТОРИТЬ";
                waveState = NkgramSnakeProgress.STATE_ERROR;
                break;
            case NkgramOtaDownloader.STATE_INSTALLED:
                statusText = "установлено";
                subtitle = "Установлена последняя версия · подпись совпадает";
                progressVisible = false;
                break;
            default:
                statusText = "не загружено";
                subtitle = total.isEmpty()
                        ? "Проверьте наличие новой версии"
                        : "Готово к загрузке · " + total;
                actionText = hasRelease ? "ЗАГРУЗИТЬ" : "ПРОВЕРИТЬ";
                progressVisible = false;
                break;
        }

        downloadStatus.setText(statusText);
        downloadSubtitle.setText(subtitle);
        final boolean verifying = state == NkgramOtaDownloader.STATE_VERIFYING;
        if (verifyProgress != null) {
            verifyProgress.setVisibility(verifying ? View.VISIBLE : View.GONE);
            if (verifying) {
                verifyProgress.setState(NkgramCircularProgress.STATE_ACTIVE);
                verifyProgress.setIndeterminate(true);
            }
        }
        downloadProgress.setVisibility(progressVisible ? View.VISIBLE : View.GONE);
        if (progressVisible) {
            downloadProgress.setState(waveState);
            downloadProgress.setIndeterminate(indeterminate);
            downloadProgress.setProgress(progress, false);
        }
        if (actionText == null) {
            downloadAction.setVisibility(View.GONE);
        } else {
            downloadAction.setVisibility(View.VISIBLE);
            downloadAction.setText(actionText);
        }
    }

    private void onDownloadCardAction() {
        final NkgramOtaDownloader downloader = NkgramOtaDownloader.getInstance();
        final int state = downloader.getState();
        if (state == NkgramOtaDownloader.STATE_INSTALLED) {
            return;
        }
        if (state == NkgramOtaDownloader.STATE_READY) {
            installFromCard();
            return;
        }
        if (state == NkgramOtaDownloader.STATE_DOWNLOADING) {
            downloader.pause();
            return;
        }
        if (state == NkgramOtaDownloader.STATE_VERIFYING) {
            return;
        }
        if (downloader.getInfo() == null) {
            manualCheck();
            return;
        }
        if (!NkgramOta.isVpnActive(ctx)) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "Включите VPN — без него загрузка обновлений заблокирована").show();
            return;
        }
        if (state == NkgramOtaDownloader.STATE_ERROR) {
            downloader.retry();
        } else {
            downloader.start(true);
        }
    }

    private void installFromCard() {
        if (getParentActivity() == null) {
            return;
        }
        final NkgramOtaDownloader downloader = NkgramOtaDownloader.getInstance();
        final NkgramOta.CheckResult release = downloader.getInfo();
        if (BuildVars.NKGRAM_OTA_REQUIRE_SIGNATURE && (release == null || !release.verified)) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "Подпись релиза не подтверждена — установка заблокирована").show();
            return;
        }
        if (!NkgramOta.canRequestInstall(getParentActivity())) {
            final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
            builder.setTitle("Разрешение на установку");
            builder.setMessage("Чтобы установить обновление, разрешите NKgram установку приложений "
                    + "в настройках Android.");
            builder.setPositiveButton("Открыть настройки", (d, w) -> NkgramOta.openInstallSettings(getParentActivity()));
            builder.setNegativeButton("Отмена", null);
            showDialog(builder.create());
            return;
        }
        if (!downloader.install(getParentActivity())) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "Не удалось запустить установку — попробуйте скачать файл ещё раз").show();
        }
    }

    @Override
    public void onFragmentDestroy() {
        NkgramOtaDownloader.getInstance().removeListener(downloadListener);
        super.onFragmentDestroy();
    }

    private void manualCheck() {
        NkgramOta.check((result, error) -> {
            if (getParentActivity() == null) {
                return;
            }
            if (error != null) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Ошибка: " + error).show();
                return;
            }
            if (result == null || !result.update) {
                // Сервер не предложил обновление — сверим версию и подпись по манифесту,
                // чтобы написать не «обновлений нет», а понятное «не требуется».
                explainNoUpdate();
                return;
            }
            if (!result.eligible) {
                final String time = NkgramOta.formatWaveTime(result.waveAt);
                BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                        "Ваша волна ещё не началась" + (time.isEmpty() ? "" : " · " + time)).show();
                return;
            }
            // Сюда попадаем только когда подпись релиза уже проверена в NkgramOta.check().
            new NkgramUpdateDialog(getParentActivity(), result).show();
        });
    }

    /**
     * Сверка с серверным манифестом, когда волны нет: показывает, совпадает ли
     * подпись и не пора ли обновиться.
     */
    private void explainNoUpdate() {
        NkgramOta.checkManifest(manifest -> {
            if (getParentActivity() == null) {
                return;
            }
            final String text;
            if (manifest.error != null && !manifest.error.isEmpty()) {
                text = "Не удалось сверить подпись с сервером: " + manifest.error;
            } else if (!manifest.update) {
                text = "Обновление не требуется: на сервере нет активного релиза";
            } else if (!manifest.verified) {
                text = "На сервере релиз без верной подписи — обновление отклонено";
            } else if (manifest.versionCode <= NkgramOta.installedVersionCode()) {
                text = "Обновление не требуется: v" + manifest.versionName
                        + " уже установлена, подпись совпадает";
            } else if (!NkgramOtaSignature.isSameSigner(manifest.apkSigner,
                    NkgramOtaSignature.installedSignerSha256())) {
                text = "На сервере релиз подписан другим ключом — обновление отклонено";
            } else {
                text = "На сервере v" + manifest.versionName
                        + ", подпись совпадает — ваша волна ещё не началась";
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, text).show();
        });
    }

    /* ============================ Выбор APK ============================ */

    private void pickApk() {
        try {
            final Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            // Часть файловых менеджеров не отдаёт APK-тип: просим всё,
            // но список сужаем до понятных Android архивных типов.
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/vnd.android.package-archive",
                    "application/octet-stream",
                    "application/zip"
            });
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(intent, "Выберите APK"), REQ_PICK_APK);
        } catch (Throwable t) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Не нашлось файлового менеджера").show();
        }
    }

    private void pickPoster() {
        try {
            final Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("image/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(intent, "Выберите картинку"), REQ_PICK_POSTER);
        } catch (Throwable t) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Не нашлось файлового менеджера").show();
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_POSTER) {
            if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
                pickedPosterUri = data.getData();
                pickedPosterName = queryFileName(pickedPosterUri);
                if (posterRow != null) {
                    final String shown = pickedPosterName == null || pickedPosterName.isEmpty()
                            ? "выбрана" : pickedPosterName;
                    posterRow.setTextAndValue("Картинка обновления",
                            shown + " · над кнопкой «Загрузить»", true);
                }
            }
            return;
        }
        if (requestCode != REQ_PICK_APK) {
            return;
        }
        if (resultCode == Activity.RESULT_OK && data != null && data.getData() != null) {
            pickedApkUri = data.getData();
            pickedApkName = queryFileName(pickedApkUri);
            // Старые версия/подпись больше не относятся к выбранному файлу:
            // сбрасываем их до конца инспекции, чтобы нельзя было опубликовать B с подписью A.
            pickedApkFile = null;
            pickedApkSigner = "";
            if (apkRow != null) {
                apkRow.setTextAndValue("APK-файл", pickedApkName + " · проверяю…", true);
            }
            inspectPickedApk(pickedApkUri);
        }
    }

    /**
     * Скопировать выбранный APK в кэш и прочитать из него версию и отпечаток
     * подписи. Так админу не нужно вручную вводить versionCode и следить за
     * цифрами: они берутся из самого файла.
     */
    private void inspectPickedApk(Uri uri) {
        Utilities.globalQueue.postRunnable(() -> {
            final File target = new File(ctx.getCacheDir(), "nkgram-picked.apk");
            NkgramOtaSignature.ApkInfo info = null;
            String error = null;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(target)) {
                if (in == null) {
                    throw new IllegalStateException("не удалось прочитать файл");
                }
                final byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
                info = NkgramOtaSignature.inspectApk(target);
                if (!info.valid) {
                    error = info.error;
                } else if (info.signerSha256 == null || info.signerSha256.isEmpty()) {
                    error = "в APK не найдена подпись";
                }
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage() == null ? "не удалось прочитать APK" : t.getMessage();
            }
            final NkgramOtaSignature.ApkInfo apkInfo = info;
            final String message = error;
            AndroidUtilities.runOnUIThread(() -> applyPickedApk(target, apkInfo, message));
        });
    }

    private void applyPickedApk(File file, NkgramOtaSignature.ApkInfo info, String error) {
        if (getParentActivity() == null) {
            return;
        }
        if ((error != null && !error.isEmpty()) || info == null || !info.valid) {
            pickedApkFile = null;
            pickedApkSigner = "";
            if (apkRow != null) {
                apkRow.setTextAndValue("APK-файл", "не распознан: " + messageOrNull(error), true);
            }
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "Не удалось прочитать APK: " + messageOrNull(error)).show();
            return;
        }
        pickedApkFile = file;
        pickedApkSigner = info.signerSha256;
        if (versionNameInput != null && info.versionName != null && !info.versionName.isEmpty()) {
            versionNameInput.setText(info.versionName);
        }
        if (versionCodeInput != null && info.versionCode > 0) {
            versionCodeInput.setText(String.valueOf(info.versionCode));
        }
        final String fingerprint = NkgramOtaSignature.shortFingerprint(info.signerSha256);
        final String shownName = pickedApkName == null || pickedApkName.isEmpty() ? "APK" : pickedApkName;
        if (apkRow != null) {
            apkRow.setTextAndValue("APK-файл",
                    shownName + " · " + info.versionName + " (" + info.versionCode + ")"
                            + (fingerprint.isEmpty() ? "" : " · " + fingerprint), true);
        }
        // Ключ APK должен совпадать с ключом установленного приложения, иначе
        // Android откажется ставить обновление поверх текущей версии.
        final String installed = NkgramOtaSignature.installedSignerSha256();
        if (!pickedApkSigner.isEmpty() && !installed.isEmpty()
                && !NkgramOtaSignature.isSameSigner(pickedApkSigner, installed)) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "APK подписан другим ключом: Android не установит его поверх текущего приложения").show();
        }
    }

    private static String messageOrNull(String value) {
        return value == null || value.isEmpty() ? "неизвестная ошибка" : value;
    }

    private String queryFileName(Uri uri) {
        try (Cursor cursor = ctx.getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                final int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    final String name = cursor.getString(index);
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return "nkgram-update.apk";
    }

    /* ============================ Загрузка релиза ============================ */

    private void confirmUpload() {
        if (getParentActivity() == null) {
            return;
        }
        final String versionName = text(versionNameInput);
        final int versionCode = parseInt(text(versionCodeInput));
        final String description = text(descriptionInput);

        if (versionName.isEmpty()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Укажите версию").show();
            return;
        }
        if (versionCode <= 0) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Некорректный versionCode").show();
            return;
        }
        if (versionCode <= NkgramOta.installedVersionCode()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    "versionCode должен быть больше " + NkgramOta.installedVersionCode()).show();
            return;
        }
        if (pickedApkUri == null || pickedApkFile == null || pickedApkSigner.isEmpty()) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip,
                    pickedApkUri == null || pickedApkFile == null
                            ? "Выберите APK"
                            : "Не удалось определить подпись APK — выберите файл ещё раз").show();
            return;
        }

        final AlertDialog.Builder confirm = new AlertDialog.Builder(getParentActivity());
        confirm.setTitle("Опубликовать обновление?");
        final String signerLine = NkgramOtaSignature.shortFingerprint(pickedApkSigner);
        confirm.setMessage("Версия " + versionName + " (" + versionCode + ")\n"
                + "Подпись APK: " + (signerLine.isEmpty() ? "не определена" : signerLine) + "\n"
                + "Первая волна через " + Math.max(0, parseInt(text(firstWaveInput))) + " мин, "
                + "дальше по " + Math.max(1, parseInt(text(waveSizeInput))) + " человек "
                + "каждые " + Math.max(1, parseInt(text(waveIntervalInput))) + " мин."
                + (pickedPosterUri != null
                    ? "\nКартинка обновления: выбрана"
                    : "\nКартинка обновления: нет (окно без постера)"));
        confirm.setPositiveButton("Опубликовать", (d, w) -> uploadRelease(versionName, versionCode, description));
        confirm.setNegativeButton("Отмена", null);
        showDialog(confirm.create());
    }

    private void uploadRelease(String versionName, int versionCode, String description) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog progress = new AlertDialog.Builder(getParentActivity())
                .setMessage("Загрузка APK на сервер…")
                .create();
        progress.setCancelable(false);
        progress.show();

        final int waveSize = Math.max(1, parseInt(text(waveSizeInput)));
        final int waveInterval = Math.max(1, parseInt(text(waveIntervalInput)));
        final int firstWaveDelay = Math.max(0, parseInt(text(firstWaveInput)));
        final Uri uri = pickedApkUri;
        final File apkFile = pickedApkFile;
        final String fileName = pickedApkName == null ? "nkgram.apk" : pickedApkName;
        final Uri posterUri = pickedPosterUri;
        final String posterName = pickedPosterName == null || pickedPosterName.isEmpty()
                ? "poster.jpg" : pickedPosterName;

        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            int releaseId = 0;
            HttpURLConnection connection = null;
            try {
                final String boundary = "----NKgram" + System.currentTimeMillis();
                connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + "/api/admin/release").openConnection();
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(300000);
                connection.setChunkedStreamingMode(64 * 1024);
                connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                connection.setRequestProperty("X-Admin-Password", sAdminPassword);

                try (OutputStream out = connection.getOutputStream()) {
                    writeField(out, boundary, "version_name", versionName);
                    writeField(out, boundary, "version_code", String.valueOf(versionCode));
                    writeField(out, boundary, "description", description);
                    writeField(out, boundary, "wave_size", String.valueOf(waveSize));
                    writeField(out, boundary, "wave_interval_min", String.valueOf(waveInterval));
                    writeField(out, boundary, "first_wave_delay_min", String.valueOf(firstWaveDelay));
                    // Отпечаток сертификата APK — чтобы клиент мог проверить,
                    // что скачанный файл подписан именно нашим ключом.
                    writeField(out, boundary, "apk_signer", pickedApkSigner);

                    // Картинка обновления: необязательная, но если выбрана — сервер
                    // покажет её над кнопкой «Загрузить» в окне обновления.
                    if (posterUri != null) {
                        out.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
                        out.write(("Content-Disposition: form-data; name=\"image\"; filename=\""
                                + safeName(posterName) + "\"\r\n").getBytes("UTF-8"));
                        out.write("Content-Type: application/octet-stream\r\n\r\n".getBytes("UTF-8"));
                        try (InputStream posterIn = ctx.getContentResolver().openInputStream(posterUri)) {
                            if (posterIn == null) {
                                throw new IllegalStateException("не удалось прочитать картинку");
                            }
                            final byte[] posterBuffer = new byte[64 * 1024];
                            int posterRead;
                            while ((posterRead = posterIn.read(posterBuffer)) != -1) {
                                out.write(posterBuffer, 0, posterRead);
                            }
                        }
                        out.write("\r\n".getBytes("UTF-8"));
                    }

                    out.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
                    out.write(("Content-Disposition: form-data; name=\"apk\"; filename=\""
                            + safeName(fileName) + "\"\r\n").getBytes("UTF-8"));
                    out.write("Content-Type: application/vnd.android.package-archive\r\n\r\n".getBytes("UTF-8"));
                    try (InputStream in = apkFile != null && apkFile.exists()
                            ? new FileInputStream(apkFile)
                            : ctx.getContentResolver().openInputStream(uri)) {
                        if (in == null) {
                            throw new IllegalStateException("не удалось прочитать APK");
                        }
                        final byte[] buffer = new byte[64 * 1024];
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            out.write(buffer, 0, read);
                        }
                    }
                    out.write("\r\n".getBytes("UTF-8"));
                    out.write(("--" + boundary + "--\r\n").getBytes("UTF-8"));
                    out.flush();
                }

                final int code = connection.getResponseCode();
                final String body = NkgramOta.readStream(
                        code >= 400 ? connection.getErrorStream() : connection.getInputStream());
                if (code < 200 || code >= 300) {
                    throw new IllegalStateException("HTTP " + code + (body.isEmpty() ? "" : ": " + body));
                }
                final JSONObject json = new JSONObject(body);
                if (!json.optBoolean("ok", false)) {
                    throw new IllegalStateException(json.optString("error", "сервер отклонил релиз"));
                }
                releaseId = json.optInt("id", 0);
            } catch (Throwable t) {
                FileLog.e(t);
                error = t.getMessage() == null ? "ошибка загрузки" : t.getMessage();
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }

            final String message = error;
            final int id = releaseId;
            // Копию APK удаляем здесь, в фоновом потоке: в UI-колбэке она
            // могла бы снести файл, который уже пишет новая инспекция.
            if (message == null && apkFile != null) {
                //noinspection ResultOfMethodCallIgnored
                apkFile.delete();
            }
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    progress.dismiss();
                } catch (Throwable ignore) {
                }
                if (getParentActivity() == null) {
                    return;
                }
                if (message != null) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Не удалось: " + message).show();
                } else {
                    lastReleaseId = id;
                    pickedApkFile = null;
                    pickedApkSigner = "";
                    pickedApkUri = null;
                    pickedApkName = null;
                    pickedPosterUri = null;
                    pickedPosterName = null;
                    if (apkRow != null) {
                        apkRow.setTextAndValue("APK-файл", "не выбран", true);
                    }
                    if (posterRow != null) {
                        posterRow.setTextAndValue("Картинка обновления", "не выбрана", true);
                    }
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Обновление опубликовано").show();
                    loadStatus();
                }
            });
        });
    }

    private static void writeField(OutputStream out, String boundary, String name, String value) throws Exception {
        out.write(("--" + boundary + "\r\n").getBytes("UTF-8"));
        out.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n").getBytes("UTF-8"));
        out.write((value == null ? "" : value).getBytes("UTF-8"));
        out.write("\r\n".getBytes("UTF-8"));
    }

    private static String safeName(String name) {
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /* ============================ Статус релиза ============================ */

    private void loadStatus() {
        if (statusRow == null || getParentActivity() == null) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            JSONObject release = null;
            int devices = 0;
            int eligible = 0;
            try {
                final JSONObject json = new JSONObject(adminGet("/api/admin/status"));
                release = json.optJSONObject("release");
                devices = json.optInt("devices", 0);
                eligible = json.optInt("eligible", 0);
                if (release != null) {
                    lastReleaseId = release.optInt("id", 0);
                }
            } catch (Throwable t) {
                error = t.getMessage() == null ? "нет связи" : t.getMessage();
            }
            final String err = error;
            final JSONObject rel = release;
            final int total = devices;
            final int ready = eligible;
            AndroidUtilities.runOnUIThread(() -> {
                if (statusRow == null || getParentActivity() == null) {
                    return;
                }
                if (err != null) {
                    statusRow.setTextAndValue("Статус релиза", "ошибка: " + err, true);
                    return;
                }
                if (rel == null) {
                    statusRow.setTextAndValue("Статус релиза", "нет релизов", true);
                    return;
                }
                final String state = rel.optInt("active", 0) == 1 ? "" : " · остановлен";
                final String signature = rel.optString("signature", "");
                final String signText = signature.isEmpty() ? " · без подписи" : " · подпись ok";
                statusRow.setTextAndValue("Статус релиза",
                        "v" + rel.optString("version_name", "?")
                                + " · устройств " + total
                                + " · доступно " + ready + state + signText,
                        true);
            });
        });
    }

    private void setActive(boolean active) {
        if (lastReleaseId <= 0) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Сначала загрузите релиз").show();
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            try {
                final JSONObject body = new JSONObject();
                body.put("active", active);
                adminPostJson("/api/admin/release/" + lastReleaseId + "/active", body);
            } catch (Throwable t) {
                error = t.getMessage();
            }
            final String err = error;
            AndroidUtilities.runOnUIThread(() -> {
                if (getParentActivity() == null) {
                    return;
                }
                if (err != null) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Ошибка: " + err).show();
                } else {
                    loadStatus();
                }
            });
        });
    }

    private void confirmDelete() {
        if (getParentActivity() == null) {
            return;
        }
        if (lastReleaseId <= 0) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Нет релиза для удаления").show();
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Удалить релиз?");
        builder.setMessage("APK и запись о релизе будут удалены с сервера. Устройства перестанут получать обновление.");
        builder.setPositiveButton("Удалить", (d, w) -> deleteRelease());
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    private void deleteRelease() {
        Utilities.globalQueue.postRunnable(() -> {
            String error = null;
            try {
                adminPostJson("/api/admin/release/" + lastReleaseId + "/delete", new JSONObject());
            } catch (Throwable t) {
                error = t.getMessage();
            }
            final String err = error;
            AndroidUtilities.runOnUIThread(() -> {
                if (getParentActivity() == null) {
                    return;
                }
                if (err != null) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.chats_infotip, "Ошибка: " + err).show();
                } else {
                    lastReleaseId = 0;
                    loadStatus();
                }
            });
        });
    }

    /* ============================ HTTP ============================ */

    private String adminGet(String path) throws Exception {
        final HttpURLConnection connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + path).openConnection();
        try {
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("X-Admin-Password", sAdminPassword);
            final int code = connection.getResponseCode();
            final String body = NkgramOta.readStream(code >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code);
            }
            return body;
        } finally {
            connection.disconnect();
        }
    }

    private String adminPostJson(String path, JSONObject body) throws Exception {
        final HttpURLConnection connection = (HttpURLConnection) new URL(BuildVars.NKGRAM_OTA_URL + path).openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("X-Admin-Password", sAdminPassword);
            final byte[] payload = body.toString().getBytes("UTF-8");
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(payload);
            }
            final int code = connection.getResponseCode();
            final String response = NkgramOta.readStream(code >= 400 ? connection.getErrorStream() : connection.getInputStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code + (response.isEmpty() ? "" : ": " + response));
            }
            return response;
        } finally {
            connection.disconnect();
        }
    }

    /* ============================ Ввод ============================ */

    private EditText addInput(String hint, String value, boolean numeric, boolean multiline) {
        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(10), AndroidUtilities.dp(20), AndroidUtilities.dp(10));
        box.setBackground(NkgramM3.shape(NkgramM3Colors.surfaceContainer(), 18));

        final EditText input = new EditText(ctx);
        input.setHint(hint);
        input.setText(value);
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        input.setTextColor(NkgramM3Colors.onSurface());
        input.setHintTextColor(NkgramM3Colors.onSurfaceVariant());
        input.setBackground(null);
        input.setPadding(0, AndroidUtilities.dp(2), 0, AndroidUtilities.dp(2));

        if (multiline) {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            input.setMinLines(3);
            input.setGravity(Gravity.TOP | Gravity.START);
        } else if (numeric) {
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setSingleLine(true);
        } else {
            input.setInputType(InputType.TYPE_CLASS_TEXT);
            input.setSingleLine(true);
        }

        box.addView(input, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        cards.addView(box, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return input;
    }

    private static String text(EditText input) {
        return input == null || input.getText() == null ? "" : input.getText().toString().trim();
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        NkgramOtaDownloader.getInstance().addListener(downloadListener);
        refreshDownloadCard();
        if (sAdminUnlocked && statusRow != null) {
            loadStatus();
        }
    }

    @Override
    public void onPause() {
        NkgramOtaDownloader.getInstance().removeListener(downloadListener);
        super.onPause();
    }
}
