package org.telegram.messenger;

import android.os.SystemClock;

/**
 * NKgram: глобальная шина «реального бита».
 * <p>
 * Светлячки на фоне списка чатов должны прыгать не по таймеру, а по музыке. Взять звук
 * с микрофона нельзя (лишнее разрешение и запись), поэтому используем то, что в клиенте
 * уже есть: {@code VideoPlayer} прогоняет PCM-буферы через FFT и отдаёт 7 значений
 * (6 полос + общая амплитуда) в {@code AudioVisualizerDelegate}. Раньше эти данные
 * получал только эквалайзер в пузыре сообщения; теперь они же попадают сюда —
 * из {@link MediaController} в одну строчку.
 * <p>
 * Почему опрос, а не колбэки: FFT приходит ~8 раз в секунду (внутри плеера стоит
 * ограничение на 64 мс и задержка 130 мс). Рисование идёт на 60 fps, и гладкую
 * реакцию даёт не частота данных, а пружины в самой вьюхе. Поэтому здесь только
 * «последний известный кадр спектра», а всю анимацию считает
 * {@code NkgramFirefliesView}.
 * <p>
 * Жизненный цикл: вьюха при подключении к окну вызывает {@link #retain()}, при
 * отключении — {@link #release()}. Пока счётчик нулевой, {@link #needsUpdates()}
 * возвращает false, и плеер не тратит время на FFT (у него есть своя проверка
 * {@code needUpdate()}).
 */
public final class NkgramBeat {

    /** Полос в спектре: 6 частей + общая амплитуда последним элементом. */
    public static final int BANDS = 7;

    private static final float[] bands = new float[BANDS];

    private static volatile boolean playing;
    private static volatile int frameId;
    private static volatile long lastFrameTime;
    private static volatile float energy;
    private static volatile float bass;

    /**
     * Сколько вьюх сейчас хотят данные (список чатов открыт и светлячки включены).
     * volatile — потому что читается из аудио-потока в {@code needUpdate()}, а меняется
     * на UI-потоке при подключении/отключении списка чатов.
     */
    private static volatile int refCount;

    private NkgramBeat() {
    }

    /** Вьюха подключилась к окну: с этого момента FFT нужен. */
    public static void retain() {
        refCount++;
    }

    /** Вьюха отключилась: если больше никто не просит, FFT выключается. */
    public static void release() {
        if (refCount > 0) {
            refCount--;
        }
    }

    /**
     * Нужны ли данные прямо сейчас. Эту проверку вызывает плеер в
     * {@code needUpdate()}: если список чатов не на экране, лишний FFT не считаем.
     */
    public static boolean needsUpdates() {
        return refCount > 0 && SharedConfig.nkgram_fireflies;
    }

    /**
     * Играет ли музыка. Дополнительно проверяем свежесть последнего кадра: если
     * плеер умер/замер без колбэка, рой всё равно должен собраться в логотип,
     * а не висеть в сфере.
     */
    public static boolean isPlaying() {
        return playing && lastFrameTime > 0
                && SystemClock.elapsedRealtime() - lastFrameTime < 3000;
    }

    /** Номер кадра спектра: по нему вьюха понимает, что пришли новые данные. */
    public static int getFrameId() {
        return frameId;
    }

    /** Общая амплитуда последнего кадра, 0..1. */
    public static float getEnergy() {
        return energy;
    }

    /** Нижние частоты (бас и бочка), 0..1. */
    public static float getBass() {
        return bass;
    }

    /** Полоса 0..5, где 0 — самые низкие частоты. */
    public static float getBand(int index) {
        if (index < 0) {
            return 0;
        }
        return bands[Math.min(BANDS - 1, index)];
    }

    /**
     * Точка входа из плеера. Вызывается на главном потоке (VideoPlayer постит
     * обновление в Handler главного лупера), поэтому дополнительная синхронизация
     * не нужна — только volatile-поля для {@code needUpdate()} на аудио-потоке.
     *
     * @param isPlaying playWhenReady у текущего аудио-плеера
     * @param values    6 полос + общая амплитуда; {@code null}, когда звука нет
     */
    public static void onVisualizerUpdate(boolean isPlaying, float[] values) {
        if (!isPlaying || values == null || values.length == 0) {
            playing = false;
            energy = 0;
            bass = 0;
            for (int i = 0; i < BANDS; i++) {
                bands[i] = 0;
            }
            frameId++;
            return;
        }

        final float total = values.length > BANDS ? values[BANDS - 1] : values[values.length - 1];
        float low = 0;
        // Полосы информативны только при заметной громкости: внутри плеера при
        // амплитуде ниже 0.4 они обнуляются, и тогда работаем по общей громкости.
        if (values.length > 1) {
            low = Math.max(values[0], (values[0] + values[1]) * 0.5f);
        }
        if (low <= 0) {
            low = total * 0.55f;
        }

        energy = clamp01(total);
        bass = clamp01(low);
        for (int i = 0; i < BANDS; i++) {
            bands[i] = i < values.length ? clamp01(values[i]) : 0;
        }
        playing = true;
        lastFrameTime = SystemClock.elapsedRealtime();
        frameId++;
    }

    /** Когда пришёл последний кадр — для синтетического продолжения. */
    public static long getLastFrameTime() {
        return lastFrameTime;
    }

    private static float clamp01(float v) {
        if (v < 0) {
            return 0;
        }
        return Math.min(v, 1f);
    }
}
