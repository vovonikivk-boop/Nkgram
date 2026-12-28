package org.telegram.ui;

import android.app.Activity;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NkgramCrashReporter;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;

/**
 * NKgram: окно «К вашему крашу добавлен комментарий».
 * <p>
 * Появляется при запуске, если админ в разделе «Логи вылетов» оставил
 * комментарий к вылету этого устройства. Текст и кнопки — как в окне
 * обновления: сверху пояснение, ниже крупная кнопка «ПОНЯТНО», под ней
 * «ЗАКРЫТЬ».
 * <p>
 * Разница между кнопками важна и сделана намеренно:
 * <ul>
 *     <li><b>Понятно</b> — комментарий прочитан, сервер помечает его и он
 *     больше не появится;</li>
 *     <li><b>Закрыть</b> — просто убрать окно: при следующем входе оно снова
 *     покажется (так комментарий нельзя случайно «потерять»).</li>
 * </ul>
 */
public final class NkgramCrashCommentDialog {

    /** Пауза после старта: не спорим с первым кадром и списком чатов. */
    private static final long SHOW_DELAY_MS = 2200L;

    /** Проверка уже запланирована в этой сессии. */
    private static boolean checkScheduled;
    /** Окно уже показывали в этой сессии. */
    private static boolean shownThisSession;

    private NkgramCrashCommentDialog() {
    }

    /**
     * Спрашивает сервер о комментарии и, если он есть, показывает окно.
     * Можно звать несколько раз за запуск — лишние вызовы игнорируются.
     */
    public static void schedule(final Activity activity) {
        if (activity == null || checkScheduled || shownThisSession) {
            return;
        }
        checkScheduled = true;
        AndroidUtilities.runOnUIThread(() -> {
            if (activity.isFinishing()) {
                checkScheduled = false;
                return;
            }
            NkgramCrashReporter.checkComment((crashId, comment) -> {
                if (crashId <= 0 || comment == null || comment.length() == 0) {
                    return;
                }
                show(activity, crashId, comment);
            });
        }, SHOW_DELAY_MS);
    }

    /** Сброс для тестов из настроек: окно появится снова. */
    public static void resetForTests() {
        checkScheduled = false;
        shownThisSession = false;
    }

    private static void show(final Activity activity, final int crashId, final String comment) {
        if (activity == null || activity.isFinishing() || shownThisSession) {
            return;
        }
        shownThisSession = true;
        try {
            final LinearLayout content = new LinearLayout(activity);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setPadding(dp(20), dp(2), dp(20), dp(2));

            final TextView kicker = new TextView(activity);
            kicker.setText("ВЫЛЕТ ПРИЛОЖЕНИЯ");
            kicker.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            kicker.setTypeface(AndroidUtilities.bold());
            kicker.setLetterSpacing(0.14f);
            kicker.setTextColor(NkgramM3Colors.primary());
            content.addView(kicker, wrap());

            final TextView header = new TextView(activity);
            header.setText("Комментарий к вылету");
            header.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
            header.setTypeface(AndroidUtilities.bold());
            header.setTextColor(NkgramM3Colors.onSurface());
            content.addView(header, wrap(0, 2, 0, 0));

            /*
             * Текст комментария — в прокрутке: админ может написать несколько
             * строк, и окно не должно вырастать выше экрана.
             */
            final ScrollView scroll = new ScrollView(activity);
            scroll.setVerticalScrollBarEnabled(true);

            final TextView message = new TextView(activity);
            message.setText("К ВАШЕМУ КРАШУ ДОБАВЛЕН КОММЕНТАРИЙ «" + comment + "»");
            message.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            message.setTextColor(NkgramM3Colors.onSurface());
            message.setLineSpacing(dp(3), 1f);
            message.setTextIsSelectable(true);
            scroll.addView(message, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            final LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
            scrollParams.topMargin = dp(10);
            scrollParams.bottomMargin = dp(2);
            content.addView(scroll, scrollParams);

            final TextView hint = new TextView(activity);
            hint.setText("Комментарий добавил администратор NKgram — он видел причину вылета "
                    + "и стек ошибки. Нажмите «Понятно», чтобы больше не показывать это окно.");
            hint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            hint.setTextColor(NkgramM3Colors.onSurfaceVariantSoft());
            hint.setLineSpacing(dp(2), 1f);
            content.addView(hint, wrap(0, 4, 0, 6));

            // 1) «Понятно» — там же, где в окне обновления кнопка действия
            final TextView accept = new TextView(activity);
            accept.setText("ПОНЯТНО");
            accept.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            accept.setTypeface(AndroidUtilities.bold());
            accept.setGravity(Gravity.CENTER);
            accept.setTextColor(NkgramM3Colors.onPrimary());
            accept.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                    dp(23), NkgramM3Colors.primary(), NkgramM3.alpha(NkgramM3Colors.primary(), 0.82f)));
            content.addView(accept, height(46, 0, 10, 0, 0));

            // 2) «Закрыть» — ниже, обычной текстовой кнопкой
            final TextView close = new TextView(activity);
            close.setText("ЗАКРЫТЬ");
            close.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            close.setTypeface(AndroidUtilities.bold());
            close.setGravity(Gravity.CENTER);
            close.setTextColor(NkgramM3Colors.primary());
            close.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                    dp(23), 0, NkgramM3.alpha(NkgramM3Colors.primary(), 0.08f)));
            content.addView(close, height(44, 0, 6, 0, 4));

            final AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setView(content);
            final AlertDialog dialog = builder.create();
            dialog.setCanceledOnTouchOutside(true);

            accept.setOnClickListener(v -> {
                NkgramCrashReporter.markCommentSeen(crashId);
                dismissQuietly(dialog);
            });
            // Закрытие без подтверждения: сервер не помечает комментарий, окно вернётся.
            close.setOnClickListener(v -> dismissQuietly(dialog));

            dialog.show();
            if (NkgramM3.animationsEnabled()) {
                content.setAlpha(0f);
                content.setTranslationY(dp(14));
                content.animate().alpha(1f).translationY(0f)
                        .setDuration(NkgramM3.DURATION_MEDIUM1)
                        .setInterpolator(NkgramM3.emphasizedDecelerate())
                        .start();
            }
        } catch (Throwable ignore) {
            // окно — уведомление: его сбой не должен ронять запуск приложения
        }
    }

    private static void dismissQuietly(AlertDialog dialog) {
        try {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Throwable ignore) {
        }
    }

    /* ============================ Layout helpers ============================ */

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }

    private static LinearLayout.LayoutParams wrap() {
        return wrap(0, 0, 0, 0);
    }

    private static LinearLayout.LayoutParams wrap(int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return params;
    }

    private static LinearLayout.LayoutParams height(int heightDp, int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return params;
    }
}
