/*
 * NKgram: единая точка подключения значка к любому нику.
 *
 * В приложении ник рисуется десятком разных ячеек (участники, админы, звонок,
 * «поделиться», инвайты, подсказки участников и т.д.). Чтобы не повторять в
 * каждой из них одну и ту же логику, весь код сводится к этим методам:
 *
 *   bind(view, name, user, chat, account) — поставить текст с значком;
 *   bind(view, name, dialogId, account)   — то же для ячеек без TLRPC-объекта;
 *   name(name, user, chat, account)       — тот же текст без view (для layout'ов).
 *
 * Значок всегда один и тот же для человека: он ищется по публичному username,
 * который сервер привязал к картинке.
 */

package org.telegram.ui.Components;

import android.widget.TextView;

import org.telegram.messenger.NkgramBadges;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.SimpleTextView;

public class NkgramBadgeHelper {

    /** Значок для пары user/chat. */
    public static NkgramBadges.Badge badge(TLRPC.User user, TLRPC.Chat chat, int account) {
        if (user != null) {
            return NkgramBadges.badgeFor(user.id, account);
        }
        if (chat != null) {
            return NkgramBadges.badgeFor(-chat.id, account);
        }
        return null;
    }

    /** Текст имени с значком (для StaticLayout и простых TextView). */
    public static CharSequence name(CharSequence name, TLRPC.User user, TLRPC.Chat chat, int account) {
        if (name == null) {
            return "";
        }
        return NkgramBadges.decorate(name, badge(user, chat, account));
    }

    /** Текст имени с значком по готовому dialogId. */
    public static CharSequence name(CharSequence name, long dialogId, int account) {
        if (name == null) {
            return "";
        }
        return NkgramBadges.decorate(name, NkgramBadges.badgeFor(dialogId, account));
    }

    /** Обычный TextView: только картинка, без реакции на тап. */
    public static void bind(TextView view, CharSequence name, TLRPC.User user, TLRPC.Chat chat, int account) {
        if (view == null) {
            return;
        }
        view.setText(name(name, user, chat, account));
    }

    /** Обычный TextView по dialogId (ячейки без TLRPC-объекта). */
    public static void bind(TextView view, CharSequence name, long dialogId, int account) {
        if (view == null) {
            return;
        }
        view.setText(name(name, dialogId, account));
    }

    /** SimpleTextView: картинка + тап по ней показывает описание значка. */
    public static void bind(SimpleTextView view, CharSequence name, TLRPC.User user, TLRPC.Chat chat, int account) {
        if (view == null) {
            return;
        }
        bind(view, name, badge(user, chat, account));
    }

    /** SimpleTextView по dialogId (например, контакт, которого ещё нет в кэше). */
    public static void bind(SimpleTextView view, CharSequence name, long dialogId, int account) {
        if (view == null) {
            return;
        }
        bind(view, name, NkgramBadges.badgeFor(dialogId, account));
    }

    /** SimpleTextView по dialogId в текущем аккаунте. */
    public static void bind(SimpleTextView view, CharSequence name, long dialogId) {
        bind(view, name, dialogId, UserConfig.selectedAccount);
    }

    private static void bind(SimpleTextView view, CharSequence name, NkgramBadges.Badge badge) {
        if (badge == null) {
            view.setText(name == null ? "" : name);
            view.setNkgramBadgeSpan(null);
            return;
        }
        final NkgramBadgeSpan[] spans = new NkgramBadgeSpan[1];
        view.setText(NkgramBadges.decorate(name == null ? "" : name, badge, spans));
        view.setNkgramBadgeSpan(spans[0]);
        view.setNkgramBadgeClickListener(() -> {
            if (spans[0] != null) {
                NkgramBadges.showInfo(view.getContext(), spans[0].badge);
            }
        });
    }
}
