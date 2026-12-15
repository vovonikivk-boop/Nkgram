package org.telegram.ui.Components;

import android.content.Context;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NkgramWrappedStats;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.Theme;

import java.util.Calendar;

/**
 * NKgram Wrapped: строка-приглашение в списке чатов.
 * <p>
 * Появляется с 10 декабря по 1 января (и только если итоги ещё не смотрели),
 * выглядит как карточка чата: анимированная утка с конфетти, заголовок
 * «Посмотрите свои итоги года!» и подпись. Тап открывает Wrapped.
 */
public class NkgramWrappedBanner extends FrameLayout {

    /** Сезон итогов: 10 декабря — 1 января. */
    public static boolean isSeason() {
        final Calendar now = Calendar.getInstance();
        final int month = now.get(Calendar.MONTH);
        final int day = now.get(Calendar.DAY_OF_MONTH);
        if (month == Calendar.DECEMBER && day >= 10) {
            return true;
        }
        return month == Calendar.JANUARY && day <= 1;
    }

    /** Карточка в списке чатов: сезон + не смотрели + эффект включён. */
    public static boolean isEntryVisible() {
        if (!SharedConfig.nkgram_wrapped_enabled) {
            return false;
        }
        final int year = NkgramWrappedStats.currentWrappedYear();
        if (SharedConfig.nkgram_wrapped_seen_year >= year) {
            return false;
        }
        return isSeason();
    }

    public NkgramWrappedBanner(Context context) {
        super(context);
        setWillNotDraw(false);
        setBackground(createBackground());

        final NkgramWrappedDuckView duckView = new NkgramWrappedDuckView(context);
        addView(duckView, LayoutHelper.createFrame(54, 54, Gravity.LEFT | Gravity.CENTER_VERTICAL, 12, 0, 0, 0));

        final LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.CENTER_VERTICAL);
        final TextView titleView = new TextView(context);
        titleView.setText("Посмотрите свои итоги года!");
        titleView.setTextSize(15);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(0xFFFFFFFF);
        titleView.setSingleLine(true);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final TextView subtitleView = new TextView(context);
        subtitleView.setText("что вы делали в этом году");
        subtitleView.setTextSize(12);
        subtitleView.setTextColor(0xB3FFFFFF);
        subtitleView.setSingleLine(true);
        subtitleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        addView(texts, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                Gravity.LEFT | Gravity.CENTER_VERTICAL, 78, 0, 40, 0));

        final ImageView arrow = new ImageView(context);
        arrow.setImageResource(org.telegram.messenger.R.drawable.msg_arrowright);
        arrow.setColorFilter(0x99FFFFFF);
        addView(arrow, LayoutHelper.createFrame(20, 20, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 14, 0));

        setPadding(0, 0, 0, 0);
        setFocusable(true);
        setClickable(true);
    }

    private android.graphics.drawable.Drawable createBackground() {
        final boolean dark = Theme.isCurrentThemeDark();
        final android.graphics.drawable.GradientDrawable drawable = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                dark ? new int[]{0xFF221A3A, 0xFF2C1F46, 0xFF3A2350}
                        : new int[]{0xFFEDE7FF, 0xFFF3EDFF, 0xFFFFE9F4});
        drawable.setCornerRadius(AndroidUtilities.dp(18));
        drawable.setStroke(AndroidUtilities.dp(1), dark ? 0x33FFFFFF : 0x22000000);
        return drawable;
    }
}
