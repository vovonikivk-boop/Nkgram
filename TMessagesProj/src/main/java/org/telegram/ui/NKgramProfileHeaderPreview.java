package org.telegram.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;

/**
 * NKgram: превью нового вида профиля.
 * <p>
 * Это настоящий кусок экрана профиля в миниатюре: верхняя панель, шапка, аватар с фотографией
 * пользователя, имя, статус и строки содержимого. Данные берутся из своего аккаунта.
 * <p>
 * Когда в настройках включают «Новый вид профиля», превью не просто перерисовывается: аватар
 * переезжает из центра влево, имя и статус уходят вправо, фото-обложка растворяется, а шапка
 * заливается выбранным цветом. Выключение проигрывает ту же анимацию назад.
 */
public class NKgramProfileHeaderPreview extends View {

    /** Фон шапки как в остальном приложении. */
    public static final int BG_THEME = 0;
    /** Фон шапки — цвет профиля. */
    public static final int BG_PROFILE_COLOR = 1;
    /** Фон шапки — свой цвет из настроек. */
    public static final int BG_CUSTOM = 2;

    private static final long ANIM_DURATION = 340;
    /** Поля карточки внутри view. */
    private static final float CARD_PADDING_DP = 10f;
    private static final float CARD_RADIUS_DP = 18f;
    private static final float ACTION_BAR_DP = 50f;
    /** Высота шапки под панелью в новом виде. */
    private static final float HEADER_COMPACT_DP = 108f;
    /** Диаметр аватара в превью. */
    private static final float AVATAR_DP = 76f;
    /** Нижняя граница фото-обложки в обычном виде. */
    private static final float COVER_CLASSIC_DP = 182f;
    private static final float ROW_HEIGHT_DP = 42f;
    private static final float ROW_GAP_DP = 6f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint coverPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint namePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint statusPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint valuePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private final RectF cardRect = new RectF();
    private final RectF rowRect = new RectF();
    private final Rect coverSrc = new Rect();
    private final RectF coverDst = new RectF();
    private final Path clipPath = new Path();

    private final AvatarDrawable avatarDrawable = new AvatarDrawable();
    private final ImageReceiver avatarReceiver;
    private final ImageReceiver coverReceiver;
    private final TLRPC.User user;

    private String userName = "NKgram";
    private String userStatus = "в сети";
    private String usernameValue = "не задано";
    private String phoneValue = "не задано";
    private int profileColor;

    /** 0 — обычный профиль, 1 — новый вид. */
    private float progress;
    private float targetProgress;
    private ValueAnimator animator;

    public NKgramProfileHeaderPreview(Context context) {
        super(context);
        setLayerType(LAYER_TYPE_SOFTWARE, null);

        titlePaint.setTypeface(AndroidUtilities.bold());
        namePaint.setTypeface(AndroidUtilities.bold());
        labelPaint.setTextSize(dp(13));
        valuePaint.setTextSize(dp(13));

        user = UserConfig.getInstance(UserConfig.selectedAccount).getCurrentUser();
        if (user != null) {
            final String fullName = UserObject.getUserName(user);
            if (!TextUtils.isEmpty(fullName)) {
                userName = fullName;
            }
            userStatus = LocaleController.formatUserStatus(UserConfig.selectedAccount, user);
            if (!TextUtils.isEmpty(user.username)) {
                usernameValue = "@" + user.username;
            }
            phoneValue = maskPhone(user.phone);
            avatarDrawable.setInfo(user);
            avatarDrawable.setProfile(true);
            profileColor = AvatarDrawable.getProfileColorForId(user.id, null);
        } else {
            // пользователь ещё не загружен: рисуем цветной кружок, а не чёрный
            profileColor = Theme.getColor(Theme.key_avatar_backgroundBlue);
            avatarDrawable.setInfo(0, "N", "K");
            avatarDrawable.setProfile(true);
        }

        avatarReceiver = new ImageReceiver(this);
        avatarReceiver.setUseRoundForThumbDrawable(true);
        avatarReceiver.setRoundRadius(dp(AVATAR_DP / 2f));
        avatarReceiver.setAllowDecodeSingleFrame(true);
        if (user != null) {
            avatarReceiver.setForUserOrChat(user, avatarDrawable, null, false, 0, true);
        }

        coverReceiver = new ImageReceiver(this);
        final ImageLocation coverLocation = user != null
                ? ImageLocation.getForUserOrChat(user, ImageLocation.TYPE_SMALL) : null;
        if (coverLocation != null) {
            coverReceiver.setImage(coverLocation, "160_160",
                    ImageLocation.getForUserOrChat(user, ImageLocation.TYPE_STRIPPED), "50_50_b",
                    (Drawable) null, user, 0);
        }

        progress = targetProgress = SharedConfig.nkgram_profile_redesign ? 1f : 0f;
    }

    /** Цвет, которым закрашивается шапка при текущих настройках. */
    public static int resolveHeaderColor(int mode, int customColor, int profileColor) {
        if (mode == BG_CUSTOM && customColor != 0) {
            return customColor;
        }
        if (mode == BG_PROFILE_COLOR) {
            return profileColor;
        }
        return Theme.getColor(Theme.key_windowBackgroundGray);
    }

    /** Подпись для строки настроек с выбранным цветом. */
    public static String colorLabel(int color) {
        if (color == 0) {
            return "По умолчанию";
        }
        return String.format(java.util.Locale.US, "#%06X", 0xFFFFFF & color);
    }

    /** Цвет текста поверх фона: тёмный на светлом, белый на тёмном. */
    public static int contrastColor(int background) {
        return AndroidUtilities.computePerceivedBrightness(background) > .6f ? 0xff101010 : Color.WHITE;
    }

    private static String maskPhone(String phone) {
        if (TextUtils.isEmpty(phone)) {
            return "не задано";
        }
        if (phone.length() <= 5) {
            return phone;
        }
        return phone.substring(0, 3) + " ••• •• " + phone.substring(phone.length() - 2);
    }

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }

    private static float lerp(float start, float end, float t) {
        return start + (end - start) * t;
    }

    /** Переключает превью между обычным и новым видом профиля. */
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

    /** Высота у превью фиксированная: в карточке настроек у него нет своего содержимого. */
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(width, dp(276));
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        avatarReceiver.onAttachedToWindow();
        coverReceiver.onAttachedToWindow();
    }

    @Override
    protected void onDetachedFromWindow() {
        avatarReceiver.onDetachedFromWindow();
        coverReceiver.onDetachedFromWindow();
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
        cardRect.set(
                dp(CARD_PADDING_DP), dp(2),
                width - dp(CARD_PADDING_DP), height - dp(8));

        clipPath.reset();
        clipPath.addRoundRect(cardRect, dp(CARD_RADIUS_DP), dp(CARD_RADIUS_DP), Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clipPath);

        // фон содержимого профиля
        paint.setAlpha(255);
        paint.setColor(Theme.getColor(Theme.key_windowBackgroundGray));
        canvas.drawRect(cardRect, paint);

        final int headerColor = resolveHeaderColor(
                SharedConfig.nkgram_profile_header_bg,
                SharedConfig.nkgram_profile_header_bg_color,
                profileColor);
        final int onHeader = contrastColor(headerColor);

        final float headerBottom = lerp(
                cardRect.top + dp(COVER_CLASSIC_DP),
                cardRect.top + dp(ACTION_BAR_DP + HEADER_COMPACT_DP),
                p);

        // фото-обложка: в обычном виде видна, в новом растворяется
        final Bitmap cover = coverReceiver.getBitmap();
        final boolean hasCover = cover != null && !cover.isRecycled();
        if (hasCover && p < 1f) {
            coverPaint.setAlpha((int) (255 * (1f - p)));
            drawCenterCrop(canvas, cover, cardRect.left, cardRect.top, cardRect.right, headerBottom);
            coverPaint.setAlpha(255);

            // затемнение снизу, чтобы белые имя и статус читались на любом фото
            scrimPaint.setShader(new LinearGradient(0, headerBottom - dp(78), 0, headerBottom,
                    new int[]{0x00000000, 0x77000000}, null, Shader.TileMode.CLAMP));
            scrimPaint.setAlpha((int) (255 * (1f - p)));
            canvas.drawRect(cardRect.left, headerBottom - dp(78), cardRect.right, headerBottom, scrimPaint);
            scrimPaint.setAlpha(255);
            scrimPaint.setShader(null);
        }

        // фон шапки нового вида
        if (p > 0f) {
            paint.setColor(headerColor);
            paint.setAlpha((int) (255 * p));
            canvas.drawRect(cardRect.left, cardRect.top, cardRect.right, headerBottom, paint);
            paint.setAlpha(255);
        }

        // строки содержимого проявляются вместе с новым видом
        final float rowsTop = headerBottom + dp(8);
        final int rowsAlpha = (int) (255 * Math.min(1f, p));
        if (rowsAlpha > 4) {
            drawRow(canvas, rowsTop, rowsAlpha, "Имя пользователя", usernameValue);
            drawRow(canvas, rowsTop + dp(ROW_HEIGHT_DP + ROW_GAP_DP), rowsAlpha, "Номер телефона", phoneValue);
        }

        // верхняя панель
        final int chromeColor = ColorUtils.blendARGB(
                hasCover ? Color.WHITE : Theme.getColor(Theme.key_actionBarDefaultIcon),
                onHeader, p);
        drawChrome(canvas, chromeColor);

        // аватар
        final float avatarSize = dp(AVATAR_DP);
        final float classicAvatarX = cardRect.centerX() - avatarSize / 2f;
        final float compactAvatarX = cardRect.left + dp(16);
        final float avatarX = lerp(classicAvatarX, compactAvatarX, p);
        final float classicAvatarY = cardRect.top + dp(ACTION_BAR_DP) + dp(4);
        final float compactAvatarY = cardRect.top + dp(ACTION_BAR_DP + (HEADER_COMPACT_DP - AVATAR_DP) / 2f);
        final float avatarY = lerp(classicAvatarY, compactAvatarY, p);
        drawAvatar(canvas, avatarX, avatarY, avatarSize);

        // имя и статус
        final int classicNameColor = hasCover ? Color.WHITE : Theme.getColor(Theme.key_profile_title);
        final int classicStatusColor = hasCover
                ? 0xB3FFFFFF : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2);
        final int nameColor = ColorUtils.blendARGB(classicNameColor, onHeader, p);
        final int statusColor = ColorUtils.blendARGB(classicStatusColor, Theme.multAlpha(onHeader, .72f), p);

        final float compactTextLeft = compactAvatarX + avatarSize + dp(12);
        final float compactTextWidth = Math.max(dp(40), cardRect.right - dp(16) - compactTextLeft);
        final float classicTextWidth = cardRect.width() - dp(40);
        final float textWidth = lerp(classicTextWidth, compactTextWidth, p);

        final float compactNameBaseline = compactAvatarY + avatarSize / 2f - dp(2);
        final float compactStatusBaseline = compactNameBaseline + dp(17);
        final float classicNameBaseline = classicAvatarY + avatarSize + dp(20);
        final float classicStatusBaseline = classicNameBaseline + dp(18);
        final float nameBaseline = lerp(classicNameBaseline, compactNameBaseline, p);
        final float statusBaseline = lerp(classicStatusBaseline, compactStatusBaseline, p);

        namePaint.setColor(nameColor);
        namePaint.setTextSize(dp(18));
        final CharSequence name = TextUtils.ellipsize(userName, namePaint, textWidth, TextUtils.TruncateAt.END);
        final float nameWidth = namePaint.measureText(name, 0, name.length());
        final float nameX = lerp(cardRect.centerX() - nameWidth / 2f, compactTextLeft, p);
        canvas.drawText(name, 0, name.length(), nameX, nameBaseline, namePaint);

        statusPaint.setColor(statusColor);
        statusPaint.setTextSize(dp(13.5f));
        final CharSequence status = TextUtils.ellipsize(userStatus, statusPaint, textWidth, TextUtils.TruncateAt.END);
        final float statusWidth = statusPaint.measureText(status, 0, status.length());
        final float statusX = lerp(cardRect.centerX() - statusWidth / 2f, compactTextLeft, p);
        canvas.drawText(status, 0, status.length(), statusX, statusBaseline, statusPaint);

        canvas.restore();

        // рамка, чтобы карточка не сливалась с фоном настроек
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(1));
        strokePaint.setColor(Theme.getColor(Theme.key_divider));
        canvas.drawRoundRect(cardRect, dp(CARD_RADIUS_DP), dp(CARD_RADIUS_DP), strokePaint);
    }

    private void drawAvatar(Canvas canvas, float x, float y, float size) {
        if (user != null) {
            avatarReceiver.setImageCoords(x, y, size, size);
            avatarReceiver.setAlpha(1f);
            avatarReceiver.draw(canvas);
        } else {
            avatarDrawable.setBounds((int) x, (int) y, (int) (x + size), (int) (y + size));
            avatarDrawable.setRoundRadius((int) (size / 2f));
            avatarDrawable.draw(canvas);
        }
    }

    private void drawChrome(Canvas canvas, int color) {
        final float centerY = cardRect.top + dp(ACTION_BAR_DP) / 2f;
        final float left = cardRect.left + dp(18);
        final float right = cardRect.right - dp(18);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(2));
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setColor(color);
        final float chevronX = left + dp(2);
        clipPath.reset();
        clipPath.moveTo(chevronX + dp(7), centerY - dp(7));
        clipPath.lineTo(chevronX, centerY);
        clipPath.lineTo(chevronX + dp(7), centerY + dp(7));
        canvas.drawPath(clipPath, strokePaint);

        titlePaint.setColor(color);
        titlePaint.setTextSize(dp(16));
        titlePaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("Профиль", cardRect.centerX(),
                centerY - (titlePaint.ascent() + titlePaint.descent()) / 2f, titlePaint);
        titlePaint.setTextAlign(Paint.Align.LEFT);

        paint.setColor(color);
        for (int i = 0; i < 3; i++) {
            canvas.drawCircle(right - dp(2) - i * dp(5), centerY, dp(1.6f), paint);
        }
    }

    private void drawRow(Canvas canvas, float top, int alpha, String label, String value) {
        final float left = cardRect.left + dp(12);
        final float right = cardRect.right - dp(12);
        final float bottom = Math.min(cardRect.bottom, top + dp(ROW_HEIGHT_DP));
        rowRect.set(left, top, right, bottom);

        paint.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        paint.setAlpha(alpha);
        canvas.drawRoundRect(rowRect, dp(14), dp(14), paint);
        paint.setAlpha(255);

        final float baseline = top + dp(26);

        labelPaint.setColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        labelPaint.setAlpha(alpha);
        canvas.drawText(label, 0, label.length(), left + dp(14), baseline, labelPaint);
        labelPaint.setAlpha(255);

        valuePaint.setColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        valuePaint.setAlpha(alpha);
        valuePaint.setTextAlign(Paint.Align.RIGHT);
        final CharSequence ellipsized = TextUtils.ellipsize(
                value, valuePaint, (right - left) * 0.48f, TextUtils.TruncateAt.END);
        canvas.drawText(ellipsized, 0, ellipsized.length(), right - dp(14), baseline, valuePaint);
        valuePaint.setTextAlign(Paint.Align.LEFT);
        valuePaint.setAlpha(255);
    }

    /** Рисует фото без искажений: заполняет область, обрезая лишнее по краям. */
    private void drawCenterCrop(Canvas canvas, Bitmap bitmap, float left, float top, float right, float bottom) {
        final float dstWidth = right - left;
        final float dstHeight = bottom - top;
        if (dstWidth <= 0 || dstHeight <= 0) {
            return;
        }
        final float srcWidth = bitmap.getWidth();
        final float srcHeight = bitmap.getHeight();
        float cropWidth = srcWidth;
        float cropHeight = srcHeight;
        if (srcWidth / srcHeight > dstWidth / dstHeight) {
            cropWidth = srcHeight * dstWidth / dstHeight;
        } else {
            cropHeight = srcWidth * dstHeight / dstWidth;
        }
        final float cropLeft = (srcWidth - cropWidth) / 2f;
        final float cropTop = (srcHeight - cropHeight) / 2f;
        coverSrc.set((int) cropLeft, (int) cropTop,
                (int) (cropLeft + cropWidth), (int) (cropTop + cropHeight));
        coverDst.set(left, top, right, bottom);
        canvas.drawBitmap(bitmap, coverSrc, coverDst, coverPaint);
    }
}
