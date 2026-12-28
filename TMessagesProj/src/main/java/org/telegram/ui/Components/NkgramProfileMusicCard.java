package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.NkgramMusicPreview;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;

/**
 * NKgram: карточка закреплённой музыки в профиле.
 * <p>
 * Раньше это была маленькая пилюля рядом с кнопками действий. Теперь это широкая
 * плашка под шапкой профиля (перед блоком «о себе»), как блок с био: обложка,
 * название, автор и кнопка play/pause.
 * <p>
 * Фон карточки собирается из <b>основного оттенка обложки трека</b>: берём миниатюру
 * из кэша, считаем средний цвет, чуть подмешиваем тона темы и подбираем цвет текста
 * по яркости — поэтому на любой обложке текст читается.
 */
public class NkgramProfileMusicCard extends FrameLayout implements NotificationCenter.NotificationCenterDelegate {

    private final Theme.ResourcesProvider resourcesProvider;

    /** Внутренняя плашка с фоном: внешние поля дают воздух при любом layout-менеджере списка. */
    private final FrameLayout cardView;
    private final ImageView coverView;
    private final TextView titleView;
    private final TextView authorView;
    private final PlayPauseButton playButton;

    private Runnable openListener;

    private int account;
    private TLRPC.Document document;
    private long boundDocumentId;
    private boolean coverLoading;
    /** Слушаем fileLoaded, чтобы не опрашивать загрузку в цикле. */
    private boolean observing;

    private int backgroundColor = 0xFF5B8CFF;
    private int textColor = Color.WHITE;
    private int secondaryTextColor = 0xB3FFFFFF;

    public NkgramProfileMusicCard(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setWillNotDraw(false);

        cardView = new FrameLayout(context);
        addView(cardView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT,
                Gravity.TOP | Gravity.LEFT, 10, 10, 10, 18));

        coverView = new ImageView(context);
        coverView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), AndroidUtilities.dp(org.telegram.ui.ActionBar.NkgramDesign.isFluent() ? 4 : 14));
            }
        });
        coverView.setClipToOutline(true);
        cardView.addView(coverView, LayoutHelper.createFrame(48, 48, Gravity.LEFT | Gravity.CENTER_VERTICAL, 14, 0, 0, 0));

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        cardView.addView(titleView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                Gravity.LEFT | Gravity.TOP, 74, 18, 62, 0));

        authorView = new TextView(context);
        authorView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        authorView.setSingleLine(true);
        authorView.setEllipsize(TextUtils.TruncateAt.END);
        cardView.addView(authorView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT,
                Gravity.LEFT | Gravity.TOP, 74, 38, 62, 0));

        playButton = new PlayPauseButton(context);
        playButton.setOnClickListener(v -> togglePreview());
        cardView.addView(playButton, LayoutHelper.createFrame(38, 38, Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 12, 0));

        setOnClickListener(v -> {
            if (openListener != null) {
                openListener.run();
            }
        });

        applyColors();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // 76 dp плашка + 10 сверху и 18 снизу — отдельный блок, который не липнет к соседям.
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(76 + 10 + 18), MeasureSpec.EXACTLY));
    }

    /**
     * NKgram: перекрываем фон секции под нами.
     * Без этого рамка (карточка) соседнего блока — например, прикреплённого канала —
     * визуально «растягивается» и на эту строку, и два блока читаются как один.
     * Рисуем ровно тот же фон, что у страницы профиля.
     */
    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(pageBackgroundColor());
    }

    /**
     * Цвет фона страницы профиля. Берём его прямо у списка, в котором мы лежим
     * ({@code listView.setBackgroundColor(...)}), чтобы полоса вокруг карточки
     * совпадала с фоном страницы, а не с цветом карточек.
     */
    private int pageBackgroundColor() {
        try {
            final View parent = getParent() instanceof View ? (View) getParent() : null;
            final Drawable background = parent != null ? parent.getBackground() : null;
            if (background instanceof ColorDrawable) {
                final int color = ((ColorDrawable) background).getColor();
                if (Color.alpha(color) == 255) {
                    return color;
                }
            }
        } catch (Throwable ignore) {
        }
        if (SharedConfig.nkgram_material3) {
            return org.telegram.ui.ActionBar.NkgramM3Colors.surface();
        }
        return Theme.getColor(Theme.key_windowBackgroundGray, resourcesProvider);
    }

    /** Привязка к закреплённому треку профиля. */
    public void setDocument(int account, TLRPC.Document document) {
        this.account = account;
        this.document = document;

        if (document == null) {
            setVisibility(GONE);
            return;
        }
        setVisibility(VISIBLE);

        String title = null;
        String author = null;
        for (int i = 0; i < document.attributes.size(); i++) {
            final TLRPC.DocumentAttribute attribute = document.attributes.get(i);
            if (attribute instanceof TLRPC.TL_documentAttributeAudio) {
                title = attribute.title;
                author = attribute.performer;
                break;
            }
        }
        if (TextUtils.isEmpty(title)) {
            title = FileLoader.getDocumentFileName(document);
        }
        if (TextUtils.isEmpty(author)) {
            author = "";
        }
        titleView.setText(title);
        authorView.setText(author);
        authorView.setVisibility(author.length() > 0 ? VISIBLE : GONE);
        if (author.length() == 0) {
            titleView.setTranslationY(AndroidUtilities.dp(6));
        } else {
            titleView.setTranslationY(0);
        }

        loadCoverAndColor();
        refreshState();

        // Автопревью: если профиль открыт, тихо играем закреплённый трек.
        NkgramMusicPreview.play(account, document);
    }

    public void setOnOpenListener(Runnable listener) {
        openListener = listener;
    }

    public void refreshState() {
        playButton.setPlaying(NkgramMusicPreview.isPlaying()
                && NkgramMusicPreview.getCurrentDocumentId() == boundDocumentId);
        playButton.invalidate();
    }

    private void togglePreview() {
        if (document == null) {
            return;
        }
        if (NkgramMusicPreview.isPlaying() && NkgramMusicPreview.getCurrentDocumentId() == boundDocumentId) {
            NkgramMusicPreview.stop();
        } else {
            NkgramMusicPreview.play(account, document);
        }
        postDelayed(this::refreshState, 60);
    }

    /* ============================ Обложка и цвет ============================ */

    private void loadCoverAndColor() {
        final TLRPC.Document doc = document;
        boundDocumentId = doc != null ? doc.id : 0;
        if (doc == null) {
            coverView.setImageDrawable(null);
            return;
        }

        // Пока грузим настоящую обложку — показываем музыкальную заглушку.
        coverView.setImageResource(R.drawable.files_music);
        startObserving();
        loadCoverAttempt(0);
    }

    @Override
    protected void onDetachedFromWindow() {
        coverLoading = false;
        stopObserving();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        coverLoading = true;
    }

    private void startObserving() {
        if (observing) {
            return;
        }
        observing = true;
        try {
            NotificationCenter.getInstance(account).addObserver(this, NotificationCenter.fileLoaded);
        } catch (Throwable ignore) {
        }
    }

    private void stopObserving() {
        if (!observing) {
            return;
        }
        observing = false;
        try {
            NotificationCenter.getInstance(account).removeObserver(this, NotificationCenter.fileLoaded);
        } catch (Throwable ignore) {
        }
    }

    /**
     * Обложка появляется событийно: как только докачался аудиофайл или его миниатюра,
     * сразу перечитываем её. Так нет опроса в цикле (это и было главным лагом профиля).
     */
    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id != NotificationCenter.fileLoaded || document == null) {
            return;
        }
        try {
            final String name = args != null && args.length > 0 && args[0] instanceof String ? (String) args[0] : null;
            if (name == null) {
                return;
            }
            final String audioName = FileLoader.getAttachFileName(document);
            final TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(document.thumbs, 160);
            final String thumbName = thumb != null ? FileLoader.getAttachFileName(thumb) : null;
            if (name.equals(audioName) || (thumbName != null && name.equals(thumbName))) {
                loadCoverAttempt(0);
            }
        } catch (Throwable ignore) {
        }
    }

    /**
     * Обложка по цепочке: миниатюра из кэша → догрузка миниатюры → обложка из тегов файла →
     * заглушка. Так карточка показывает картинку почти всегда, даже если превью ещё не качалось.
     */
    private void loadCoverAttempt(final int attempt) {
        final TLRPC.Document doc = document;
        if (doc == null || !coverLoading) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            Bitmap bitmap = decodeThumb(doc);
            if (bitmap == null && attempt >= 2) {
                // Миниатюры нет — пробуем обложку, вшитую в теги самого трека.
                bitmap = decodeEmbeddedCover(doc);
            }
            final Bitmap result = bitmap;
            final int color = bitmap != null ? dominantColor(bitmap) : 0;

            AndroidUtilities.runOnUIThread(() -> {
                if (boundDocumentId != doc.id || !coverLoading) {
                    return;
                }
                if (result != null) {
                    coverView.setImageBitmap(result);
                    if (color != 0) {
                        backgroundColor = color;
                        applyColors();
                    }
                    return;
                }
                if (attempt < 4) {
                    // Лёгкий редкий повтор на случай, если fileLoaded прошёл мимо;
                    // основной сигнал — событие загрузки выше.
                    requestThumbDownload(doc);
                    requestAudioDownload(doc);
                    postDelayed(() -> loadCoverAttempt(attempt + 1), 1200);
                }
            });
        });
    }

    /** Просит сам аудиофайл: из его тегов мы достаём обложку, если миниатюр нет. */
    private void requestAudioDownload(TLRPC.Document doc) {
        try {
            FileLoader.getInstance(account).loadFile(doc, null, FileLoader.PRIORITY_LOW, 1);
        } catch (Throwable ignore) {
        }
    }

    private Bitmap decodeThumb(TLRPC.Document doc) {
        try {
            final TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(doc.thumbs, 160);
            if (thumb != null) {
                final File file = FileLoader.getInstance(account).getPathToAttach(thumb, true);
                if (file != null && file.exists() && file.length() > 0) {
                    return BitmapFactory.decodeFile(file.getAbsolutePath());
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    private void requestThumbDownload(TLRPC.Document doc) {
        try {
            final TLRPC.PhotoSize thumb = FileLoader.getClosestPhotoSizeWithSize(doc.thumbs, 160);
            if (thumb == null) {
                return;
            }
            final ImageLocation location = ImageLocation.getForDocument(thumb, doc);
            if (location != null) {
                FileLoader.getInstance(account).loadFile(location, doc, null, FileLoader.PRIORITY_NORMAL, 1);
            }
        } catch (Throwable ignore) {
        }
    }

    /** Обложка из метаданных самого аудиофайла: миниатюр у документа часто нет вообще. */
    private Bitmap decodeEmbeddedCover(TLRPC.Document doc) {
        try {
            final File audio = FileLoader.getInstance(account).getPathToAttach(doc, false);
            if (audio != null && audio.exists() && audio.length() > 0) {
                final org.telegram.messenger.audioinfo.AudioInfo info =
                        org.telegram.messenger.audioinfo.AudioInfo.getAudioInfo(audio);
                if (info != null) {
                    final Bitmap cover = info.getCover();
                    if (cover != null && !cover.isRecycled()) {
                        return cover;
                    }
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    /** Основной оттенок обложки: средний цвет по уменьшенной копии. */
    private static int dominantColor(Bitmap bitmap) {
        if (bitmap == null) {
            return 0;
        }
        Bitmap small = null;
        try {
            final int w = Math.max(1, Math.min(28, bitmap.getWidth()));
            final int h = Math.max(1, Math.min(28, bitmap.getHeight()));
            small = Bitmap.createScaledBitmap(bitmap, w, h, true);
            long r = 0, g = 0, b = 0;
            int count = 0;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    final int color = small.getPixel(x, y);
                    if ((color >>> 24) < 40) {
                        continue;
                    }
                    r += (color >> 16) & 0xFF;
                    g += (color >> 8) & 0xFF;
                    b += color & 0xFF;
                    count++;
                }
            }
            if (count == 0) {
                return 0;
            }
            return Color.rgb((int) (r / count), (int) (g / count), (int) (b / count));
        } catch (Throwable e) {
            return 0;
        } finally {
            if (small != null && small != bitmap) {
                small.recycle();
            }
        }
    }

    private void applyColors() {
        final int base = backgroundColor;
        final float luma = (0.299f * ((base >> 16) & 0xFF) + 0.587f * ((base >> 8) & 0xFF) + 0x0 + 0.114f * (base & 0xFF)) / 255f;
        final boolean dark = luma < 0.55f;

        final int top = dark ? blend(base, 0xFF000000, 0.18f) : blend(base, 0xFFFFFFFF, 0.10f);
        final int bottom = dark ? blend(base, 0xFF000000, 0.42f) : blend(base, 0xFFFFFFFF, 0.32f);
        final GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{top, bottom});
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setCornerRadius(AndroidUtilities.dp(org.telegram.ui.ActionBar.NkgramDesign.isFluent() ? 4 : 22));
        drawable.setStroke(Math.max(1, AndroidUtilities.dp(1)), dark ? 0x22FFFFFF : 0x22000000);
        cardView.setBackground(drawable);

        textColor = dark ? 0xFFFFFFFF : 0xFF10131A;
        secondaryTextColor = dark ? 0xB3FFFFFF : 0x9910131A;

        titleView.setTextColor(textColor);
        authorView.setTextColor(secondaryTextColor);
        playButton.setColors(textColor, dark ? 0x2EFFFFFF : 0x1F000000);
    }

    private static int blend(int c1, int c2, float t) {
        final int r = (int) (((c1 >> 16) & 0xFF) * (1 - t) + ((c2 >> 16) & 0xFF) * t);
        final int g = (int) (((c1 >> 8) & 0xFF) * (1 - t) + ((c2 >> 8) & 0xFF) * t);
        final int b = (int) ((c1 & 0xFF) * (1 - t) + (c2 & 0xFF) * t);
        return Color.rgb(Math.min(255, Math.max(0, r)), Math.min(255, Math.max(0, g)), Math.min(255, Math.max(0, b)));
    }

    /* ============================ Кнопка play/pause ============================ */

    private static class PlayPauseButton extends View {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint circlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private boolean playing;

        PlayPauseButton(Context context) {
            super(context);
            circlePaint.setStyle(Paint.Style.FILL);
        }

        void setColors(int iconColor, int circleColor) {
            paint.setColor(iconColor);
            circlePaint.setColor(circleColor);
            invalidate();
        }

        void setPlaying(boolean value) {
            playing = value;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            final float w = getWidth();
            final float h = getHeight();
            final float r = Math.min(w, h) / 2f;
            canvas.drawCircle(w / 2f, h / 2f, r, circlePaint);

            path.rewind();
            if (playing) {
                // пауза: две вертикальные полоски
                final float barW = r * 0.22f;
                final float barH = r * 0.86f;
                final float gap = r * 0.22f;
                final float left = w / 2f - gap / 2f - barW;
                path.addRoundRect(left, h / 2f - barH / 2f, left + barW, h / 2f + barH / 2f, barW / 2f, barW / 2f, Path.Direction.CW);
                final float right = w / 2f + gap / 2f;
                path.addRoundRect(right, h / 2f - barH / 2f, right + barW, h / 2f + barH / 2f, barW / 2f, barW / 2f, Path.Direction.CW);
            } else {
                // play: треугольник со скруглением
                final float size = r * 0.9f;
                final float cx = w / 2f;
                final float cy = h / 2f;
                path.moveTo(cx - size * 0.32f, cy - size * 0.5f);
                path.lineTo(cx - size * 0.32f, cy + size * 0.5f);
                path.lineTo(cx + size * 0.55f, cy);
                path.close();
            }
            canvas.drawPath(path, paint);
        }
    }
}
