package org.telegram.messenger;

import android.content.Context;
import android.media.MediaPlayer;

import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.InputStream;

/**
 * NKgram Wrapped: музыка экрана итогов.
 * <p>
 * Фон — {@code res/raw/nkgram_wrapped_song.aac} (зацикленный), на слайде
 * любимой песни играет уже сама песня из Telegram (файл берём из кэша и при
 * необходимости докачиваем).
 * <p>
 * Ритм для анимаций не декодируем на телефоне: огибающая посчитана офлайн
 * (см. {@code _nk_wrapped_beat.py}) и лежит в {@code res/raw/nkgram_wrapped_beat.bin}
 * — два байта на кадр (энергия и бас), 24 кадра в секунду. Это дешево и точно
 * совпадает с музыкой по позиции плеера.
 */
public final class NkgramWrappedAudio {

    private static final int FPS = 24;
    private static final float MUSIC_VOLUME = 0.75f;

    private MediaPlayer player;
    private byte[] beat;
    private int account;
    private boolean playing;

    /** Играет песня из Telegram (а не встроенный саундтрек). */
    private TLRPC.Document externalDocument;
    private NotificationCenter.NotificationCenterDelegate fileDelegate;
    private Runnable pendingOnReady;

    /* ============================ Запуск / стоп ============================ */

    public void start(int account) {
        this.account = account;
        playWrapped();
    }

    public void stop() {
        unregisterFileListener();
        release();
        playing = false;
    }

    public boolean isPlaying() {
        return playing;
    }

    private void release() {
        if (player != null) {
            try {
                player.stop();
            } catch (Throwable ignore) {
            }
            try {
                player.release();
            } catch (Throwable ignore) {
            }
            player = null;
        }
        playing = false;
    }

    private void ensureBeat() {
        if (beat != null) {
            return;
        }
        final Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return;
        }
        try (InputStream stream = context.getResources().openRawResource(R.raw.nkgram_wrapped_beat)) {
            final byte[] buffer = new byte[stream.available()];
            int offset = 0;
            while (offset < buffer.length) {
                final int read = stream.read(buffer, offset, buffer.length - offset);
                if (read <= 0) {
                    break;
                }
                offset += read;
            }
            beat = buffer;
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: beat failed", e);
        }
    }

    /** Встроенный саундтрек: зациклен, тихо появляется. */
    public void playWrapped() {
        final Context context = ApplicationLoader.applicationContext;
        if (context == null) {
            return;
        }
        ensureBeat();
        unregisterFileListener();
        externalDocument = null;
        release();
        try {
            final MediaPlayer created = MediaPlayer.create(context, R.raw.nkgram_wrapped_song);
            if (created == null) {
                return;
            }
            player = created;
            player.setLooping(true);
            player.setVolume(0f, 0f);
            player.start();
            playing = true;
            fadeTo(MUSIC_VOLUME);
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: soundtrack failed", e);
            release();
        }
    }

    /** Слайд любимой песни: включаем саму песню, а если файла нет — докачиваем. */
    public void playDocument(int account, TLRPC.Document document, Runnable onReady) {
        this.account = account;
        if (document == null) {
            playWrapped();
            if (onReady != null) {
                onReady.run();
            }
            return;
        }
        final FileLoader loader = FileLoader.getInstance(account);
        final File file = loader.getPathToAttach(document, true);
        if (file != null && file.exists() && file.length() > 0) {
            playFile(document, file, onReady);
            return;
        }
        externalDocument = document;
        pendingOnReady = onReady;
        registerFileListener(document);
        try {
            loader.loadFile(document, null, 0, 0);
        } catch (Throwable ignore) {
        }
    }

    private void playFile(TLRPC.Document document, File file, Runnable onReady) {
        unregisterFileListener();
        externalDocument = document;
        release();
        try {
            final MediaPlayer created = new MediaPlayer();
            created.setDataSource(file.getAbsolutePath());
            created.setLooping(true);
            created.prepare();
            created.setVolume(MUSIC_VOLUME, MUSIC_VOLUME);
            created.start();
            player = created;
            playing = true;
        } catch (Throwable e) {
            FileLog.e("NkgramWrapped: song failed", e);
            playWrapped();
        }
        if (onReady != null) {
            onReady.run();
        }
    }

    private void registerFileListener(TLRPC.Document document) {
        unregisterFileListener();
        final String fileName = FileLoader.getAttachFileName(document);
        fileDelegate = (id, accountNum, args) -> {
            if (id == NotificationCenter.fileLoaded && args != null && args.length > 0
                    && fileName.equals(args[0])) {
                final File file = FileLoader.getInstance(this.account).getPathToAttach(document, true);
                final Runnable ready = pendingOnReady;
                pendingOnReady = null;
                if (file != null && file.exists()) {
                    playFile(document, file, ready);
                }
            }
        };
        NotificationCenter.getInstance(account).addObserver(fileDelegate, NotificationCenter.fileLoaded);
    }

    private void unregisterFileListener() {
        if (fileDelegate != null) {
            NotificationCenter.getInstance(account).removeObserver(fileDelegate, NotificationCenter.fileLoaded);
            fileDelegate = null;
        }
    }

    private void fadeTo(float target) {
        AndroidUtilities.runOnUIThread(() -> {
            if (player == null) {
                return;
            }
            try {
                player.setVolume(target, target);
            } catch (Throwable ignore) {
            }
        }, 380);
    }

    /* ============================ Ритм ============================ */

    private int positionMs() {
        if (player == null) {
            return 0;
        }
        try {
            return player.getCurrentPosition();
        } catch (Throwable e) {
            return 0;
        }
    }

    /** Энергия трека 0..1 для волн фона. */
    public float getEnergy() {
        if (!playing) {
            return 0f;
        }
        final int position = positionMs();
        if (externalDocument != null || beat == null) {
            // Огибающей для чужого файла нет — держим ровное «дыхание».
            final float t = position / 1000f;
            return 0.42f + 0.18f * (float) Math.sin(t * 1.7f) + 0.08f * (float) Math.sin(t * 5.3f);
        }
        return beatAt(position, false);
    }

    /** Бас 0..1 — по нему фон «толкается» сильнее. */
    public float getBass() {
        if (!playing) {
            return 0f;
        }
        final int position = positionMs();
        if (externalDocument != null || beat == null) {
            final float t = position / 1000f;
            return 0.30f + 0.22f * (float) Math.sin(t * 2.4f);
        }
        return beatAt(position, true);
    }

    private float beatAt(int positionMs, boolean bass) {
        final int frames = beat.length / 2;
        if (frames <= 0) {
            return 0f;
        }
        int frame = positionMs * FPS / 1000;
        if (frame < 0) {
            frame = 0;
        }
        if (frame >= frames) {
            frame = frames - 1;
        }
        return (beat[frame * 2 + (bass ? 1 : 0)] & 0xFF) / 255f;
    }
}
