/*
 * NKgram: нижнее уведомление о значке.
 *
 * Появляется, когда нажимают на значок рядом с ником: крупная карточка снизу,
 * где большая картинка, название значка и описание, которое админ задал при
 * создании значка. Показывается поверх любого экрана (список чатов, профиль,
 * чат), поэтому карточка живёт прямо в decor view активности.
 */

package org.telegram.ui.Components;

import android.app.Activity;
import android.graphics.Bitmap;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NkgramBadges;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;

public class NkgramBadgeInfoView extends FrameLayout {

    private static final String TAG = "nkgram_badge_info";
    private static final long AUTO_HIDE_DELAY_MS = 5000;

    private final Runnable dismissRunnable = this::hide;
    private boolean dismissing;

    public static void show(android.content.Context context, NkgramBadges.Badge badge) {
        if (context == null || badge == null) {
            return;
        }
        final Activity activity = AndroidUtilities.findActivity(context);
        if (activity == null || activity.getWindow() == null) {
            return;
        }
        final View decor = activity.getWindow().getDecorView();
        if (!(decor instanceof ViewGroup)) {
            return;
        }
        final ViewGroup parent = (ViewGroup) decor;

        // Повторный тап по другому значку заменяет предыдущую карточку.
        final View previous = parent.findViewWithTag(TAG);
        if (previous != null) {
            parent.removeView(previous);
        }

        final NkgramBadgeInfoView view = new NkgramBadgeInfoView(activity, badge);
        view.setTag(TAG);
        final FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.BOTTOM);
        params.leftMargin = AndroidUtilities.dp(12);
        params.rightMargin = AndroidUtilities.dp(12);
        params.bottomMargin = AndroidUtilities.dp(16) + Math.max(0, AndroidUtilities.navigationBarHeight);
        parent.addView(view, params);
        parent.bringChildToFront(view);
        view.animateIn();
    }

    private NkgramBadgeInfoView(Activity activity, NkgramBadges.Badge badge) {
        super(activity);
        setClickable(true);
        setOnClickListener(v -> hide());

        final LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(14), AndroidUtilities.dp(16), AndroidUtilities.dp(14));
        card.setBackground(NkgramM3.shape(NkgramM3Colors.surfaceHigh(), 24));
        card.setElevation(AndroidUtilities.dp(8));

        final Bitmap bitmap = NkgramBadges.iconBlocking(badge);
        if (bitmap != null) {
            final ImageView icon = new ImageView(activity);
            icon.setImageBitmap(bitmap);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            card.addView(icon, LayoutHelper.createLinear(52, 52, Gravity.CENTER_VERTICAL, 0, 0, 16, 0));
        }

        final LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);

        final TextView label = new TextView(activity);
        label.setText("ЗНАЧОК NKGRAM");
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10);
        label.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        label.setLetterSpacing(0.08f);
        label.setTextColor(NkgramM3Colors.primary());
        column.addView(label, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final TextView title = new TextView(activity);
        title.setText(badge.name);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        title.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        title.setTextColor(NkgramM3Colors.onSurface());
        title.setMaxLines(2);
        final LinearLayout.LayoutParams titleParams = LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT);
        titleParams.topMargin = AndroidUtilities.dp(2);
        column.addView(title, titleParams);

        final String description = badge.description == null || badge.description.isEmpty()
                ? "Значок выдан администратором NKgram."
                : badge.description;
        final TextView subtitle = new TextView(activity);
        subtitle.setText(description);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        subtitle.setTextColor(NkgramM3Colors.onSurfaceVariant());
        subtitle.setMaxLines(5);
        subtitle.setLineSpacing(AndroidUtilities.dp(1), 1f);
        final LinearLayout.LayoutParams subtitleParams = LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT);
        subtitleParams.topMargin = AndroidUtilities.dp(3);
        column.addView(subtitle, subtitleParams);

        card.addView(column, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));
        addView(card, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void animateIn() {
        setAlpha(0f);
        setTranslationY(AndroidUtilities.dp(28));
        animate().alpha(1f).translationY(0f)
                .setDuration(220)
                .setInterpolator(NkgramM3.emphasizedDecelerate())
                .start();
        postDelayed(dismissRunnable, AUTO_HIDE_DELAY_MS);
    }

    private void hide() {
        if (dismissing) {
            return;
        }
        dismissing = true;
        removeCallbacks(dismissRunnable);
        animate().alpha(0f).translationY(AndroidUtilities.dp(28))
                .setDuration(180)
                .withEndAction(() -> {
                    final ViewGroup parent = (ViewGroup) getParent();
                    if (parent != null) {
                        parent.removeView(this);
                    }
                })
                .start();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(dismissRunnable);
        super.onDetachedFromWindow();
    }
}
