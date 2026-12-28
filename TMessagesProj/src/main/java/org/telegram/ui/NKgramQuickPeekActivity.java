package org.telegram.ui;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.dynamicanimation.animation.DynamicAnimation;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.ContactsController;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.DrawerLayoutContainer;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramMotionBlur;
import org.telegram.ui.Components.NkgramSpring;

import java.util.ArrayList;

/**
 * NKgram: быстрый просмотр чата («peek» как на iOS).
 * <p>
 * Открывается долгим нажатием на диалог: список чатов уходит в размытие, а поверх появляется
 * компактная карточка с настоящим чатом — без отметки сообщений прочитанными
 * (см. {@code ChatActivity#nkgramQuickPeek}).
 * <p>
 * Карточка уже и ниже экрана, приподнята над центром и держит скругление 20dp. Появляется
 * «желейно» — масштаб и прозрачность тянутся пружиной. Потянув шапку вниз больше чем на
 * {@link #SWIPE_DOWN_THRESHOLD_DP}, чат раскрывается целиком ({@link #RESULT_OPEN}),
 * короткий свайп возвращает карточку пружиной на место; закрыть превью можно кнопкой
 * «Назад» в шапке или тапом по затемнённому фону.
 * <p>
 * Фон под карточкой — снимок окна списка чатов, размытый через {@link RenderEffect}
 * (Android 12+) либо уменьшением и растяжением на более старых версиях.
 * <p>
 * Оформление следует пресету приложения: в Material 3 карточка берёт тональную
 * поверхность, в «Классике» — обычные цвета темы.
 */
public class NKgramQuickPeekActivity extends BasePermissionsActivity implements INavigationLayout.INavigationLayoutDelegate {

    public static final String EXTRA_DIALOG_ID = "dialog_id";
    public static final String EXTRA_ACCOUNT = "account";

    /** Возврат в список с включённым режимом выделения этого диалога. */
    public static final int RESULT_EDIT = 1001;
    /** Открыть чат целиком, как обычным нажатием. */
    public static final int RESULT_OPEN = 1002;

    /* ---------------------------- Геометрия карточки ---------------------------- */

    private static final int CARD_SIDE_MARGIN_DP = 32;
    private static final int CARD_RADIUS_DP = 20;
    /** Минимальный отступ карточки от статус-бара. */
    private static final int CARD_MIN_TOP_DP = 12;
    /** Насколько карточка поднята над центром экрана — снизу остаётся больше воздуха. */
    private static final int CARD_RAISE_DP = 40;
    /** Высота карточки как доля высоты экрана (60–70%). */
    private static final float CARD_HEIGHT_FRACTION = 0.66f;

    /** Внутренние отступы контента: сообщения не прилипают к краям карточки, dp. */
    private static final int CARD_CONTENT_SIDE_DP = 8;
    private static final int CARD_CONTENT_TOP_DP = 56;
    private static final int CARD_CONTENT_BOTTOM_DP = 8;

    /** Плавающая пилюля с именем: отступ сверху, радиус и цвета. */
    private static final int TITLE_PILL_TOP_DP = 12;
    private static final int TITLE_PILL_RADIUS_DP = 20;
    private static final int TITLE_PILL_BG = 0xCC1F1F1F;
    private static final int TITLE_PILL_TEXT = 0xFFFFFFFF;
    private static final int TITLE_PILL_SUBTITLE = 0xB3FFFFFF;

    /* ------------------------------- Свайп вниз ------------------------------- */

    /** Порог, после которого карточка уезжает и открывает чат целиком, dp. */
    private static final int SWIPE_DOWN_THRESHOLD_DP = 80;
    /** Высота верхней зоны карточки (шапка чата), с которой начинается свайп, dp. */
    private static final int HEADER_DRAG_AREA_DP = 64;

    /* -------------------------------- Пружины -------------------------------- */

    /** Стартовый масштаб «желейного» появления. */
    private static final float JELLY_START_SCALE = 0.85f;
    /** «Желе»: dampingRatio < 1 даёт заметный, но не истеричный перелёт. */
    private static final float JELLY_DAMPING_RATIO = 0.6f;
    private static final float JELLY_STIFFNESS = 400f;
    /** Возврат карточки на место после короткого свайпа. */
    private static final float RETURN_DAMPING_RATIO = 0.75f;
    private static final float RETURN_STIFFNESS = 500f;

    /* ------------------------------- Размытие фона ------------------------------- */

    /** Радиус размытия снимка списка чатов, dp. Меньше радиус — дешевле каждый кадр. */
    private static final float BLUR_RADIUS_DP = 16;
    /** Снимок окна снимаем в уменьшенном виде: под размытием детали не нужны. */
    private static final float BACKDROP_SCALE = 0.3f;
    /** Во сколько раз уменьшаем снимок на Android 11 и ниже, где нет RenderEffect. */
    private static final int BACKDROP_DOWNSCALE = 8;

    /**
     * Снимок окна, поверх которого открывается превью. Ставится из {@code DialogsActivity}
     * перед {@code startActivityForResult}: своё окно превью-активити снять не может.
     */
    private static Bitmap pendingBackdrop;

    private final ArrayList<BaseFragment> fragmentsStack = new ArrayList<>();

    private INavigationLayout actionBarLayout;
    private DrawerLayoutContainer drawerLayoutContainer;

    private FrameLayout root;
    private ImageView backdropView;
    private View scrim;
    private PeekCard card;
    /** Пилюля с именем — висит поверх чата. */
    private LinearLayout titlePill;
    private LinearLayout peekActionsMenu;
    private LinearLayout titlePillText;
    private ImageView titlePillRead;
    /** Вложенный чат: нужен, чтобы прятать шапку и поле ввода. */
    private ChatActivity peekChat;

    /** Снимок, который сейчас показан в {@link #backdropView} — нужен, чтобы его освободить. */
    private Bitmap backdropBitmap;
    /** Размытие ещё не включено (делаем это после первого кадра). */
    private boolean blurPending;

    private long dialogId;
    private boolean closing;
    private boolean animationStarted;
    private int cardRadius;

    /** Отложенные задачи держим полями, чтобы снять их в onDestroy и не держать Activity. */
    private final Runnable showRunnable = this::animateShow;
    private final Runnable blurRunnable = this::enableBackdropBlur;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ApplicationLoader.postInitApplication();

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setTheme(R.style.Theme_TMessages_QuickPeek);

        super.onCreate(savedInstanceState);

        currentAccount = getIntent().getIntExtra(EXTRA_ACCOUNT, UserConfig.selectedAccount);
        dialogId = getIntent().getLongExtra(EXTRA_DIALOG_ID, 0);
        if (!UserConfig.isValidAccount(currentAccount) || dialogId == 0 || DialogObject.isEncryptedDialog(dialogId)) {
            clearBackdrop();
            finish();
            return;
        }

        // окно прозрачное: под карточкой либо размытый снимок, либо живой список чатов
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (getWindow().getDecorView() != null) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
        AndroidUtilities.setLightStatusBar(getWindow(), !Theme.isCurrentThemeDark());

        // ChatActivity при создании сам готовит chat-ресурсы, а диалоговые нам не нужны —
        // лишний проход Theme.createChatResources только задерживал открытие

        final boolean m3 = SharedConfig.nkgram_material3;
        cardRadius = AndroidUtilities.dp(CARD_RADIUS_DP);
        final boolean animated = animationsEnabled();

        root = new FrameLayout(this);

        // 1. фон: размытый снимок списка чатов
        backdropView = new ImageView(this);
        backdropView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdropView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(backdropView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final boolean hasBackdrop = applyBackdrop();

        // 2. затемнение: поверх размытого фона хватает лёгкой вуали
        scrim = new View(this);
        scrim.setBackgroundColor(hasBackdrop
                ? (m3 ? 0x33000000 : 0x40000000)
                : (m3 ? 0x73000000 : 0x59000000));
        root.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3. карточка чата: уже, ниже экрана и приподнята над центром
        card = new PeekCard(this);
        card.setBackgroundColor(m3 ? NkgramM3Colors.surface() : Theme.getColor(Theme.key_windowBackgroundWhite));
        card.setClipToOutline(true);
        card.setElevation(AndroidUtilities.dp(18));
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cardRadius);
            }
        });
        if (animated) {
            // стартовое состояние «желе» ставим до раскладки, чтобы не было скачка
            card.setScaleX(JELLY_START_SCALE);
            card.setScaleY(JELLY_START_SCALE);
            card.setTranslationY(AndroidUtilities.dp(18));
        }

        final int displayHeight = AndroidUtilities.displaySize.y > 0
                ? AndroidUtilities.displaySize.y
                : getResources().getDisplayMetrics().heightPixels;
        final int cardHeight = Math.max(AndroidUtilities.dp(280),
                Math.round(displayHeight * CARD_HEIGHT_FRACTION));
        final int minTop = AndroidUtilities.statusBarHeight + AndroidUtilities.dp(CARD_MIN_TOP_DP);
        final int cardTop = Math.max(minTop,
                (displayHeight - cardHeight) / 2 - AndroidUtilities.dp(CARD_RAISE_DP));

        final FrameLayout.LayoutParams cardParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, cardHeight, Gravity.TOP);
        cardParams.leftMargin = AndroidUtilities.dp(CARD_SIDE_MARGIN_DP);
        cardParams.rightMargin = AndroidUtilities.dp(CARD_SIDE_MARGIN_DP);
        cardParams.topMargin = cardTop;
        root.addView(card, cardParams);
        root.setOnClickListener(v -> {
            if (peekActionsMenu != null) {
                hideActionsMenu();
            } else {
                close();
            }
        });

        // чат занимает всю карточку: нижней панели с кнопками больше нет
        actionBarLayout = INavigationLayout.newLayout(this, false);
        actionBarLayout.setRemoveActionBarExtraHeight(true);
        actionBarLayout.setInBubbleMode(true);

        drawerLayoutContainer = new DrawerLayoutContainer(this);
        // контент с внутренними отступами: сообщения не прилипают к краям карточки,
        // а сверху остаётся место под плавающую пилюлю с именем
        final FrameLayout.LayoutParams chatParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        chatParams.leftMargin = AndroidUtilities.dp(CARD_CONTENT_SIDE_DP);
        chatParams.rightMargin = AndroidUtilities.dp(CARD_CONTENT_SIDE_DP);
        chatParams.topMargin = AndroidUtilities.dp(CARD_CONTENT_TOP_DP);
        chatParams.bottomMargin = AndroidUtilities.dp(CARD_CONTENT_BOTTOM_DP);
        card.addView(drawerLayoutContainer, chatParams);

        // пилюля с именем висит поверх чата, как в iOS; долгое нажатие — меню действий
        titlePill = createTitlePill();
        final FrameLayout.LayoutParams pillParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        pillParams.topMargin = AndroidUtilities.dp(TITLE_PILL_TOP_DP);
        card.addView(titlePill, pillParams);
        final FrameLayout chatContainer = new FrameLayout(this);
        drawerLayoutContainer.addView(chatContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        chatContainer.addView(actionBarLayout.getView(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        drawerLayoutContainer.setParentActionBarLayout(actionBarLayout);
        actionBarLayout.setDrawerLayoutContainer(drawerLayoutContainer);
        actionBarLayout.setFragmentStack(fragmentsStack);
        actionBarLayout.setDelegate(this);

        setContentView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        boolean opened;
        try {
            opened = openChat();
        } catch (Exception e) {
            FileLog.e(e);
            opened = false;
        }
        if (!opened) {
            // чат создать не удалось — пустую карточку показывать незачем
            FileLog.e("NKgramQuickPeek: failed to open chat " + dialogId);
            finish();
            return;
        }
        bindTitlePill();
        // в превью нет ни шапки, ни строки ввода — только сообщения и пилюля
        applyPeekChrome();
        if (animated) {
            // анимацию запускаем после первого, самого тяжёлого кадра (раскладка чата),
            // иначе пружины стартуют вместе с ней и первые кадры рвутся
            scheduleShowAnimation();
        } else {
            animateShow();
        }
    }

    /** Ждёт первый кадр и только потом запускает появление. */
    private void scheduleShowAnimation() {
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                final ViewTreeObserver observer = root.getViewTreeObserver();
                if (observer.isAlive()) {
                    observer.removeOnPreDrawListener(this);
                }
                // ещё один кадр запаса: первый уже занят раскладкой и отрисовкой чата
                root.removeCallbacks(showRunnable);
                root.post(showRunnable);
                return true;
            }
        });
    }

    /**
     * Настоящий чат внутри карточки: режим просмотра, сообщения не читаются.
     *
     * @return {@code false}, если фрагмент чата не удалось создать
     */
    private boolean openChat() {
        final Bundle args = new Bundle();
        if (DialogObject.isUserDialog(dialogId)) {
            args.putLong("user_id", dialogId);
        } else {
            args.putLong("chat_id", -dialogId);
        }
        args.putBoolean("nkgram_quick_peek", true);

        final ChatActivity chatActivity = new ChatActivity(args);
        chatActivity.setCurrentAccount(currentAccount);
        // как в Android-баббле: полноценный чат в своём окне, без статус-бара
        chatActivity.setInBubbleMode(true);
        peekChat = chatActivity;

        actionBarLayout.removeAllFragments();
        if (!actionBarLayout.addFragmentToStack(chatActivity)) {
            return false;
        }
        actionBarLayout.showLastFragment();
        return true;
    }

    /* ============================ Пилюля с именем ============================ */

    /** Пилюля с именем и статусом: скруглённая тёмная плашка поверх шапки чата. */
    private LinearLayout createTitlePill() {
        final LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(6),
                AndroidUtilities.dp(10), AndroidUtilities.dp(6));

        final GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(AndroidUtilities.dp(TITLE_PILL_RADIUS_DP));
        background.setColor(TITLE_PILL_BG);
        background.setStroke(AndroidUtilities.dp(1), 0x33FFFFFF);
        pill.setBackground(background);
        pill.setElevation(AndroidUtilities.dp(10));
        pill.setOnLongClickListener(v -> {
            showActionsMenu();
            return true;
        });

        titlePillText = new LinearLayout(this);
        titlePillText.setOrientation(LinearLayout.VERTICAL);
        titlePillText.setGravity(Gravity.CENTER);
        pill.addView(titlePillText, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        // NKgram: явная кнопка «прочитано» — peek специально не читает сам,
        // но иногда нужно отметить диалог прочитанным, не раскрывая чат.
        titlePillRead = new ImageView(this);
        titlePillRead.setImageResource(R.drawable.msg_markread);
        titlePillRead.setScaleType(ImageView.ScaleType.CENTER);
        titlePillRead.setColorFilter(new PorterDuffColorFilter(TITLE_PILL_TEXT, PorterDuff.Mode.SRC_IN));
        titlePillRead.setVisibility(View.GONE);
        titlePillRead.setContentDescription("Отметить прочитанным");
        titlePillRead.setOnClickListener(v -> markDialogAsRead());
        pill.addView(titlePillRead, LayoutHelper.createLinear(28, 28, Gravity.CENTER_VERTICAL, 8, 0, 0, 0));

        return pill;
    }

    /** Заполняет пилюлю именем диалога и статусом (online / участники). */
    private void bindTitlePill() {
        if (titlePill == null) {
            return;
        }
        String title = "";
        String subtitle = "";
        try {
            final MessagesController controller = MessagesController.getInstance(currentAccount);
            if (DialogObject.isUserDialog(dialogId)) {
                final TLRPC.User user = controller.getUser(dialogId);
                if (user != null) {
                    title = ContactsController.formatName(user.first_name, user.last_name);
                    final boolean online = user.status != null
                            && user.status.expires > ConnectionsManager.getInstance(currentAccount).getCurrentTime();
                    if (online) {
                        subtitle = LocaleController.getString(R.string.Online);
                    }
                }
            } else {
                final TLRPC.Chat chat = controller.getChat(-dialogId);
                if (chat != null) {
                    title = chat.title;
                    if (chat.participants_count > 0) {
                        subtitle = LocaleController.formatPluralString("Members", chat.participants_count);
                    }
                }
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }

        titlePillText.removeAllViews();
        final TextView nameView = new TextView(this);
        nameView.setText(title);
        nameView.setTextSize(15);
        nameView.setTypeface(AndroidUtilities.bold());
        nameView.setSingleLine(true);
        nameView.setGravity(Gravity.CENTER);
        nameView.setTextColor(TITLE_PILL_TEXT);
        nameView.setMaxWidth(Math.round(AndroidUtilities.displaySize.x * 0.62f));
        titlePillText.addView(nameView);

        if (subtitle != null && subtitle.length() > 0) {
            final TextView statusView = new TextView(this);
            statusView.setText(subtitle);
            statusView.setTextSize(12);
            statusView.setSingleLine(true);
            statusView.setGravity(Gravity.CENTER);
            statusView.setTextColor(TITLE_PILL_SUBTITLE);
            titlePillText.addView(statusView);
        }

        if (titlePillRead != null) {
            titlePillRead.setVisibility(hasUnread() ? View.VISIBLE : View.GONE);
        }
    }

    /** Есть ли в диалоге что отметить прочитанным. */
    private boolean hasUnread() {
        final TLRPC.Dialog dialog = MessagesController.getInstance(currentAccount).dialogs_dict.get(dialogId);
        return dialog != null && (dialog.unread_count > 0 || dialog.unread_mentions_count > 0 || dialog.unread_mark);
    }

    /** Отмечает диалог прочитанным, не открывая чат целиком. */
    private void markDialogAsRead() {
        final MessagesController controller = MessagesController.getInstance(currentAccount);
        final TLRPC.Dialog dialog = controller.dialogs_dict.get(dialogId);
        if (dialog == null || dialog.top_message == 0) {
            return;
        }
        controller.markDialogAsRead(dialogId, dialog.top_message, dialog.top_message,
                dialog.last_message_date, false, 0, 0, true, 0);
        // локальные поля обнуляем сразу, чтобы галочка в пилюле исчезла без мигания
        dialog.unread_count = 0;
        dialog.unread_mentions_count = 0;
        dialog.unread_mark = false;
        if (titlePillRead != null) {
            titlePillRead.setVisibility(View.GONE);
        }
        // локальные счётчики обновляются асинхронно — перечитываем пилюлю чуть позже
        AndroidUtilities.runOnUIThread(this::bindTitlePill, 350);
    }

    /* ============================ Меню действий ============================ */

    /** Меню действий с диалогом — стеклянная карточка под превью, как в iOS. */
    private void showActionsMenu() {
        if (closing || peekActionsMenu != null) {
            return;
        }
        final MessagesController controller = MessagesController.getInstance(currentAccount);
        final TLRPC.Dialog dialog = controller.dialogs_dict.get(dialogId);
        final boolean pinned = dialog != null && dialog.pinned;
        final boolean muted = controller.isDialogMuted(dialogId, 0);
        final boolean unread = dialog != null && (dialog.unread_count > 0
                || dialog.unread_mentions_count > 0 || dialog.unread_mark);

        final ArrayList<CharSequence> items = new ArrayList<>();
        final ArrayList<Integer> icons = new ArrayList<>();
        final ArrayList<Integer> actions = new ArrayList<>();

        // 1 — прочитано, 2 — непрочитано, 3 — закрепить, 4 — уведомления, 5 — удалить
        if (unread) {
            items.add("Отметить прочитанным");
            icons.add(R.drawable.msg_markread);
            actions.add(1);
        }
        items.add(LocaleController.getString(R.string.MarkAsUnread));
        icons.add(R.drawable.msg_markunread);
        actions.add(2);
        items.add(LocaleController.getString(pinned ? R.string.UnpinMessage : R.string.PinMessage));
        icons.add(pinned ? R.drawable.msg_unpin : R.drawable.msg_pin);
        actions.add(3);
        items.add(LocaleController.getString(muted ? R.string.Unmute : R.string.Mute));
        icons.add(muted ? R.drawable.msg_unmute : R.drawable.msg_mute);
        actions.add(4);
        items.add(LocaleController.getString(R.string.Delete));
        icons.add(R.drawable.msg_delete);
        actions.add(5);

        final LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        final GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(AndroidUtilities.dp(24));
        background.setColor(0xE61B1B1D);
        background.setStroke(AndroidUtilities.dp(1), 0x33FFFFFF);
        menu.setBackground(background);
        menu.setClipToOutline(true);
        menu.setElevation(AndroidUtilities.dp(24));
        final int padV = AndroidUtilities.dp(8);
        menu.setPadding(0, padV, 0, padV);

        for (int i = 0; i < items.size(); i++) {
            final int action = actions.get(i);
            final boolean isDelete = action == 5;
            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(AndroidUtilities.dp(18), 0, AndroidUtilities.dp(18), 0);
            row.setMinimumHeight(AndroidUtilities.dp(54));

            final ImageView icon = new ImageView(this);
            icon.setImageResource(icons.get(i));
            icon.setScaleType(ImageView.ScaleType.CENTER);
            icon.setColorFilter(new PorterDuffColorFilter(
                    isDelete ? 0xFFFF453A : 0xE6FFFFFF, PorterDuff.Mode.SRC_IN));
            row.addView(icon, new LinearLayout.LayoutParams(
                    AndroidUtilities.dp(24), AndroidUtilities.dp(24)));

            final TextView text = new TextView(this);
            text.setText(items.get(i));
            text.setTextSize(16);
            text.setTextColor(isDelete ? 0xFFFF453A : 0xF2FFFFFF);
            text.setSingleLine(true);
            final LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            textParams.leftMargin = AndroidUtilities.dp(16);
            row.addView(text, textParams);

            final int which = action;
            row.setOnClickListener(v -> {
                hideActionsMenu();
                handlePeekAction(which, pinned, muted);
            });
            menu.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(54)));
        }

        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        lp.leftMargin = AndroidUtilities.dp(CARD_SIDE_MARGIN_DP + 6);
        lp.rightMargin = AndroidUtilities.dp(CARD_SIDE_MARGIN_DP + 6);
        lp.topMargin = Math.max(card.getBottom(), card.getTop() + card.getHeight()) + AndroidUtilities.dp(12);
        root.addView(menu, lp);
        peekActionsMenu = menu;

        if (animationsEnabled()) {
            menu.setAlpha(0f);
            menu.setTranslationY(AndroidUtilities.dp(20));
            menu.setScaleX(0.92f);
            menu.setScaleY(0.92f);
            menu.setPivotY(0f);
            menu.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(280)
                    .setInterpolator(new OvershootInterpolator(0.9f))
                    .start();
        }
    }

    private void hideActionsMenu() {
        final LinearLayout menu = peekActionsMenu;
        if (menu == null) {
            return;
        }
        peekActionsMenu = null;
        if (animationsEnabled()) {
            menu.animate().alpha(0f).translationY(AndroidUtilities.dp(12))
                    .scaleX(0.96f).scaleY(0.96f).setDuration(140)
                    .withEndAction(() -> root.removeView(menu)).start();
        } else {
            root.removeView(menu);
        }
    }

    private void handlePeekAction(int action, boolean pinned, boolean muted) {
        final MessagesController controller = MessagesController.getInstance(currentAccount);
        switch (action) {
            case 1:
                markDialogAsRead();
                break;
            case 2:
                controller.markDialogAsUnread(dialogId, null, 0);
                AndroidUtilities.runOnUIThread(this::bindTitlePill, 350);
                break;
            case 3:
                controller.pinDialog(dialogId, !pinned, null, 0);
                break;
            case 4:
                NotificationsController.getInstance(currentAccount)
                        .setDialogNotificationsSettings(dialogId, 0,
                                muted ? NotificationsController.SETTING_MUTE_UNMUTE
                                        : NotificationsController.SETTING_MUTE_FOREVER);
                break;
            case 5:
                confirmDelete();
                break;
            default:
                break;
        }
    }

    private void confirmDelete() {
        final AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle(LocaleController.getString(R.string.Delete));
        builder.setPositiveButton(LocaleController.getString(R.string.Delete), (dialog, which) -> {
            MessagesController.getInstance(currentAccount).deleteDialog(dialogId, 0);
            close();
        });
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        builder.show();
    }

    /* ============================ Размытый фон ============================ */

    /**
     * NKgram: снимает «снимок» окна приложения, поверх которого откроется превью.
     * Вызывается из {@code DialogsActivity} перед запуском активити.
     */
    public static void captureBackdrop(View decorView) {
        clearBackdrop();
        if (decorView == null || decorView.getWidth() <= 0 || decorView.getHeight() <= 0) {
            return;
        }
        try {
            final int width = Math.max(1, Math.round(decorView.getWidth() * BACKDROP_SCALE));
            final int height = Math.max(1, Math.round(decorView.getHeight() * BACKDROP_SCALE));
            final Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            final Canvas canvas = new Canvas(bitmap);
            canvas.scale(width / (float) decorView.getWidth(), height / (float) decorView.getHeight());
            decorView.draw(canvas);
            pendingBackdrop = bitmap;
        } catch (Throwable e) {
            FileLog.e(e);
            clearBackdrop();
        }
    }

    private static Bitmap consumeBackdrop() {
        final Bitmap bitmap = pendingBackdrop;
        pendingBackdrop = null;
        return bitmap;
    }

    private static void clearBackdrop() {
        final Bitmap bitmap = pendingBackdrop;
        pendingBackdrop = null;
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    /** @return {@code true}, если фон удалось размыть и затемнение можно сделать слабее. */
    private boolean applyBackdrop() {
        final Bitmap shot = consumeBackdrop();
        if (shot == null || shot.isRecycled() || shot.getWidth() <= 0 || shot.getHeight() <= 0) {
            return false;
        }
        backdropBitmap = shot;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Снимок уже уменьшенный, поэтому с билинейным растяжением он и так мягкий.
            // Сам blur включаем позже — его расчёт на старте съедал кадр.
            final BitmapDrawable drawable = new BitmapDrawable(getResources(), shot);
            drawable.setFilterBitmap(true);
            backdropView.setImageDrawable(drawable);
            blurPending = true;
        } else {
            setDownscaledBlur(backdropView, shot);
        }
        return true;
    }

    /** Включает размытие фона — уже после первого кадра, чтобы не рвать открытие. */
    private void enableBackdropBlur() {
        if (!blurPending || backdropView == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return;
        }
        blurPending = false;
        applyBlurEffect(backdropView);
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private static void applyBlurEffect(ImageView view) {
        final float radius = AndroidUtilities.dp(BLUR_RADIUS_DP);
        view.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP));
    }

    /**
     * Android 11 и ниже: RenderEffect недоступен, поэтому «размываем» уменьшением снимка —
     * при растягивании в {@link ImageView.ScaleType#CENTER_CROP} он размывается билинейно.
     */
    private static void setDownscaledBlur(ImageView view, Bitmap shot) {
        try {
            final int width = Math.max(1, shot.getWidth() / BACKDROP_DOWNSCALE);
            final int height = Math.max(1, shot.getHeight() / BACKDROP_DOWNSCALE);
            final Bitmap small = Bitmap.createScaledBitmap(shot, width, height, true);
            final BitmapDrawable drawable = new BitmapDrawable(view.getResources(), small);
            drawable.setFilterBitmap(true);
            view.setImageDrawable(drawable);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    /* ============================ Анимации ============================ */

    private void animateShow() {
        if (animationStarted) {
            return;
        }
        animationStarted = true;
        if (!animationsEnabled()) {
            scrim.setAlpha(1f);
            card.setAlpha(1f);
            card.setScaleX(1f);
            card.setScaleY(1f);
            card.setTranslationY(0f);
            enableBackdropBlur();
            return;
        }
        // Проявление делаем у простого затемнения: alpha самой карточки заставила бы
        // весь чат рисоваться в отдельный слой на каждом кадре (отсюда были рывки),
        // а alpha размытого снимка — пересчитывать blur каждый кадр.
        scrim.setAlpha(0f);
        scrim.animate().alpha(1f).setDuration(160).start();
        card.setAlpha(1f);
        card.playShowAnimation();
        // blur включаем со следующего кадра — уже на готовом фоне и без нагрузки на старт
        root.removeCallbacks(blurRunnable);
        root.postDelayed(blurRunnable, 32);
    }

    private void close() {
        if (closing) {
            return;
        }
        closing = true;
        if (peekActionsMenu != null) {
            root.removeView(peekActionsMenu);
            peekActionsMenu = null;
        }
        card.cancelAnimations();
        NkgramMotionBlur.clear(card);
        if (!animationsEnabled()) {
            finishInternal();
            return;
        }
        scrim.animate().alpha(0f).setDuration(140).start();
        NkgramSpring.playExit(card, 0.96f, this::finishInternal);
    }

    /**
     * Карточку утянули вниз за шапку — отпускаем её за нижний край экрана и открываем
     * чат целиком, как обычным нажатием по диалогу.
     */
    private void onCardSwipedDown() {
        if (closing) {
            return;
        }
        final Intent data = new Intent();
        data.putExtra(EXTRA_DIALOG_ID, dialogId);
        setResult(RESULT_OPEN, data);
        closing = true;

        card.cancelAnimations();
        NkgramMotionBlur.clear(card);
        if (!animationsEnabled()) {
            finishInternal();
            return;
        }
        // уезжает до конца экрана, а не просто на свою высоту
        final float distance = Math.max(card.getHeight(), root.getHeight() - card.getTop())
                + AndroidUtilities.dp(24);
        scrim.animate().cancel();
        scrim.animate().alpha(0f).setDuration(170).start();
        card.animate()
                .translationY(distance)
                .setDuration(190)
                .setInterpolator(CubicBezierInterpolator.EASE_IN)
                .withEndAction(this::finishInternal)
                .start();
    }

    private void finishInternal() {
        finish();
        overridePendingTransition(0, 0);
    }

    /** Анимации можно отключить глобально или в разделе «Чистый интерфейс». */
    private static boolean animationsEnabled() {
        return !SharedConfig.nkgram_clean_no_animations && SharedConfig.animationsEnabled();
    }

    @Override
    public void onBackPressed() {
        if (peekActionsMenu != null) {
            hideActionsMenu();
            return;
        }
        close();
    }

    /* ============================ Карточка превью ============================ */

    /**
     * Карточка превью.
     * <p>
     * «Желейно» появляется пружинами на масштабе и прозрачности, а за шапку её можно утянуть
     * вниз: пока тянем — карточка идёт за пальцем и фон гаснет; отпустили ниже порога —
     * пружина возвращает её на место, ниже порога — уезжает и открывает чат целиком.
     * <p>
     * Перехватываем жест только если он начался в верхней зоне (шапка) и ушёл вниз больше
     * чем на touchSlop: обычные тапы по кнопкам шапки и прокрутка сообщений не страдают.
     */
    private class PeekCard extends FrameLayout {

        private final int headerDragHeight;
        private final int touchSlop;
        private final int swipeThreshold;

        private SpringAnimation translationSpring;
        private SpringAnimation showScaleX;
        private SpringAnimation showScaleY;
        private float downRawX;
        private float downRawY;
        private float lastDragY;
        private boolean dragAllowed;
        private boolean dragging;

        PeekCard(Context context) {
            super(context);
            headerDragHeight = AndroidUtilities.dp(HEADER_DRAG_AREA_DP);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            swipeThreshold = AndroidUtilities.dp(SWIPE_DOWN_THRESHOLD_DP);
            // карточка съедает тапы по пустым местам, иначе они закрывали бы превью
            setClickable(true);
        }

        /** Появление: scale 0.85 → 1.0 «желе» (прозрачность анимируется у слоя фона). */
        void playShowAnimation() {
            final SpringForce jelly = new SpringForce(1f)
                    .setDampingRatio(JELLY_DAMPING_RATIO)
                    .setStiffness(JELLY_STIFFNESS);
            showScaleX = new SpringAnimation(this, DynamicAnimation.SCALE_X, 1f);
            showScaleY = new SpringAnimation(this, DynamicAnimation.SCALE_Y, 1f);
            showScaleX.setSpring(jelly);
            showScaleY.setSpring(jelly);
            showScaleX.start();
            showScaleY.start();
            animate().translationY(0f)
                    .setDuration(220)
                    .setInterpolator(CubicBezierInterpolator.EASE_OUT_QUINT)
                    .start();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent event) {
            if (closing) {
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    // свайп начинаем только с шапки карточки, иначе он мешал бы чату
                    dragAllowed = event.getY() <= headerDragHeight;
                    dragging = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (dragAllowed && !dragging) {
                        final float dy = event.getRawY() - downRawY;
                        final float dx = Math.abs(event.getRawX() - downRawX);
                        if (dy > touchSlop && dy > dx * 1.5f) {
                            dragging = true;
                            cancelTranslationSpring();
                            cancelShowSprings();
                            return true;
                        }
                    }
                    break;
                default:
                    break;
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE: {
                    if (!dragging) {
                        // сюда попадаем, если DOWN получила сама карточка (пустое место),
                        // а не дочерний чат: тогда решаем сами, свайп это или нет
                        if (!dragAllowed) {
                            return true;
                        }
                        final float startDy = event.getRawY() - downRawY;
                        final float startDx = Math.abs(event.getRawX() - downRawX);
                        if (startDy <= touchSlop || startDy <= startDx * 1.5f) {
                            return true;
                        }
                        dragging = true;
                        cancelTranslationSpring();
                        cancelShowSprings();
                    }
                    final float dy = Math.max(0f, event.getRawY() - downRawY);
                    setTranslationY(dy);
                    applyDragProgress(dy);
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (dragging) {
                        dragging = false;
                        NkgramMotionBlur.release(this);
                        lastDragY = 0;
                        if (getTranslationY() > swipeThreshold) {
                            onCardSwipedDown();
                        } else {
                            springBackToPlace();
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL: {
                    if (dragging) {
                        dragging = false;
                        NkgramMotionBlur.release(this);
                        lastDragY = 0;
                        springBackToPlace();
                    }
                    return true;
                }
                default:
                    return super.onTouchEvent(event);
            }
        }

        /** Пока тянем: гасим фон и чуть уменьшаем карточку. */
        private void applyDragProgress(float dy) {
            final float max = Math.max(1f, getHeight());
            final float progress = Math.min(1f, dy / max);
            if (scrim != null) {
                scrim.setAlpha(1f - 0.8f * progress);
            }
            final float scale = 1f - 0.04f * progress;
            setScaleX(scale);
            setScaleY(scale);

            // NKgram: карточка «растягивается» по вектору свайпа, когда её тянут быстро
            if (dragging) {
                final float delta = dy - lastDragY;
                lastDragY = dy;
                if (Math.abs(delta) > 0.5f) {
                    NkgramMotionBlur.applySwipe(this, 0, delta, 0.95f);
                } else {
                    NkgramMotionBlur.release(this);
                }
            } else {
                lastDragY = dy;
                NkgramMotionBlur.release(this);
            }
        }

        /** Короткий свайп — пружиной возвращаем карточку и фон на место. */
        private void springBackToPlace() {
            cancelTranslationSpring();
            translationSpring = new SpringAnimation(this, DynamicAnimation.TRANSLATION_Y, 0f)
                    .setSpring(new SpringForce(0f)
                            .setDampingRatio(RETURN_DAMPING_RATIO)
                            .setStiffness(RETURN_STIFFNESS));
            translationSpring.addUpdateListener((animation, value, velocity) -> applyDragProgress(value));
            translationSpring.start();
        }

        private void cancelTranslationSpring() {
            if (translationSpring != null) {
                translationSpring.cancel();
                translationSpring = null;
            }
        }

        /** Гасим все анимации карточки — при закрытии превью. */
        void cancelAnimations() {
            cancelTranslationSpring();
            cancelShowSprings();
            animate().cancel();
        }

        /** Пружины появления гасим, когда начинается свайп: они тоже меняют scale. */
        private void cancelShowSprings() {
            cancelQuietly(showScaleX);
            cancelQuietly(showScaleY);
        }

        private void cancelQuietly(SpringAnimation animation) {
            if (animation != null) {
                animation.cancel();
            }
        }
    }

    /* ============================ Жизненный цикл ============================ */

    @Override
    protected void onResume() {
        super.onResume();
        if (actionBarLayout != null) {
            actionBarLayout.onResume();
        }
        // ChatActivity могла вернуть шапку/ввод при своём onResume — снова прячем
        applyPeekChrome();
    }

    /** В превью нет шапки и поля ввода: остаются только сообщения и пилюля. */
    private void applyPeekChrome() {
        final ChatActivity chat = peekChat;
        if (chat == null) {
            return;
        }
        try {
            final ActionBar actionBar = chat.getActionBar();
            if (actionBar != null && actionBar.getVisibility() != View.GONE) {
                actionBar.setVisibility(View.GONE);
            }
            final ChatActivityEnterView enterView = chat.getChatActivityEnterView();
            if (enterView != null && enterView.getVisibility() != View.GONE) {
                enterView.setVisibility(View.GONE);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (actionBarLayout != null) {
            actionBarLayout.onPause();
        }
    }

    @Override
    protected void onDestroy() {
        // вложенный чат обязан получить onFragmentDestroy(), иначе он оставит свои
        // обсерверы в NotificationCenter и продолжит держать активити и контроллеры
        try {
            if (actionBarLayout != null) {
                actionBarLayout.removeAllFragments();
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        if (root != null) {
            root.removeCallbacks(showRunnable);
            root.removeCallbacks(blurRunnable);
            root.setOnClickListener(null);
        }
        if (scrim != null) {
            scrim.animate().cancel();
        }
        if (card != null) {
            card.cancelAnimations();
        }
        // вложенный чат уже снят с навигации; обнуляем ссылку, чтобы не держать его до GC
        peekChat = null;
        if (backdropView != null) {
            backdropView.setImageDrawable(null);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                backdropView.setRenderEffect(null);
            }
        }
        if (backdropBitmap != null) {
            if (!backdropBitmap.isRecycled()) {
                backdropBitmap.recycle();
            }
            backdropBitmap = null;
        }
        clearBackdrop();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(@NonNull android.content.res.Configuration newConfig) {
        AndroidUtilities.checkDisplaySize(this, newConfig);
        super.onConfigurationChanged(newConfig);
    }

    @Override
    public boolean needCloseLastFragment(INavigationLayout layout) {
        if (layout.getFragmentStack().size() <= 1) {
            close();
            return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (actionBarLayout != null && !actionBarLayout.getFragmentStack().isEmpty()) {
            final BaseFragment fragment = actionBarLayout.getFragmentStack()
                    .get(actionBarLayout.getFragmentStack().size() - 1);
            fragment.onRequestPermissionsResultFragment(requestCode, permissions, grantResults);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (actionBarLayout != null && !actionBarLayout.getFragmentStack().isEmpty()) {
            final BaseFragment fragment = actionBarLayout.getFragmentStack()
                    .get(actionBarLayout.getFragmentStack().size() - 1);
            fragment.onActivityResultFragment(requestCode, resultCode, data);
        }
    }
}
