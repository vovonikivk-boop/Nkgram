package org.telegram.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NkgramWrappedAudio;
import org.telegram.messenger.NkgramWrappedStats;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramWrappedBackground;
import org.telegram.ui.Components.NkgramWrappedCounterView;

import java.util.ArrayList;

/**
 * NKgram Wrapped: итоги года в стиле Spotify Wrapped.
 * <p>
 * Полноэкранный фрагмент без шапки: фон с волнами под бит, знакомство с логотипом,
 * затем слайды — сообщения, канал, реакции, любимая песня, лучший друг и финал.
 * Листание — тап по краям экрана, выход — кнопка со стрелкой или «назад» с
 * подтверждением. Музыка: встроенный саундтрек, на слайде песни переключается
 * на саму песню из Telegram.
 */
public class NkgramWrappedActivity extends BaseFragment {

    private static final int SLIDE_INTRO = 0;
    private static final int SLIDE_MESSAGES = 1;
    private static final int SLIDE_CHANNEL = 2;
    private static final int SLIDE_REACTIONS = 3;
    private static final int SLIDE_SONG = 4;
    private static final int SLIDE_FRIEND = 5;
    private static final int SLIDE_FINALE = 6;
    private static final int SLIDE_COUNT = 7;

    private final int year;
    private final NkgramWrappedStats stats;
    private final NkgramWrappedAudio audio = new NkgramWrappedAudio();

    private final View[] slides = new View[SLIDE_COUNT];
    private final ArrayList<Integer> order = new ArrayList<>();

    private NkgramWrappedBackground background;
    private FrameLayout slidesLayer;
    private View hintOverlay;
    private View pill;
    private TextView pillTitle;
    private TextView pillAuthor;

    private NkgramWrappedCounterView messagesCounter;
    private NkgramWrappedCounterView reactionsCounter;
    private BackupImageView channelAvatar;
    private BackupImageView friendAvatar;
    private BackupImageView songCover;
    private TextView channelName;
    private TextView friendName;
    private TextView songTitle;
    private TextView songAuthor;
    private TextView reactionTitle;
    private TextView reactionBig;

    private int position;
    private boolean hintShown;
    private boolean hintDismissed;
    private boolean songPlaying;
    private boolean destroyed;

    private final Runnable hintRunnable = this::showHint;

    public NkgramWrappedActivity(int account, int year) {
        this.currentAccount = account;
        this.year = year;
        this.stats = NkgramWrappedStats.get(account, year);
    }

    @Override
    public boolean onFragmentCreate() {
        stats.ensureComputed(() -> {
            if (!destroyed) {
                onStatsReady();
            }
        });
        return super.onFragmentCreate();
    }

    @Override
    public View createView(Context context) {
        actionBar = createActionBar(context);
        actionBar.setVisibility(View.GONE);

        final FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(0xFF07060F);
        fragmentView = root;

        background = new NkgramWrappedBackground(context);
        root.addView(background, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        slidesLayer = new FrameLayout(context);
        root.addView(slidesLayer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        for (int i = 0; i < SLIDE_COUNT; i++) {
            slides[i] = buildSlide(i);
            slides[i].setVisibility(View.GONE);
            slidesLayer.addView(slides[i], LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }

        buildChrome(context, root);
        buildHint(context, root);

        order.clear();
        for (int i = 0; i < SLIDE_COUNT; i++) {
            order.add(i);
        }

        // Знакомство: рой/волны на фоне, логотип и приветствие.
        position = 0;
        showSlide(SLIDE_INTRO, false, false);
        updatePillForWrapped();

        audio.start(currentAccount);

        AndroidUtilities.runOnUIThread(hintRunnable, 3600);

        startBackgroundTicker();
        // Статистика могла посчитаться раньше, чем появились вьюхи.
        onStatsReady();
        return root;
    }

    /* ============================ Слайды ============================ */

    private View buildSlide(int index) {
        final LinearLayout slide = new LinearLayout(getParentActivity());
        slide.setOrientation(LinearLayout.VERTICAL);
        slide.setGravity(Gravity.CENTER_HORIZONTAL);
        slide.setPadding(dp(26), dp(120), dp(26), dp(120));

        switch (index) {
            case SLIDE_INTRO: {
                final ImageView logo = new ImageView(getParentActivity());
                logo.setImageResource(R.drawable.nkgram_wrapped_mark);
                logo.setColorFilter(0xFFFFFFFF);
                slide.addView(logo, linearParams(LayoutHelper.MATCH_PARENT, dp(210), 0));
                final TextView hello = bodyText("Привет! Давай посмотрим,\nкак прошел твой год", 22f, 0xFFFFFFFF, true);
                slide.addView(hello, linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(26)));
                final TextView sub = bodyText("это твой NKgram Wrapped " + year, 14f, 0x99FFFFFF, false);
                slide.addView(sub, linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(10)));
                break;
            }
            case SLIDE_MESSAGES: {
                slide.addView(headingText("в этом году вы отправили:"), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0));
                messagesCounter = new NkgramWrappedCounterView(getParentActivity());
                slide.addView(messagesCounter, linearParams(LayoutHelper.MATCH_PARENT, dp(120), dp(18)));
                slide.addView(bodyText("сообщений", 18f, 0xCCFFFFFF, true), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(6)));
                slide.addView(bodyText("Неплохо!", 15f, 0x99FFFFFF, false), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(18)));
                break;
            }
            case SLIDE_CHANNEL: {
                slide.addView(headingText("ваш самый часто\nпосещаемый канал"), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0));
                channelAvatar = new BackupImageView(getParentActivity());
                channelAvatar.setRoundRadius(dp(66));
                slide.addView(channelAvatar, linearParams(dp(132), dp(132), dp(22)));
                channelName = bodyText("", 20f, 0xFFFFFFFF, true);
                channelName.setGravity(Gravity.CENTER);
                slide.addView(channelName, linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(16)));
                slide.addView(bodyText("вы заходили сюда чаще всего", 13f, 0x80FFFFFF, false), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(8)));
                break;
            }
            case SLIDE_REACTIONS: {
                slide.addView(headingText("вы поставили реакций:"), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0));
                reactionsCounter = new NkgramWrappedCounterView(getParentActivity());
                slide.addView(reactionsCounter, linearParams(LayoutHelper.MATCH_PARENT, dp(120), dp(16)));
                slide.addView(headingText("чаще всего:"), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(10)));
                reactionBig = bodyText("—", 42f, 0xFFFFFFFF, true);
                slide.addView(reactionBig, linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(8)));
                reactionTitle = bodyText("", 13f, 0x80FFFFFF, false);
                slide.addView(reactionTitle, linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(6)));
                break;
            }
            case SLIDE_SONG: {
                slide.addView(headingText("ваша самая любимая песня"), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0));
                songCover = new BackupImageView(getParentActivity());
                songCover.setRoundRadius(dp(20));
                songCover.setBackground(roundRect(0x22FFFFFF, dp(20)));
                slide.addView(songCover, linearParams(dp(190), dp(190), dp(20)));
                songTitle = bodyText("", 20f, 0xFFFFFFFF, true);
                songTitle.setGravity(Gravity.CENTER);
                songTitle.setMaxLines(2);
                slide.addView(songTitle, linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(16)));
                songAuthor = bodyText("", 14f, 0x99FFFFFF, false);
                slide.addView(songAuthor, linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(6)));
                slide.addView(bodyText("включаем прямо сейчас", 12f, 0x66FFFFFF, false), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(10)));
                break;
            }
            case SLIDE_FRIEND: {
                slide.addView(headingText("ваш лучший друг"), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0));
                friendAvatar = new BackupImageView(getParentActivity());
                friendAvatar.setRoundRadius(dp(66));
                slide.addView(friendAvatar, linearParams(dp(132), dp(132), dp(22)));
                friendName = bodyText("", 20f, 0xFFFFFFFF, true);
                friendName.setGravity(Gravity.CENTER);
                slide.addView(friendName, linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(16)));
                slide.addView(bodyText("вы писали ему чаще всех", 13f, 0x80FFFFFF, false), linearParams(
                        LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(8)));
                break;
            }
            case SLIDE_FINALE: {
                final ImageView logo = new ImageView(getParentActivity());
                logo.setImageResource(R.drawable.nkgram_wrapped_mark);
                logo.setColorFilter(0xFFFFFFFF);
                slide.addView(logo, linearParams(LayoutHelper.MATCH_PARENT, dp(180), 0));
                slide.addView(bodyText(year + " был очень насыщенным!", 22f, 0xFFFFFFFF, true),
                        linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(26)));
                slide.addView(bodyText("спасибо за внимание!", 16f, 0x99FFFFFF, false),
                        linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(12)));
                slide.addView(bodyText("нажмите на край, чтобы выйти", 12f, 0x66FFFFFF, false),
                        linearParams(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, dp(24)));
                break;
            }
        }
        return slide;
    }

    private TextView headingText(CharSequence text) {
        final TextView view = new TextView(getParentActivity());
        view.setText(text);
        view.setTextSize(16);
        view.setTextColor(0xE6FFFFFF);
        view.setTypeface(AndroidUtilities.bold());
        view.setLetterSpacing(0.04f);
        view.setGravity(Gravity.CENTER);
        return view;
    }

    private TextView bodyText(CharSequence text, float size, int color, boolean bold) {
        final TextView view = new TextView(getParentActivity());
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        if (bold) {
            view.setTypeface(AndroidUtilities.bold());
        }
        return view;
    }

    private LinearLayout.LayoutParams linearParams(int width, int height, int topMargin) {
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.topMargin = topMargin;
        return params;
    }

    /* ============================ Шапка, пилюля, подсказка ============================ */

    private void buildChrome(Context context, FrameLayout root) {
        final int zoneWidth = Math.max(dp(64), AndroidUtilities.displaySize.x * 22 / 100);

        /*
         * Края экрана — листание. Добавляем их первыми: кнопка выхода и пилюля
         * должны быть выше и получать тап первыми.
         */
        final View leftZone = new View(context);
        leftZone.setOnClickListener(v -> goPrev());
        root.addView(leftZone, LayoutHelper.createFrame(zoneWidth, LayoutHelper.MATCH_PARENT, Gravity.LEFT | Gravity.TOP));

        final View rightZone = new View(context);
        rightZone.setOnClickListener(v -> goNext());
        root.addView(rightZone, LayoutHelper.createFrame(zoneWidth, LayoutHelper.MATCH_PARENT, Gravity.RIGHT | Gravity.TOP));

        final ImageView close = new ImageView(context);
        close.setImageResource(R.drawable.ic_ab_back);
        close.setColorFilter(0xFFFFFFFF);
        close.setBackground(roundRect(0x2EFFFFFF, dp(20)));
        close.setPadding(dp(10), dp(10), dp(10), dp(10));
        close.setOnClickListener(v -> confirmExit());
        root.addView(close, LayoutHelper.createFrame(40, 40, Gravity.LEFT | Gravity.TOP, 16, 22, 0, 0));

        pill = new LinearLayout(context);
        ((LinearLayout) pill).setOrientation(LinearLayout.VERTICAL);
        ((LinearLayout) pill).setGravity(Gravity.CENTER);
        pill.setBackground(roundRect(0x26FFFFFF, dp(18)));
        pill.setPadding(dp(16), dp(7), dp(16), dp(7));
        pillTitle = new TextView(context);
        pillTitle.setTextSize(13);
        pillTitle.setTextColor(0xFFFFFFFF);
        pillTitle.setTypeface(AndroidUtilities.bold());
        pillTitle.setSingleLine(true);
        pillTitle.setEllipsize(TextUtils.TruncateAt.END);
        ((LinearLayout) pill).addView(pillTitle, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));
        pillAuthor = new TextView(context);
        pillAuthor.setTextSize(11);
        pillAuthor.setTextColor(0x99FFFFFF);
        pillAuthor.setSingleLine(true);
        pillAuthor.setEllipsize(TextUtils.TruncateAt.END);
        ((LinearLayout) pill).addView(pillAuthor, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));
        root.addView(pill, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL, 64, 22, 64, 0));
    }

    private void buildHint(Context context, FrameLayout root) {
        final FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(false);
        overlay.setAlpha(0f);
        overlay.setVisibility(View.GONE);

        final TextView text = new TextView(context);
        text.setText("чтобы перейти на следующую страницу, нажмите на край.\n"
                + "чтобы вернуться на прошлую — на противоположный край");
        text.setTextSize(15);
        text.setTextColor(0xFFFFFFFF);
        text.setGravity(Gravity.CENTER);
        text.setTypeface(AndroidUtilities.bold());
        text.setLineSpacing(dp(4), 1f);
        overlay.addView(text, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                Gravity.CENTER, 40, 0, 40, 0));

        final TextView left = hintEdge("‹");
        overlay.addView(left, LayoutHelper.createFrame(54, 96, Gravity.LEFT | Gravity.CENTER_VERTICAL, 14, 0, 0, 0));
        final TextView right = hintEdge("›");
        overlay.addView(right, LayoutHelper.createFrame(54, 96, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 14, 0));

        root.addView(overlay, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        hintOverlay = overlay;
    }

    private TextView hintEdge(String arrow) {
        final TextView view = new TextView(getParentActivity());
        view.setText(arrow);
        view.setTextSize(34);
        view.setTextColor(0xCCFFFFFF);
        view.setGravity(Gravity.CENTER);
        view.setBackground(roundRect(0x1FFFFFFF, dp(24)));
        return view;
    }

    private void showHint() {
        if (hintShown || hintDismissed || destroyed || hintOverlay == null) {
            return;
        }
        hintShown = true;
        hintOverlay.setVisibility(View.VISIBLE);
        hintOverlay.animate().alpha(1f).setDuration(420).start();
        background.setDim(1f);
        background.setBlurred(true);
    }

    private void dismissHint() {
        if (!hintShown || hintDismissed) {
            return;
        }
        hintDismissed = true;
        background.setDim(0f);
        background.setBlurred(false);
        if (hintOverlay != null) {
            hintOverlay.animate().alpha(0f).setDuration(260).withEndAction(() -> {
                if (hintOverlay != null) {
                    hintOverlay.setVisibility(View.GONE);
                }
            }).start();
        }
    }

    /* ============================ Навигация ============================ */

    private void goNext() {
        dismissHint();
        if (position >= order.size() - 1) {
            finishWrapped();
            return;
        }
        position++;
        showSlide(order.get(position), true, true);
    }

    private void goPrev() {
        dismissHint();
        if (position <= 0) {
            return;
        }
        position--;
        showSlide(order.get(position), false, true);
    }

    private void showSlide(int slideIndex, boolean forward, boolean animated) {
        final View next = slides[slideIndex];
        View previous = null;
        for (View slide : slides) {
            if (slide != null && slide != next && slide.getVisibility() == View.VISIBLE) {
                previous = slide;
            }
        }
        next.setVisibility(View.VISIBLE);
        if (animated) {
            next.setAlpha(0f);
            next.setScaleX(0.94f);
            next.setScaleY(0.94f);
            next.setTranslationY(dp(forward ? 26 : -26));
            next.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setDuration(430).setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            if (previous != null) {
                final View old = previous;
                old.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f)
                        .translationY(dp(forward ? -22 : 22)).setDuration(260)
                        .withEndAction(() -> old.setVisibility(View.GONE)).start();
            }
        } else {
            next.setAlpha(1f);
            if (previous != null) {
                previous.setVisibility(View.GONE);
            }
        }
        onSlideShown(slideIndex);
    }

    private void onSlideShown(int slideIndex) {
        if (slideIndex == SLIDE_MESSAGES && messagesCounter != null) {
            messagesCounter.setValue(stats.sentMessages);
        } else if (slideIndex == SLIDE_REACTIONS && reactionsCounter != null) {
            reactionsCounter.setValue(stats.reactionsCount);
        }
        if (slideIndex == SLIDE_SONG) {
            playFavoriteSong();
        } else if (songPlaying) {
            songPlaying = false;
            audio.playWrapped();
            updatePillForWrapped();
        }
        if (slideIndex == SLIDE_FINALE) {
            updatePillForWrapped();
        }
    }

    /* ============================ Данные ============================ */

    /** Статистика готова: собираем порядок слайдов и заполняем вьюхи. */
    private void onStatsReady() {
        if (!stats.isComputed()) {
            return;
        }
        rebuildOrder();
        bindViews();
    }

    /** Показываем только те слайды, для которых есть данные. */
    private void rebuildOrder() {
        order.clear();
        order.add(SLIDE_INTRO);
        order.add(SLIDE_MESSAGES);
        if (stats.topChannelId != 0) {
            order.add(SLIDE_CHANNEL);
        }
        if (stats.reactionsCount > 0) {
            order.add(SLIDE_REACTIONS);
        }
        if (stats.favoriteSong != null) {
            order.add(SLIDE_SONG);
        }
        if (stats.bestFriendId != 0) {
            order.add(SLIDE_FRIEND);
        }
        order.add(SLIDE_FINALE);
        if (position >= order.size()) {
            position = order.size() - 1;
        }
    }

    private void bindViews() {
        if (messagesCounter == null) {
            return;
        }
        final int currentSlide = order.isEmpty() ? SLIDE_INTRO
                : order.get(Math.min(position, order.size() - 1));
        /*
         * Если пользователь уже долистал до счётчика, а числа только пришли
         * с сервера — запускаем прокрутку, а не показываем готовое число.
         */
        if (currentSlide == SLIDE_MESSAGES) {
            messagesCounter.setValue(stats.sentMessages);
        } else {
            messagesCounter.jumpToValue(stats.sentMessages);
        }
        if (currentSlide == SLIDE_REACTIONS) {
            reactionsCounter.setValue(stats.reactionsCount);
        } else {
            reactionsCounter.jumpToValue(stats.reactionsCount);
        }
        reactionBig.setText(TextUtils.isEmpty(stats.topReaction) ? "—" : stats.topReaction);
        reactionTitle.setText("самая частая ваша реакция");

        bindPeer(channelAvatar, channelName, stats.topChannelId, "канал не найден");
        bindPeer(friendAvatar, friendName, stats.bestFriendId, "друг не найден");

        songTitle.setText(TextUtils.isEmpty(stats.favoriteSongTitle) ? "—" : stats.favoriteSongTitle);
        songAuthor.setText(TextUtils.isEmpty(stats.favoriteSongAuthor) ? "" : stats.favoriteSongAuthor);
        if (stats.favoriteSong != null) {
            songCover.setImage(ImageLocation.getForDocument(stats.favoriteSong), "250_250", null, null, 0);
        }
    }

    private void bindPeer(BackupImageView imageView, TextView nameView, long dialogId, String fallback) {
        if (imageView == null || nameView == null) {
            return;
        }
        try {
            final AvatarDrawable avatarDrawable = new AvatarDrawable();
            if (dialogId > 0) {
                final TLRPC.User user = MessagesController.getInstance(currentAccount).getUser(dialogId);
                if (user != null) {
                    avatarDrawable.setInfo(currentAccount, user);
                    imageView.setImage(ImageLocation.getForUserOrChat(user, ImageLocation.TYPE_SMALL),
                            "132_132", avatarDrawable, null);
                    nameView.setText(UserObject.getUserName(user));
                    return;
                }
            } else if (dialogId < 0) {
                final TLRPC.Chat chat = MessagesController.getInstance(currentAccount).getChat(-dialogId);
                if (chat != null) {
                    avatarDrawable.setInfo(currentAccount, chat);
                    imageView.setImage(ImageLocation.getForUserOrChat(chat, ImageLocation.TYPE_SMALL),
                            "132_132", avatarDrawable, null);
                    nameView.setText(chat.title);
                    return;
                }
            }
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: peer bind failed", e);
        }
        nameView.setText(fallback);
    }

    /* ============================ Музыка ============================ */

    private void playFavoriteSong() {
        if (stats.favoriteSong == null) {
            return;
        }
        songPlaying = true;
        if (pillTitle != null) {
            pillTitle.setText(TextUtils.isEmpty(stats.favoriteSongTitle) ? "—" : stats.favoriteSongTitle);
        }
        if (pillAuthor != null) {
            pillAuthor.setText(TextUtils.isEmpty(stats.favoriteSongAuthor) ? "" : stats.favoriteSongAuthor);
        }
        audio.playDocument(currentAccount, stats.favoriteSong, null);
    }

    private void updatePillForWrapped() {
        if (pillTitle == null) {
            return;
        }
        songPlaying = false;
        pillTitle.setText("NKgram Wrapped");
        if (pillAuthor != null) {
            pillAuthor.setText(year + " · оригинальный саундтрек");
        }
    }

    /* ============================ Жизненный цикл ============================ */

    private void startBackgroundTicker() {
        final Runnable ticker = new Runnable() {
            @Override
            public void run() {
                if (destroyed || background == null) {
                    return;
                }
                if (audio.isPlaying()) {
                    background.setEnergy(audio.getEnergy(), audio.getBass());
                }
                AndroidUtilities.runOnUIThread(this, 60);
            }
        };
        AndroidUtilities.runOnUIThread(ticker, 60);
    }

    private void confirmExit() {
        if (getParentActivity() == null) {
            finishWrapped();
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("Выйти?");
        builder.setMessage("Итоги года останутся доступны до 1 января.");
        builder.setPositiveButton("Выйти", (dialog, which) -> finishWrapped());
        builder.setNegativeButton("Остаться", null);
        showDialog(builder.create());
    }

    private void finishWrapped() {
        if (destroyed) {
            return;
        }
        SharedConfigBridge.markSeen(year);
        finishFragment();
    }

    @Override
    public boolean onBackPressed(boolean fromActionBar) {
        confirmExit();
        return true;
    }

    @Override
    public void onFragmentDestroy() {
        destroyed = true;
        AndroidUtilities.cancelRunOnUIThread(hintRunnable);
        audio.stop();
        super.onFragmentDestroy();
    }

    private GradientDrawable roundRect(int color, int radius) {
        final GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private int dp(float value) {
        return AndroidUtilities.dp(value);
    }

    /** Мостик к SharedConfig, чтобы не тянуть мессенджер в этот файл лишний раз. */
    private static final class SharedConfigBridge {
        static void markSeen(int year) {
            try {
                org.telegram.messenger.SharedConfig.nkgram_wrapped_seen_year = year;
                org.telegram.messenger.SharedConfig.saveNkgramStyle();
            } catch (Throwable ignore) {
            }
        }
    }
}
