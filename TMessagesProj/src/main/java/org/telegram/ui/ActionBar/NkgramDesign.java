package org.telegram.ui.ActionBar;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.SharedConfig;

/**
 * NKgram: единый резолвер дизайна (Classic / Material 3 / Fluent) для пилюль и хрома.
 * Цвета и геометрия M3 остаются в NkgramM3/NkgramM3Colors; здесь — только выбор режима.
 */
public final class NkgramDesign {

    private NkgramDesign() {
    }

    public static boolean isFluent() {
        return SharedConfig.nkgram_fluent;
    }

    /** Чистый Material 3 (не Fluent). */
    public static boolean isMaterial() {
        return SharedConfig.nkgram_material3 && !SharedConfig.nkgram_fluent;
    }

    /** Разрешено ли настоящее liquid glass (линза/преломление) для пилюль. */
    public static boolean liquidGlassAllowed() {
        if (MessagesController.getGlobalMainSettings().getBoolean("nkgram_liquid_glass_everywhere", false)) {
            return true;
        }
        if (SharedConfig.nkgram_fluent || SharedConfig.nkgram_material3) {
            return false;
        }
        return true;
    }

    /** Пилюли рисуются дизайн-стилем (M3/Flunet), а не liquid glass. */
    public static boolean isDesignPill() {
        return (SharedConfig.nkgram_fluent || SharedConfig.nkgram_material3) && !liquidGlassAllowed();
    }

    /** Радиус пилюли по высоте: Fluent — 8 dp, M3 — капсула, иначе как просили. */
    public static float pillRadiusDp(float heightDp) {
        if (SharedConfig.nkgram_fluent) {
            return 4f;
        }
        return heightDp / 2f;
    }

    public static int actionPillRadiusDp() {
        if (isFluent()) {
            return 4;
        }
        if (isMaterial()) {
            return 29;
        }
        return 23;
    }
}
