package org.telegram.messenger;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.VideoPlayer;

import java.io.File;

/**
 * NKgram: тихое превью закреплённой музыки в профиле.
 * <p>
 * Как в Instagram: заходишь в профиль человека — тихо играет его трек. Чтобы это не
 * влезало в то, что человек слушает, превью идёт <b>отдельным каналом</b>: свой
 * {@link VideoPlayer} со своей громкостью (30 %), плавным появлением и затуханием.
 * Основной плеер Telegram при этом не трогается вообще.
 * <p>
 * Трек, закреплённый в профиле, уже лежит в кэше клиента (его качали при закреплении),
 * но на всякий случай при отсутствии файла мы просим докачку и повторяем попытку.
 * Играем весь трек по кругу, пока профиль на экране.
 */
public final class NkgramMusicPreview {

    private static final float VOLUME = 0.30f;
    private static final int FADE_MS = 420;
    private static final int MAX_RETRIES = 8;

    private static final Handler handler = new Handler(Looper.getMainLooper());

    private static VideoPlayer player;
    private static long currentId;
    private static int currentAccount;
    private static boolean playing;
    private static int retries;

    private NkgramMusicPreview() {
    }

    public static boolean isPlaying() {
        return playing;
    }

    public static long getCurrentDocumentId() {
        return currentId;
    }

    /**
     * Запускает (или продолжает) тихое превью документа. Повторный вызов с тем же
     * треком ничего не делает, поэтому можно звать из привязки списка сколько угодно.
     */
    public static void play(int account, TLRPC.Document document) {
        if (document == null || !SharedConfig.nkgram_profile_music_autoplay) {
            stop();
            return;
        }
        if (playing && currentId == document.id && currentAccount == account) {
            return;
        }

        File file = null;
        try {
            file = FileLoader.getInstance(account).getPathToAttach(document, false);
        } catch (Throwable ignore) {
        }

        if (file == null || !file.exists() || file.length() <= 0) {
            // Файла ещё нет — просим загрузку и вернёмся к этому через секунду.
            try {
                FileLoader.getInstance(account).loadFile(document, null, FileLoader.PRIORITY_LOW, 1);
            } catch (Throwable ignore) {
            }
            if (retries < MAX_RETRIES) {
                retries++;
                final TLRPC.Document retryDocument = document;
                handler.postDelayed(() -> play(account, retryDocument), 900);
            }
            return;
        }

        release();
        try {
            final VideoPlayer p = new VideoPlayer();
            p.setLooping(true);
            p.setVolume(0f);
            p.setDelegate(new VideoPlayer.VideoPlayerDelegate() {
                @Override
                public void onStateChanged(boolean playWhenReady, int playbackState) {
                }

                @Override
                public void onError(VideoPlayer player, Exception e) {
                    stop();
                }

                @Override
                public void onVideoSizeChanged(int width, int height, int unappliedRotationDegrees, float pixelWidthHeightRatio) {
                }

                @Override
                public void onRenderedFirstFrame() {
                }
            });
            p.preparePlayer(Uri.fromFile(file), "other");
            p.play();
            player = p;
            playing = true;
            currentId = document.id;
            currentAccount = account;
            retries = 0;
            fadeIn();
        } catch (Throwable e) {
            FileLog.e("NkgramMusicPreview: cannot play preview", e);
            stop();
        }
    }

    /** Пауза без сброса трека: тихо, чтобы не мешать, когда профиль уходит в фон. */
    public static void pause() {
        final VideoPlayer p = player;
        if (p != null && playing) {
            try {
                p.pause();
            } catch (Throwable ignore) {
            }
        }
    }

    /** Остановить превью и освободить плеер: вызывается при выходе из профиля. */
    public static void stop() {
        playing = false;
        currentId = 0;
        retries = 0;
        handler.removeCallbacksAndMessages(null);
        release();
    }

    private static void release() {
        final VideoPlayer p = player;
        player = null;
        if (p != null) {
            try {
                p.setVolume(0f);
                p.releasePlayer(true);
            } catch (Throwable ignore) {
            }
        }
    }

    private static void fadeIn() {
        final long start = SystemClock.elapsedRealtime();
        handler.post(new Runnable() {
            @Override
            public void run() {
                final VideoPlayer p = player;
                if (p == null || !playing) {
                    return;
                }
                final float t = Math.min(1f, (SystemClock.elapsedRealtime() - start) / (float) FADE_MS);
                try {
                    p.setVolume(VOLUME * t);
                } catch (Throwable ignore) {
                }
                if (t < 1f) {
                    handler.postDelayed(this, 16);
                }
            }
        });
    }
}
