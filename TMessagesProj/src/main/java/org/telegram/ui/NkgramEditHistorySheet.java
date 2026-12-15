package org.telegram.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NkgramEditHistory;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;

/**
 * NKgram: шит «История изменений» — то, что открывается из меню сообщения.
 * <p>
 * Сверху идёт момент отправки: метка, время и исходный текст. Ниже — каждая
 * правка отдельной карточкой: «Изменено», время и новый текст. Версии лежат
 * в том же порядке, в котором их сохранил {@link NkgramEditHistory}, то есть
 * от исходной к текущей.
 * <p>
 * Высота списка ограничена половиной экрана, поэтому длинная история
 * прокручивается, а кнопка закрытия всегда остаётся на виду.
 */
public class NkgramEditHistorySheet extends BottomSheet {

    private static final int MAX_LIST_HEIGHT_FRACTION = 55; // % высоты экрана

    /**
     * Открывает историю для сообщения. Если записей ещё нет (сообщение правили
     * до того, как история начала копиться), показываем текущую версию — так
     * экран никогда не открывается пустым.
     */
    public static void show(Context context, MessageObject messageObject, Theme.ResourcesProvider resourcesProvider) {
        if (context == null || messageObject == null || messageObject.messageOwner == null) {
            return;
        }
        final ArrayList<NkgramEditHistory.Version> versions =
                NkgramEditHistory.get(messageObject.getDialogId(), messageObject.getId());
        if (versions.isEmpty()) {
            final int editDate = messageObject.messageOwner.edit_date;
            final int date = editDate != 0 ? editDate : messageObject.messageOwner.date;
            versions.add(new NkgramEditHistory.Version(messageObject.messageOwner.message, date, editDate != 0));
        }
        new NkgramEditHistorySheet(context, versions, resourcesProvider).show();
    }

    private NkgramEditHistorySheet(Context context, ArrayList<NkgramEditHistory.Version> versions, Theme.ResourcesProvider resourcesProvider) {
        super(context, false, resourcesProvider);

        final LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(NkgramM3Colors.surface());
        content.setPadding(dp(20), dp(10), dp(20), dp(18));

        final TextView title = new TextView(context);
        title.setText("История изменений");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        title.setTypeface(AndroidUtilities.bold());
        title.setTextColor(NkgramM3Colors.onSurface());
        content.addView(title, matchWrap(0, 0, 0, 0));

        final TextView subtitle = new TextView(context);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        subtitle.setTextColor(NkgramM3Colors.onSurfaceVariantSoft());
        final boolean onlyEdited = versions.size() == 1 && versions.get(0).edited;
        subtitle.setText(onlyEdited
                ? "Предыдущие версии не сохранились — история копится с этой версии"
                : "Версий: " + versions.size());
        content.addView(subtitle, matchWrap(0, 3, 0, 0));

        final LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < versions.size(); i++) {
            final View card = createCard(context, versions.get(i));
            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                lp.topMargin = dp(8);
            }
            list.addView(card, lp);
        }

        final MaxHeightScrollView scroll = new MaxHeightScrollView(context,
                AndroidUtilities.displaySize.y * MAX_LIST_HEIGHT_FRACTION / 100);
        scroll.setClipToPadding(false);
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(scroll, matchWrap(0, 14, 0, 0));

        final TextView button = new TextView(context);
        button.setText("Понятно");
        button.setGravity(Gravity.CENTER);
        button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        button.setTypeface(AndroidUtilities.bold());
        button.setTextColor(NkgramM3Colors.onPrimary());
        button.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(23), NkgramM3Colors.primary(), NkgramM3.alpha(NkgramM3Colors.primary(), 0.82f)));
        button.setOnClickListener(v -> dismiss());
        final LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        buttonParams.topMargin = dp(16);
        content.addView(button, buttonParams);

        setCustomView(content);
    }

    /** Карточка одной версии: метка с временем и сам текст. */
    private View createCard(Context context, NkgramEditHistory.Version version) {
        final LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(NkgramM3.shape(NkgramM3Colors.surfaceLow(), 18));
        card.setPadding(dp(14), dp(10), dp(14), dp(12));

        final TextView meta = new TextView(context);
        final String time = LocaleController.stringForMessageListDate(version.date);
        meta.setText((version.edited ? "Изменено" : "Отправлено") + " · " + time);
        meta.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        meta.setTypeface(AndroidUtilities.bold());
        meta.setLetterSpacing(0.02f);
        // акцентом помечаем правки, отправку — нейтрально
        meta.setTextColor(version.edited ? NkgramM3Colors.primary() : NkgramM3Colors.onSurfaceVariantSoft());
        card.addView(meta, matchWrap(0, 0, 0, 0));

        final TextView body = new TextView(context);
        final boolean hasText = !TextUtils.isEmpty(version.text);
        body.setText(hasText ? version.text : "Без текста");
        body.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        body.setLineSpacing(dp(2), 1f);
        body.setTextColor(hasText ? NkgramM3Colors.onSurface() : NkgramM3Colors.onSurfaceVariantSoft());
        if (!hasText) {
            body.setTypeface(Typeface.DEFAULT, Typeface.ITALIC);
        }
        card.addView(body, matchWrap(0, 6, 0, 0));
        return card;
    }

    /**
     * ScrollView, который не раздувается выше заданной высоты: без этого
     * длинная история растягивала бы шит на весь экран и прятала кнопку.
     */
    private static final class MaxHeightScrollView extends ScrollView {

        private final int maxHeight;

        MaxHeightScrollView(Context context, int maxHeight) {
            super(context);
            this.maxHeight = Math.max(AndroidUtilities.dp(80), maxHeight);
            setVerticalScrollBarEnabled(false);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            final int height = MeasureSpec.getSize(heightMeasureSpec);
            final int mode = MeasureSpec.getMode(heightMeasureSpec);
            final int cap = mode == MeasureSpec.UNSPECIFIED ? maxHeight : Math.min(maxHeight, height);
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
        }
    }

    private static LinearLayout.LayoutParams matchWrap(int left, int top, int right, int bottom) {
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return lp;
    }

    private static int dp(float value) {
        return AndroidUtilities.dp(value);
    }
}
