package org.telegram.ui.Components;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;

/**
 * NKgram: фон экранов входа и регистрации в духе Material 3.
 * <p>
 * В M3 нет «обоев» — глубину дают тональные градиенты и мягкие световые пятна акцента.
 * Поэтому вместо однотонного окна рисуем:
 * <ul>
 *     <li>базовый вертикальный градиент от поверхности к осветлённому primaryContainer;</li>
 *     <li>два больших радиальных «свечения» акцентом — сверху слева и снизу справа;</li>
 *     <li>нижнее затухание к поверхности, чтобы кнопка и поля читались на любом фоне.</li>
 * </ul>
 * Рисуется одним проходом и только когда включён пресет Material 3, поэтому «Классика»
 * остаётся с обычным фоном окна.
 */
public class NkgramAuthBackground extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect bounds = new Rect();

    private Shader baseShader;
    private Shader glowTopShader;
    private Shader glowBottomShader;
    private Shader bottomScrim;

    public NkgramAuthBackground() {
        paint.setStyle(Paint.Style.FILL);
    }

    private void buildShaders() {
        final int w = bounds.width();
        final int h = bounds.height();
        if (w <= 0 || h <= 0) {
            baseShader = glowTopShader = glowBottomShader = bottomScrim = null;
            return;
        }

        final boolean dark = NkgramM3.dark();
        final int surface = NkgramM3Colors.surface();
        final int primary = NkgramM3Colors.primary();
        final int container = NkgramM3Colors.primaryContainer();

        // базовый градиент: сверху — поверхность, снизу — мягкий тон акцента
        final int baseTop = surface;
        final int baseBottom = ColorUtils.blendARGB(surface, container, dark ? 0.55f : 0.42f);
        baseShader = new LinearGradient(
                bounds.left, bounds.top, bounds.left, bounds.bottom,
                baseTop, baseBottom, Shader.TileMode.CLAMP);

        // верхнее свечение акцентом
        final float topRadius = Math.max(w, h) * 0.72f;
        glowTopShader = new RadialGradient(
                bounds.left + w * 0.16f, bounds.top + h * 0.10f, topRadius,
                new int[]{
                        NkgramM3.alpha(primary, dark ? 0.30f : 0.22f),
                        NkgramM3.alpha(primary, 0f)
                },
                new float[]{0f, 1f}, Shader.TileMode.CLAMP);

        // нижнее свечение тональным контейнером
        final float bottomRadius = Math.max(w, h) * 0.78f;
        glowBottomShader = new RadialGradient(
                bounds.left + w * 0.92f, bounds.top + h * 0.86f, bottomRadius,
                new int[]{
                        NkgramM3.alpha(container, dark ? 0.42f : 0.38f),
                        NkgramM3.alpha(container, 0f)
                },
                new float[]{0f, 1f}, Shader.TileMode.CLAMP);

        // нижнее затухание: контент у кнопки не «плывёт» по градиенту
        bottomScrim = new LinearGradient(
                bounds.left, bounds.top + h * 0.55f, bounds.left, bounds.bottom,
                NkgramM3.alpha(surface, 0f), NkgramM3.alpha(surface, dark ? 0.72f : 0.62f),
                Shader.TileMode.CLAMP);
    }

    @Override
    public void setBounds(int left, int top, int right, int bottom) {
        super.setBounds(left, top, right, bottom);
        final boolean changed = bounds.left != left || bounds.top != top
                || bounds.right != right || bounds.bottom != bottom;
        bounds.set(left, top, right, bottom);
        if (changed || baseShader == null) {
            buildShaders();
        }
    }

    @Override
    public void setBounds(@NonNull Rect rect) {
        setBounds(rect.left, rect.top, rect.right, rect.bottom);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (bounds.isEmpty()) {
            return;
        }
        if (baseShader == null) {
            buildShaders();
        }
        if (baseShader == null) {
            return;
        }

        paint.setShader(baseShader);
        canvas.drawRect(bounds, paint);

        paint.setShader(glowTopShader);
        canvas.drawRect(bounds, paint);

        paint.setShader(glowBottomShader);
        canvas.drawRect(bounds, paint);

        paint.setShader(bottomScrim);
        canvas.drawRect(bounds, paint);

        paint.setShader(null);
    }

    @Override
    public void setAlpha(int alpha) {
        // фон всегда полностью непрозрачен: прозрачность задаётся цветами шейдеров
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        // фон не перекрашивается снаружи
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }

    /** Радиус «сквиркла» под логотип: используется экранами входа. */
    public static float logoCornerRadiusDp() {
        return 34f;
    }

    /** Размер логотипа в dp — одинаковый на регистрации и на приветственном экране. */
    public static int logoSizeDp() {
        return 88;
    }

    /** Внутренний отступ логотипа внутри «сквиркла», dp. */
    public static int logoPaddingDp() {
        return 9;
    }

    /** Тень «сквиркла»: в M3 это скорее тональный слой, но лёгкая элевация допустима. */
    public static int logoElevationDp() {
        return 6;
    }

    /** Дополнительный «воздух» между логотипом и заголовком, dp. */
    public static int logoBottomMarginDp() {
        return 16;
    }
}
