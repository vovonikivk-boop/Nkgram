package org.telegram.ui;

import android.app.Activity;
import android.content.SharedPreferences;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NkgramWrappedStats;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramWrappedBackground;
import org.telegram.ui.Components.NkgramWrappedBanner;
import org.telegram.ui.Components.NkgramWrappedDuckView;

/**
 * NKgram Wrapped: всплывающее окно-приглашение — в стиле «Что нового в NKgram?».
 * <p>
 * Предлагается <b>отдельно</b> от карточки в списке чатов: у окна свой флаг показа
 * ({@code nkgram_wrapped_intro_year}), поэтому оно появится при входе даже если
 * Wrapped уже открывали через карточку или настройки. Флаг «уже смотрел» на окно
 * не влияет — он только прячет карточку.
 */
public final class NkgramWrappedDialog {

    /** Год, в который окно уже показывали. */
    private static final String PREF_SHOWN_YEAR = "nkgram_wrapped_intro_year";

    private static boolean shownThisSession;

    private NkgramWrappedDialog() {
    }

    /* ============================ Показ ============================ */

    /** Показывает окно, если сезон итогов и в этом году его ещё не показывали. */
    public static void showIfNeeded(@Nullable Activity activity) {
        if (activity == null || activity.isFinishing() || shownThisSession) {
            return;
        }
        if (!SharedConfig.nkgram_wrapped_enabled || !NkgramWrappedBanner.isSeason()) {
            return;
        }
        if (UserConfig.selectedAccount < 0 || UserConfig.selectedAccount >= UserConfig.MAX_ACCOUNT_COUNT) {
            return;
        }
        if (!UserConfig.getInstance(UserConfig.selectedAccount).isClientActivated()) {
            return;
        }
        final int year = NkgramWrappedStats.currentWrappedYear();
        if (prefs().getInt(PREF_SHOWN_YEAR, -1) >= year) {
            return;
        }
        /*
         * Не наслаиваем окно на другое (например, «Что нового» только что
         * открылось): тогда повторим на следующем onResume.
         */
        if (activity instanceof LaunchActivity) {
            final LaunchActivity launch = (LaunchActivity) activity;
            if (launch.actionBarLayout != null) {
                final org.telegram.ui.ActionBar.BaseFragment last = launch.actionBarLayout.getLastFragment();
                if (last != null && last.getVisibleDialog() != null) {
                    return;
                }
            }
        }
        shownThisSession = true;
        // Даём списку чатов дорисоваться, чтобы окно не спорило с первым кадром.
        AndroidUtilities.runOnUIThread(() -> {
            if (!showInternal(activity)) {
                // Окно не открылось (например, окно активити ещё не готово) —
                // откатываем флаг, чтобы попробовать на следующем onResume.
                shownThisSession = false;
            }
        }, 2500);
    }

    /** Забыть «уже показывали»: окно появится снова (для проверки). */
    public static void resetShown() {
        prefs().edit().remove(PREF_SHOWN_YEAR).apply();
        shownThisSession = false;
    }

    private static void markShown(int year) {
        prefs().edit().putInt(PREF_SHOWN_YEAR, year).apply();
    }

    private static SharedPreferences prefs() {
        return MessagesController.getGlobalMainSettings();
    }

    /* ============================ Окно ============================ */

    /** Показать окно сразу (кнопка в настройках). {@code true}, если получилось. */
    public static boolean show(@NonNull Activity activity) {
        return showInternal(activity);
    }

    private static boolean showInternal(@NonNull Activity activity) {
        if (activity.isFinishing()) {
            return false;
        }
        final int year = NkgramWrappedStats.currentWrappedYear();
        try {
            final LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(20), dp(4), dp(20), dp(2));

            final TextView kicker = new TextView(activity);
            kicker.setText("ИТОГИ ГОДА");
            kicker.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            kicker.setTypeface(AndroidUtilities.bold());
            kicker.setLetterSpacing(0.14f);
            kicker.setTextColor(NkgramM3Colors.primary());
            content.addView(kicker, wrap(0, 0, 0, 0));

            final TextView title = new TextView(activity);
            title.setText("NKGRAM WRAPPED " + year);
            title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 25);
            title.setTypeface(AndroidUtilities.bold());
            title.setLetterSpacing(-0.01f);
            title.setTextColor(NkgramM3Colors.onSurface());
            content.addView(title, wrap(0, 2, 0, 0));

            final TextView subtitle = new TextView(activity);
            subtitle.setText("посмотрите, что вы делали в этом году");
            subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            subtitle.setTextColor(NkgramM3Colors.onSurfaceVariantSoft());
            content.addView(subtitle, wrap(0, 4, 0, 10));

            // ── панель с живым космическим фоном, вордмарком и уткой
            final FrameLayout preview = new FrameLayout(activity);
            preview.setBackground(NkgramM3.shape(0xFF0A0817, 24));
            preview.setClipToPadding(false);
            preview.setClipToOutline(true);
            preview.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(24));
                }
            });

            final NkgramWrappedBackground previewBackground = new NkgramWrappedBackground(activity);
            preview.addView(previewBackground, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

            final ImageView mark = new ImageView(activity);
            mark.setImageResource(R.drawable.nkgram_wrapped_mark);
            mark.setColorFilter(0xFFFFFFFF);
            preview.addView(mark, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 74,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL, 18, 14, 18, 0));

            final TextView yearLabel = new TextView(activity);
            yearLabel.setText(String.valueOf(year));
            yearLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26);
            yearLabel.setTypeface(AndroidUtilities.bold());
            yearLabel.setLetterSpacing(0.06f);
            yearLabel.setTextColor(0xCCFFFFFF);
            preview.addView(yearLabel, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.LEFT, 20, 0, 0, 16));

            final NkgramWrappedDuckView duck = new NkgramWrappedDuckView(activity);
            preview.addView(duck, LayoutHelper.createFrame(78, 78, Gravity.BOTTOM | Gravity.RIGHT, 0, 0, 12, 6));

            content.addView(preview, height(186, 0, 0, 0, 12));

            // ── кнопка-пилюля «Смотреть итоги»
            final TextView action = new TextView(activity);
            action.setGravity(Gravity.CENTER);
            action.setText("СМОТРЕТЬ ИТОГИ");
            action.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            action.setTypeface(AndroidUtilities.bold());
            action.setLetterSpacing(0.03f);
            action.setTextColor(NkgramM3Colors.onPrimary());
            action.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                    dp(23), NkgramM3Colors.primary(), NkgramM3.alpha(NkgramM3Colors.primary(), 0.82f)));
            content.addView(action, height(46, 0, 6, 0, 0));

            final TextView later = new TextView(activity);
            later.setGravity(Gravity.CENTER);
            later.setText("Позже");
            later.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            later.setTextColor(NkgramM3Colors.onSurfaceVariantSoft());
            content.addView(later, height(38, 0, 6, 0, 0));

            final TextView hint = new TextView(activity);
            hint.setGravity(Gravity.CENTER);
            hint.setText("или зайдите через карточку в списке чатов");
            hint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            hint.setTextColor(NkgramM3Colors.onSurfaceVariantSoft());
            content.addView(hint, wrap(0, 0, 0, 0));

            final AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setView(content);
            final AlertDialog dialog = builder.create();

            final boolean[] dismissed = new boolean[1];
            final long startNs = System.nanoTime();
            final Runnable pulse = new Runnable() {
                @Override
                public void run() {
                    if (dismissed[0]) {
                        return;
                    }
                    final float t = (System.nanoTime() - startNs) / 1_000_000_000f;
                    previewBackground.setEnergy(
                            0.36f + 0.22f * (float) Math.sin(t * 1.9f) + 0.10f * (float) Math.sin(t * 5.3f),
                            0.30f + 0.22f * (float) Math.abs(Math.sin(t * 2.3f)));
                    AndroidUtilities.runOnUIThread(this, 70);
                }
            };
            dialog.setOnDismissListener(d -> dismissed[0] = true);

            action.setOnClickListener(v -> {
                dialog.dismiss();
                open(activity);
            });
            later.setOnClickListener(v -> dialog.dismiss());

            dialog.show();
            // Отмечаем показ только после успешного открытия окна.
            markShown(year);
            AndroidUtilities.runOnUIThread(pulse, 70);
            animateIn(content);
            return true;
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: dialog failed", e);
            return false;
        }
    }

    private static void open(@NonNull Activity activity) {
        if (!(activity instanceof LaunchActivity)) {
            return;
        }
        final int account = UserConfig.selectedAccount;
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT) {
            return;
        }
        try {
            ((LaunchActivity) activity).presentFragment(new NkgramWrappedActivity(account,
                    NkgramWrappedStats.currentWrappedYear()));
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: open failed", e);
        }
    }

    /** Появление: лёгкий подъём и масштаб, как у M3-шита. */
    private static void animateIn(@Nullable View content) {
        if (content == null || !NkgramM3.animationsEnabled()) {
            return;
        }
        content.setAlpha(0f);
        content.setScaleX(0.94f);
        content.setScaleY(0.94f);
        content.setTranslationY(dp(16));
        content.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(NkgramM3.DURATION_MEDIUM1)
                .setInterpolator(NkgramM3.emphasizedDecelerate())
                .start();
    }

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }

    private static LinearLayout.LayoutParams wrap(int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return lp;
    }

    private static LinearLayout.LayoutParams height(int heightDp, int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        lp.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return lp;
    }
}
