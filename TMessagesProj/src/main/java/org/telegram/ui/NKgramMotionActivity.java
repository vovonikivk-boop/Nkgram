package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramMotionBlur;

import java.util.Locale;

/**
 * NKgram: настройки направленного motion blur.
 * <p>
 * Экран не только хранит переключатель и силу: здесь же живёт автотест.
 * Он прокручивает видимый демо-список, измеряет реальные кадры через
 * {@link NkgramMotionBlur#runBenchmark} и записывает подобранное качество
 * в {@link SharedConfig}.
 */
public class NKgramMotionActivity extends NKgramSettingsBase {

    private ValueRow qualityCell;
    private TextView statusView;
    private ScrollView benchmarkScroll;
    private LinearLayout benchmarkContent;

    @Override
    public View createView(Context context) {
        buildSettingsView(context, "Motion Blur");

        addHeader("Эффект");

        addCheckCell("nkgram_motion_blur", "Направленное размытие",
                "Списки, свайп назад, папки и карточка быстрого просмотра тянутся и размываются по ходу движения",
                true);

        addFloatSlider("nkgram_motion_blur_strength", "Сила эффекта", 0.2f, 1.5f, 1f, true,
                null, value -> {
                    SharedConfig.nkgram_motion_blur_strength = value;
                    SharedConfig.saveNkgramStyle();
                });

        // Отдельная ручка именно на растяжение: 0 % — только размытие, 250 % — сильно тянет
        addFloatSlider("nkgram_motion_blur_stretch", "Растяжение", 0f, 2.5f, 1.8f, true,
                null, value -> {
                    SharedConfig.nkgram_motion_blur_stretch = value;
                    SharedConfig.saveNkgramStyle();
                });

        // Цветовой шлейф вдоль вектора движения: 0 % — чистые края, 150 % — максимальный «скоростной» вид
        addFloatSlider("nkgram_motion_blur_chroma", "Цветовой шлейф", 0f, 1.5f, 0.9f, true,
                null, value -> {
                    SharedConfig.nkgram_motion_blur_chroma = value;
                    SharedConfig.saveNkgramStyle();
                });

        qualityCell = addSettingsCell("Качество", qualityLabel(SharedConfig.nkgram_motion_blur_quality),
                null);

        addSettingsCell("Режим отрисовки", rendererLabel(), null);

        addInfo("На Android 13+ кадр одновременно растягивается по оси движения и размывается вдоль неё (5 сэмплов, в экономном режиме — 3), причём шлейф тянется назад — по ходу пальца, а не в обе стороны. "
                + "«Растяжение» — отдельный множитель: 0 % оставляет только размытие. "
                + "«Цветовой шлейф» разводит красный и синий каналы по вектору движения — на контрастных краях появляется тонкая кайма, как у камеры на скорости; 0 % возвращает нейтральный кадр. "
                + "Эффект включается и гаснет плавно, без ступеньки на пороге скорости. "
                + "На Android 12 — мягкий RenderEffect без растяжения и каймы, на более старых версиях эффект отключается. "
                + "Если во время прокрутки FPS падает, качество снижается автоматически.");

        addHeader("Автотест");

        final FrameLayout previewContainer = new FrameLayout(context);
        previewContainer.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        benchmarkScroll = new ScrollView(context);
        benchmarkScroll.setVerticalScrollBarEnabled(false);
        benchmarkScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        benchmarkContent = new LinearLayout(context);
        benchmarkContent.setOrientation(LinearLayout.VERTICAL);

        for (int i = 0; i < 32; i++) {
            final TextView row = new TextView(context);
            row.setText(String.format(Locale.US, "Демо-строка %02d", i + 1));
            row.setTextSize(16);
            row.setTextColor(Color.WHITE);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(18), 0, dp(18), 0);
            row.setBackgroundColor(i % 2 == 0 ? 0xFF1E88E5 : 0xFF43A047);
            benchmarkContent.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(52)));
        }
        benchmarkScroll.addView(benchmarkContent, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        previewContainer.addView(benchmarkScroll, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, 180));
        cards.addView(previewContainer, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        statusView = new TextView(context);
        statusView.setTextSize(13);
        statusView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        statusView.setPadding(dp(18), dp(8), dp(18), dp(8));
        statusView.setText(benchmarkStatusText());
        cards.addView(statusView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addSettingsCell("Запустить тест производительности", "≈1.5 сек",
                this::runBenchmark);

        addInfo("Тест прокручивает демо-список с включённым эффектом и считает кадры через Choreographer. "
                + "50 FPS и выше — высокое качество, ниже — экономное. "
                + "Результат сохраняется и применяется ко всем спискам приложения.");

        return fragmentView;
    }

    private void runBenchmark() {
        if (benchmarkScroll == null || benchmarkContent == null) {
            return;
        }
        if (NkgramMotionBlur.isBenchmarkRunning()) {
            return;
        }
        benchmarkScroll.scrollTo(0, 0);
        statusView.setText("Идёт тест: прокрутка и замер кадров…");

        final int[] direction = {1};
        NkgramMotionBlur.runBenchmark(benchmarkScroll, () -> {
            final int dy = dp(18) * direction[0];
            final int max = Math.max(1, benchmarkContent.getHeight() - benchmarkScroll.getHeight());
            final int next = benchmarkScroll.getScrollY() + dy;
            if (next >= max) {
                direction[0] = -1;
            } else if (next <= 0) {
                direction[0] = 1;
            }
            benchmarkScroll.scrollBy(0, dy);
            return dy;
        }, (fps, quality) -> {
            updateQuality(quality, fps);
            statusView.setText(benchmarkStatusText());
            showResultDialog(fps, quality);
        });
    }

    private void updateQuality(int quality, int fps) {
        if (qualityCell != null) {
            qualityCell.setTextAndValue("Качество", qualityLabel(quality), true);
        }
        if (statusView != null) {
            statusView.setText(benchmarkStatusText());
        }
    }

    private void showResultDialog(int fps, int quality) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Результат теста");
        builder.setMessage("FPS: " + fps
                + "\nКачество: " + qualityLabel(quality)
                + (quality == 0
                    ? "\n\nЭффект недоступен на этой версии Android."
                    : "\n\nНастройка сохранена и уже применяется."));
        builder.setPositiveButton(LocaleController.getString(org.telegram.messenger.R.string.OK), null);
        showDialog(builder.create());
    }

    private String benchmarkStatusText() {
        if (SharedConfig.nkgram_motion_blur_last_fps > 0) {
            return "Последний тест: " + SharedConfig.nkgram_motion_blur_last_fps + " FPS · "
                    + qualityLabel(SharedConfig.nkgram_motion_blur_quality);
        }
        return "Тест ещё не запускался. Качество: "
                + qualityLabel(SharedConfig.nkgram_motion_blur_quality);
    }

    /**
     * Что реально работает прямо сейчас. Если AGSL недоступен или упал, сразу видно,
     * почему нет растяжения, вместо догадок.
     */
    private static String rendererLabel() {
        if (!NkgramMotionBlur.isSupported()) {
            return "Недоступно";
        }
        if (!NkgramMotionBlur.isDirectionalSupported()) {
            return "Android 12: размытие и подтяжка";
        }
        return NkgramMotionBlur.isDirectionalActive()
                ? "AGSL: шлейф + RGB + растяжение"
                : "AGSL: сработает при первой прокрутке";
    }

    private static String qualityLabel(int quality) {
        switch (quality) {
            case 2:
                return "Высокое";
            case 1:
            default:
                return "Экономное";
        }
    }

    @Override
    protected void onBooleanPrefChanged(String key, boolean value) {
        if ("nkgram_motion_blur".equals(key)) {
            SharedConfig.nkgram_motion_blur = value;
            SharedConfig.saveNkgramStyle();
            if (value && SharedConfig.nkgram_motion_blur_quality <= 0) {
                // включаем эффект после автотеста, который его выключил — начинаем со среднего
                SharedConfig.nkgram_motion_blur_quality = 1;
                SharedConfig.saveNkgramStyle();
                if (qualityCell != null) {
                    qualityCell.setTextAndValue("Качество", qualityLabel(1), true);
                }
            }
        }
    }
}
