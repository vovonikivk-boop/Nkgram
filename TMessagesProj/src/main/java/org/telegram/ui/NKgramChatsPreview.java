package org.telegram.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;

import java.util.ArrayList;

/**
 * NKgram: превью нового вида списка чатов.
 * <p>
 * Это те же строки, что и в списке диалогов, только собранные в миниатюре: настоящие аватары
 * и имена из первых чатов, карточка вокруг строки и квадратный аватар со скруглением.
 * <p>
 * При включении режима строки плавно расходятся в карточки, разделитель растворяется,
 * аватар превращается из круга в квадрат, а имя становится жирнее. Выключение проигрывает
 * ту же анимацию назад.
 */
public class NKgramChatsPreview extends View {

    private static final long ANIM_DURATION = 320;

    /** Количество строк в превью. */
    private static final int ROWS = 3;
    private static final float ROW_GAP_DP = 5f;

    /** Поля карточки внутри строки. */
    private static final float CARD_INSET_H_DP = 2f;
    private static final float AVATAR_SIZE_DP = 52f;
    private static final float AVATAR_LEFT_DP = 11f;
    /** Радиус аватара в обычном виде (круг). */
    private static final float AVATAR_RADIUS_CLASSIC_DP = AVATAR_SIZE_DP / 2f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint namePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint messagePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint timePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint badgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private final RectF cardRect = new RectF();

    private final ImageReceiver[] receivers = new ImageReceiver[ROWS];
    private final AvatarDrawable[] avatars = new AvatarDrawable[ROWS];
    private final String[] names = new String[ROWS];
    private final String[] messages = new String[ROWS];
    private final String[] times = new String[ROWS];
    private final int[] badges = new int[ROWS];

    private final Typeface mediumTypeface = AndroidUtilities.bold();

    /** 0 — обычный список, 1 — новый вид. */
    private float progress;
    private float targetProgress;
    private ValueAnimator animator;

    public NKgramChatsPreview(Context context) {
        super(context);
        setLayerType(LAYER_TYPE_SOFTWARE, null);

        final String[] fallbackNames = {"Алексей", "Мария", "Рабочий чат"};
        final String[] fallbackMessages = {"Привет! Как дела?", "Отправил файлы, посмотри", "Созвон в 18:00?"};
        final String[] fallbackTimes = {"12:30", "11:05", "вчера"};

        fillDialogs();
        for (int i = 0; i < ROWS; i++) {
            if (TextUtils.isEmpty(names[i])) {
                names[i] = fallbackNames[i];
                avatars[i] = new AvatarDrawable();
                avatars[i].setInfo(i * 7 + 1, names[i], null);
            }
            if (TextUtils.isEmpty(messages[i])) {
                messages[i] = fallbackMessages[i];
            }
            if (TextUtils.isEmpty(times[i])) {
                times[i] = fallbackTimes[i];
            }
            if (i == 1) {
                badges[i] = 2;
            }
        }

        progress = targetProgress = SharedConfig.nkgram_chats_redesign ? 1f : 0f;
    }

    /** Берём первые настоящие диалоги, чтобы превью выглядело как живой список. */
    private void fillDialogs() {
        final int account = UserConfig.selectedAccount;
        final MessagesController messagesController = MessagesController.getInstance(account);
        final ArrayList<TLRPC.Dialog> dialogs = messagesController.getDialogs(0);
        int index = 0;
        for (int a = 0; a < dialogs.size() && index < ROWS; a++) {
            final TLRPC.Dialog dialog = dialogs.get(a);
            if (dialog == null || dialog.id == 0) {
                continue;
            }
            TLRPC.User user = null;
            TLRPC.Chat chat = null;
            if (DialogObject.isUserDialog(dialog.id)) {
                user = messagesController.getUser(dialog.id);
                if (user == null || UserObject.isDeleted(user)) {
                    continue;
                }
            } else {
                chat = messagesController.getChat(-dialog.id);
                if (chat == null) {
                    continue;
                }
            }
            names[index] = user != null
                    ? ContactsController.formatName(user.first_name, user.last_name)
                    : chat.title;
            avatars[index] = new AvatarDrawable();
            avatars[index].setInfo(account, user != null ? user : chat);
            receivers[index] = new ImageReceiver(this);
            receivers[index].setUseRoundForThumbDrawable(true);
            receivers[index].setAllowDecodeSingleFrame(true);
            receivers[index].setForUserOrChat(user != null ? user : chat, avatars[index], null, false, 0, true);
            index++;
        }
        for (int i = 0; i < ROWS; i++) {
            if (avatars[i] == null) {
                avatars[i] = new AvatarDrawable();
                avatars[i].setInfo(i * 7 + 1, names[i] == null ? "" : names[i], null);
            }
        }
    }

    /** Переключает превью между обычным и новым видом списка. */
    public void setRedesignEnabled(boolean enabled, boolean animate) {
        final float target = enabled ? 1f : 0f;
        targetProgress = target;
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (!animate || Math.abs(progress - target) < 0.001f) {
            progress = target;
            invalidate();
            return;
        }
        final ValueAnimator valueAnimator = ValueAnimator.ofFloat(progress, target);
        valueAnimator.setDuration(ANIM_DURATION);
        valueAnimator.setInterpolator(new DecelerateInterpolator(1.8f));
        valueAnimator.addUpdateListener(animation -> {
            progress = (float) animation.getAnimatedValue();
            invalidate();
        });
        valueAnimator.start();
        animator = valueAnimator;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(width, dp(4 + ROWS * nkgramRowHeightDp() + (ROWS - 1) * ROW_GAP_DP + 4));
    }

    /** Высота строки из настроек: превью показывает реальную плотность списка. */
    private static float nkgramRowHeightDp() {
        return Math.max(56f, Math.min(90f, SharedConfig.nkgram_list_row_height));
    }

    /** Радиус карточки и квадратного аватара из настроек. */
    private static float nkgramCardRadiusDp() {
        return SharedConfig.nkgramCardRadiusDp();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        for (ImageReceiver receiver : receivers) {
            if (receiver != null) {
                receiver.onAttachedToWindow();
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        for (ImageReceiver receiver : receivers) {
            if (receiver != null) {
                receiver.onDetachedFromWindow();
            }
        }
        if (animator != null) {
            animator.cancel();
            animator = null;
            progress = targetProgress;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final int width = getMeasuredWidth();
        final int height = getMeasuredHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        final float p = Math.max(0f, Math.min(1f, progress));
        final int base = Theme.getColor(Theme.key_windowBackgroundWhite);
        final int textColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);

        paint.setColor(base);
        paint.setAlpha(255);
        canvas.drawRect(0, 0, width, height, paint);

        float top = dp(4);
        for (int i = 0; i < ROWS; i++) {
            drawRow(canvas, i, top, width, p, base, textColor);
            top += dp(nkgramRowHeightDp()) + dp(ROW_GAP_DP);
        }
    }

    private void drawRow(Canvas canvas, int index, float top, int width, float p, int base, int textColor) {
        final float rowHeight = dp(nkgramRowHeightDp());
        final float bottom = top + rowHeight;

        // разделитель между строками: в новом виде растворяется под карточками
        if (p < 1f && index < ROWS - 1) {
            dividerPaint.setColor(Theme.getColor(Theme.key_divider));
            dividerPaint.setAlpha((int) (255 * (1f - p)));
            canvas.drawRect(dp(AVATAR_LEFT_DP + AVATAR_SIZE_DP + 9), bottom + dp(2), width, bottom + dp(2.5f), dividerPaint);
        }

        // карточка вокруг чата
        if (p > 0f) {
            cardRect.set(dp(CARD_INSET_H_DP), top, width - dp(CARD_INSET_H_DP), bottom);
            if (SharedConfig.nkgram_material3) {
                // M3: тональный контейнер, как в настоящем списке чатов — без обводки
                paint.setColor(org.telegram.ui.ActionBar.NkgramM3Colors.surfaceContainer());
                paint.setAlpha(255);
                canvas.drawRoundRect(cardRect, dp(nkgramCardRadiusDp()), dp(nkgramCardRadiusDp()), paint);
            } else {
                paint.setColor(ColorUtils.blendARGB(base, textColor, 0.045f));
                paint.setAlpha((int) (255 * p));
                canvas.drawRoundRect(cardRect, dp(nkgramCardRadiusDp()), dp(nkgramCardRadiusDp()), paint);

                strokePaint.setStyle(Paint.Style.STROKE);
                strokePaint.setStrokeWidth(dp(1));
                strokePaint.setColor(Theme.getColor(Theme.key_divider));
                strokePaint.setAlpha((int) (255 * p * 0.85f));
                canvas.drawRoundRect(cardRect, dp(nkgramCardRadiusDp()), dp(nkgramCardRadiusDp()), strokePaint);
                strokePaint.setAlpha(255);
            }
        }

        final float avatarSize = dp(AVATAR_SIZE_DP);
        final float avatarLeft = dp(AVATAR_LEFT_DP);
        final float avatarTop = top + (rowHeight - avatarSize) / 2f;
        final float radius = dp(AVATAR_RADIUS_CLASSIC_DP) + (dp(Math.min(nkgramCardRadiusDp(), AVATAR_SIZE_DP / 2f)) - dp(AVATAR_RADIUS_CLASSIC_DP)) * p;

        final ImageReceiver receiver = receivers[index];
        if (receiver != null) {
            receiver.setImageCoords(avatarLeft, avatarTop, avatarSize, avatarSize);
            receiver.setRoundRadius((int) radius);
            receiver.setAlpha(1f);
            receiver.draw(canvas);
        } else {
            final AvatarDrawable avatarDrawable = avatars[index];
            avatarDrawable.setBounds((int) avatarLeft, (int) avatarTop,
                    (int) (avatarLeft + avatarSize), (int) (avatarTop + avatarSize));
            avatarDrawable.setRoundRadius((int) radius);
            avatarDrawable.draw(canvas);
        }

        final float textLeft = avatarLeft + avatarSize + dp(11);
        final float timeRight = width - dp(15);

        namePaint.setColor(Theme.getColor(Theme.key_chats_name));
        namePaint.setTextSize(dp(16));
        namePaint.setTypeface(mediumTypeface);
        namePaint.setFakeBoldText(p > 0.5f);

        timePaint.setColor(Theme.getColor(Theme.key_chats_date));
        timePaint.setTextSize(dp(12));
        timePaint.setTextAlign(Paint.Align.RIGHT);

        final CharSequence time = TextUtils.ellipsize(times[index], timePaint, dp(44), TextUtils.TruncateAt.END);
        canvas.drawText(time, 0, time.length(), timeRight, top + rowHeight * 0.36f, timePaint);
        timePaint.setTextAlign(Paint.Align.LEFT);

        final float nameWidth = Math.max(dp(30), timeRight - dp(56) - textLeft);
        final CharSequence name = TextUtils.ellipsize(names[index], namePaint, nameWidth, TextUtils.TruncateAt.END);
        canvas.drawText(name, 0, name.length(), textLeft, top + rowHeight * 0.38f, namePaint);

        messagePaint.setColor(Theme.getColor(Theme.key_chats_message));
        messagePaint.setTextSize(dp(14));
        final CharSequence message = TextUtils.ellipsize(messages[index], messagePaint,
                Math.max(dp(30), width - dp(18) - textLeft), TextUtils.TruncateAt.END);
        canvas.drawText(message, 0, message.length(), textLeft, top + rowHeight * 0.70f, messagePaint);

        final int badge = badges[index];
        if (badge > 0) {
            final float badgeRadius = dp(9);
            final float badgeX = width - dp(14) - badgeRadius;
            final float badgeY = top + rowHeight * 0.62f;
            // NKgram: в Material 3 счётчик берёт акцент палитры
            badgePaint.setColor(SharedConfig.nkgram_material3
                    ? SharedConfig.nkgramAccentColor()
                    : Theme.getColor(Theme.key_chats_unreadCounter));
            canvas.drawCircle(badgeX, badgeY, badgeRadius, badgePaint);
            badgeTextPaint.setColor(SharedConfig.nkgram_material3
                    ? 0xFFFFFFFF
                    : Theme.getColor(Theme.key_chats_unreadCounterText));
            badgeTextPaint.setTextSize(dp(12));
            badgeTextPaint.setTypeface(mediumTypeface);
            badgeTextPaint.setTextAlign(Paint.Align.CENTER);
            final String value = String.valueOf(badge);
            canvas.drawText(value, badgeX, badgeY - (badgeTextPaint.ascent() + badgeTextPaint.descent()) / 2f, badgeTextPaint);
            badgeTextPaint.setTextAlign(Paint.Align.LEFT);
        }
    }

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }
}
