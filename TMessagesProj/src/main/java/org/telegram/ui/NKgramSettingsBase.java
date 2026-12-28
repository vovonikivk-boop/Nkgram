package org.telegram.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.NkgramM3;
import org.telegram.ui.ActionBar.NkgramM3Colors;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NkgramM3Slider;
import org.telegram.ui.Components.NkgramM3Switch;
import org.telegram.ui.Components.NkgramTypography;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * NKgram: общая база для экранов настроек мода.
 * <p>
 * Два режима в одном месте:
 * <ul>
 *     <li><b>Классика</b> — прежние карточки и стандартные ячейки мессенджера;</li>
 *     <li><b>Material 3 Expressive</b> — крупные карточки (радиус 28 dp) на тональной
 *     поверхности, заголовки разделов акцентным цветом, иконки в тональных кружках,
 *     собственные свитчи и слайдеры M3, экспрессивные анимации появления.</li>
 * </ul>
 * Экраны разделов не знают, какой режим включён: они вызывают addHeader / addCheckCell /
 * addIntSlider, а база сама выбирает представление.
 */
public abstract class NKgramSettingsBase extends BaseFragment {

    /** Добавка к высоте строки настроек в классическом режиме: сверху и снизу. */
    private static final int ROW_VERTICAL_PADDING_DP = 6;

    protected Context ctx;
    protected SharedPreferences prefs;
    protected CardHostLayout cards;

    /* ============================ Поиск по настройкам ============================ */

    private static final int SEARCH_BAR_HEIGHT_DP = 52;

    private static final class SearchEntry {
        final View row;
        final String haystack;

        SearchEntry(View row, String haystack) {
            this.row = row;
            this.haystack = haystack;
        }
    }

    private final ArrayList<SearchEntry> searchEntries = new ArrayList<>();
    /** Заголовки разделов и сноски: при поиске прячем, чтобы не путали. */
    private final ArrayList<View> searchChrome = new ArrayList<>();
    private EditText searchField;
    private ImageView searchClear;
    private TextView searchEmptyView;

    /** Колбэк выбора из списка в диалоге. */
    public interface ChoiceListener {
        void onItemSelected(int index);
    }

    /** Колбэк изменения значения слайдера. */
    public interface SliderListener {
        void onValueChanged(float value);
    }

    /* ============================ Совместимые строки ============================ */

    /**
     * Строка-переключатель. Скрывает разницу между стандартной ячейкой мессенджера и
     * M3-строкой с собственным свитчем: разделы работают только через этот API.
     */
    public static class CheckRow {
        private final TextCheckCell classic;
        private final NkgramM3Switch m3switch;

        CheckRow(TextCheckCell classic, NkgramM3Switch m3switch) {
            this.classic = classic;
            this.m3switch = m3switch;
        }

        public void setChecked(boolean checked) {
            setChecked(checked, true);
        }

        public void setChecked(boolean checked, boolean animated) {
            if (classic != null) {
                classic.setChecked(checked);
            }
            if (m3switch != null) {
                m3switch.setChecked(checked, animated && !SharedConfig.nkgram_clean_no_animations);
            }
        }
    }

    /** Строка «название — значение». */
    public static class ValueRow {
        private final TextSettingsCell classic;
        private final M3Row m3row;

        ValueRow(TextSettingsCell classic, M3Row m3row) {
            this.classic = classic;
            this.m3row = m3row;
        }

        public void setTextAndValue(String title, String value, boolean divider) {
            if (classic != null) {
                classic.setTextAndValue(title, value, divider);
            }
            if (m3row != null) {
                m3row.setTitle(title);
                m3row.setValue(value);
            }
        }
    }

    protected View buildSettingsView(Context context, String title) {
        ctx = context;
        prefs = MessagesController.getGlobalMainSettings();

        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setTitle(title);
        if (AndroidUtilities.isTablet()) {
            actionBar.setOccupyStatusBar(false);
        }
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        fragmentView = new FrameLayout(context);
        // в Material 3 страница — самая светлая поверхность, карточки — тональные контейнеры
        fragmentView.setBackgroundColor(NkgramM3.enabled()
                ? NkgramM3Colors.surface()
                : Theme.getColor(Theme.key_windowBackgroundGray));
        final FrameLayout frameLayout = (FrameLayout) fragmentView;

        final ScrollView scrollView = new ScrollView(context);
        scrollView.setClipToPadding(false);
        scrollView.setPadding(0, 0, 0, AndroidUtilities.dp(NkgramM3.enabled() ? 24 : 0));
        frameLayout.addView(scrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT,
                Gravity.TOP, 0, SEARCH_BAR_HEIGHT_DP, 0, 0));

        cards = new CardHostLayout(context);
        scrollView.addView(cards, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | Gravity.LEFT));

        // NKgram: типографика применяется после того, как раздел собрал все строки
        cards.post(() -> NkgramTypography.applyToTree(cards, true));

        // NKgram: поиск по текущему экрану настроек
        final View searchBar = createSearchBar(context);
        frameLayout.addView(searchBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, SEARCH_BAR_HEIGHT_DP, Gravity.TOP));

        searchEmptyView = new TextView(context);
        searchEmptyView.setText("Ничего не найдено");
        searchEmptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        searchEmptyView.setGravity(Gravity.CENTER);
        searchEmptyView.setTextColor(NkgramM3.enabled()
                ? NkgramM3Colors.onSurfaceVariant()
                : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
        searchEmptyView.setVisibility(View.GONE);
        frameLayout.addView(searchEmptyView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));

        return fragmentView;
    }

    /** Строка поиска: тянется по ширине страницы, снизу — тонкий divider. */
    private View createSearchBar(Context context) {
        final FrameLayout bar = new FrameLayout(context);
        bar.setBackgroundColor(NkgramM3.enabled() ? NkgramM3Colors.surface() : Theme.getColor(Theme.key_windowBackgroundWhite));

        searchField = new EditText(context);
        searchField.setSingleLine(true);
        searchField.setBackground(null);
        searchField.setPadding(0, 0, 0, 0);
        searchField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        searchField.setTextColor(NkgramM3.enabled()
                ? NkgramM3Colors.onSurface()
                : Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        searchField.setHintTextColor(NkgramM3.enabled()
                ? NkgramM3Colors.onSurfaceVariant()
                : Theme.getColor(Theme.key_chat_messagePanelHint));
        searchField.setHint("Поиск по настройкам");
        searchField.setInputType(InputType.TYPE_CLASS_TEXT);
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchField.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (searchClear != null) {
                    searchClear.setVisibility(s != null && s.length() > 0 ? View.VISIBLE : View.GONE);
                }
                applySearchFilter(s == null ? "" : s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        bar.addView(searchField, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT,
                Gravity.CENTER_VERTICAL, 20, 0, 48, 0));

        searchClear = new ImageView(context);
        searchClear.setImageResource(R.drawable.ic_ab_close);
        searchClear.setScaleType(ImageView.ScaleType.CENTER);
        searchClear.setColorFilter(new PorterDuffColorFilter(NkgramM3.enabled()
                ? NkgramM3Colors.onSurfaceVariant()
                : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2), PorterDuff.Mode.SRC_IN));
        searchClear.setVisibility(View.GONE);
        searchClear.setContentDescription("Очистить поиск");
        searchClear.setOnClickListener(v -> searchField.setText(""));
        bar.addView(searchClear, LayoutHelper.createFrame(40, LayoutHelper.MATCH_PARENT,
                Gravity.RIGHT | Gravity.CENTER_VERTICAL, 0, 0, 4, 0));

        final View divider = new View(context);
        divider.setBackgroundColor(Theme.getColor(Theme.key_divider));
        bar.addView(divider, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 1, Gravity.BOTTOM));
        return bar;
    }

    /** Регистрирует строку для поиска: несколько частей текста склеиваются в один индекс. */
    private void registerSearchEntry(View row, String... parts) {
        if (row == null) {
            return;
        }
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] == null || parts[i].length() == 0) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(parts[i].toLowerCase(Locale.getDefault()));
        }
        searchEntries.add(new SearchEntry(row, sb.toString()));
    }

    private void registerSearchChrome(View view) {
        if (view != null) {
            searchChrome.add(view);
        }
    }

    /** Скрывает всё, что не совпало с запросом, и убирает пустые карточки. */
    private void applySearchFilter(String query) {
        final String q = query == null ? "" : query.trim().toLowerCase(Locale.getDefault());
        final boolean searching = q.length() > 0;

        for (int i = 0; i < searchChrome.size(); i++) {
            searchChrome.get(i).setVisibility(searching ? View.GONE : View.VISIBLE);
        }

        final Set<View> matched = Collections.newSetFromMap(new IdentityHashMap<View, Boolean>());
        for (int i = 0; i < searchEntries.size(); i++) {
            final SearchEntry entry = searchEntries.get(i);
            final boolean show = !searching || entry.haystack.contains(q);
            entry.row.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                matched.add(entry.row);
            }
        }

        final List<LinearLayout> allCards = cards.getAllCards();
        for (int i = 0; i < allCards.size(); i++) {
            final LinearLayout card = allCards.get(i);
            boolean hasVisible = false;
            for (int c = 0; c < card.getChildCount(); c++) {
                final View child = card.getChildAt(c);
                // превью и прочие незарегистрированные вью при поиске тоже прячем
                if (!searching) {
                    child.setVisibility(View.VISIBLE);
                } else if (!matched.contains(child)) {
                    child.setVisibility(View.GONE);
                }
                if (child.getVisibility() == View.VISIBLE) {
                    hasVisible = true;
                }
            }
            card.setVisibility(!searching || hasVisible ? View.VISIBLE : View.GONE);
        }

        if (searchEmptyView != null) {
            searchEmptyView.setVisibility(searching && matched.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (searching) {
            cards.requestLayout();
        }
    }

    /* ============================ Ряды ============================ */

    /** Заголовок раздела + начало новой карточки под ним. */
    protected void addHeader(String text) {
        if (NkgramM3.enabled()) {
            final TextView header = new TextView(ctx);
            header.setText(text);
            header.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            header.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
            header.setLetterSpacing(0.02f);
            header.setTextColor(NkgramM3Colors.primary());
            header.setPadding(AndroidUtilities.dp(24), AndroidUtilities.dp(18), AndroidUtilities.dp(24), AndroidUtilities.dp(8));
            cards.addOutsideCard(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchChrome(header);
            cards.startCard();
            return;
        }
        final HeaderCell header = new HeaderCell(ctx);
        header.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        header.setText(text);
        cards.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        registerSearchChrome(header);
        cards.startCard();
    }

    /** Переключатель с подписью. Значение сразу сохраняется в prefs. */
    protected CheckRow addCheckCell(String key, String title, String subtitle, boolean def) {
        final Runnable action = () -> {
            final boolean enabled = !prefs.getBoolean(key, def);
            prefs.edit().putBoolean(key, enabled).apply();
            onBooleanPrefChanged(key, enabled);
        };

        if (NkgramM3.enabled()) {
            final NkgramM3Switch switchView = new NkgramM3Switch(ctx);
            switchView.setChecked(prefs.getBoolean(key, def), false);
            switchView.setPadding(AndroidUtilities.dp(6), 0, AndroidUtilities.dp(6), 0);
            switchView.setContentDescription(title);
            /*
             * Нажатие обрабатывает только строка. Свитч специально не кликабелен: если бы он
             * ловил тап сам, то на некоторых прошивках клик приходил и строке — настройка
             * переключалась дважды и выглядела «сломанной». Состояние нажатия для анимации
             * ползунка приходит из {@link M3Row#dispatchTouchEvent}.
             */
            switchView.setClickable(false);

            final Runnable toggle = () -> {
                action.run();
                // визуальное состояние всегда перечитываем из настроек — источник истины один
                switchView.setChecked(prefs.getBoolean(key, def), !SharedConfig.nkgram_clean_no_animations);
            };

            final M3Row row = new M3Row(ctx, 0, title, subtitle, false);
            row.addTrailingView(switchView);
            row.setPressTarget(switchView);
            row.setOnClickListener(v -> toggle.run());
            cards.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchEntry(row, title, subtitle, key);
            return new CheckRow(null, switchView);
        }

        final TextCheckCell cell = new TextCheckCell(ctx);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValueAndCheck(title, subtitle, prefs.getBoolean(key, def), subtitle != null, true);
        final Runnable toggle = () -> {
            action.run();
            cell.setChecked(prefs.getBoolean(key, def));
        };
        cell.setOnClickListener(v -> toggle.run());
        // вся строка (включая отступы обёртки) должна вести себя одинаково
        final View wrapper = addTallRow(cell, toggle);
        registerSearchEntry(wrapper, title, subtitle, key);
        return new CheckRow(cell, null);
    }

    /**
     * Обёртка строки классического режима: делает «кнопку» выше стандартной и сохраняет
     * клик по всей площади. Сама ячейка остаётся нетронутой — со своим фоном и ripple.
     */
    private View addTallRow(View cell, Runnable action) {
        final FrameLayout wrapper = new FrameLayout(ctx);
        wrapper.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        wrapper.setPadding(0, AndroidUtilities.dp(ROW_VERTICAL_PADDING_DP), 0, AndroidUtilities.dp(ROW_VERTICAL_PADDING_DP));
        wrapper.addView(cell, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        if (android.os.Build.VERSION.SDK_INT >= 21) {
            ((FrameLayout) cell).setForeground(
                    Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_ALL));
        }
        if (action != null) {
            wrapper.setOnClickListener(v -> action.run());
        }
        cards.addView(wrapper, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return wrapper;
    }

    /** Хук для настроек, которые дублируются в {@link org.telegram.messenger.SharedConfig}. */
    protected void onBooleanPrefChanged(String key, boolean value) {
    }

    /** Строка «название — значение», по нажатию вызывает {@code onClick}. */
    protected ValueRow addSettingsCell(String title, String value, Runnable onClick) {
        if (NkgramM3.enabled()) {
            final M3Row row = new M3Row(ctx, 0, title, null, onClick != null);
            row.setValue(value);
            if (onClick != null) {
                row.setOnClickListener(v -> onClick.run());
            }
            cards.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchEntry(row, title, value);
            return new ValueRow(null, row);
        }
        final TextSettingsCell cell = new TextSettingsCell(ctx);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValue(title, value, true);
        if (onClick != null) {
            cell.setOnClickListener(v -> onClick.run());
        }
        final View wrapper = addTallRow(cell, onClick);
        registerSearchEntry(wrapper, title, value);
        return new ValueRow(cell, null);
    }

    /** Строка-переход в подраздел: иконка, название и подпись. */
    protected ValueRow addNavigationCell(int iconRes, String title, String subtitle, Runnable onClick) {
        if (NkgramM3.enabled()) {
            final M3Row row = new M3Row(ctx, iconRes, title, subtitle, onClick != null);
            if (onClick != null) {
                row.setOnClickListener(v -> onClick.run());
            }
            cards.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchEntry(row, title, subtitle);
            return new ValueRow(null, row);
        }
        final TextCell cell = new TextCell(ctx);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValueAndIcon(title, null, iconRes, true);
        if (subtitle != null) {
            cell.setSubtitle(subtitle);
        }
        if (onClick != null) {
            cell.setOnClickListener(v -> onClick.run());
        }
        final View wrapper = addTallRow(cell, onClick);
        registerSearchEntry(wrapper, title, subtitle);
        return new ValueRow(null, null);
    }

    /** Строка выбора из списка: показывает текущее значение и открывает диалог. */
    protected ValueRow addChoiceCell(String title, String[] items, int checked, ChoiceListener listener) {
        if (NkgramM3.enabled()) {
            final M3Row row = new M3Row(ctx, 0, title, null, true);
            row.setValue(items[Math.max(0, Math.min(items.length - 1, checked))]);
            row.setOnClickListener(v -> showChoiceDialog(title, items, listener, row));
            cards.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchEntry(row, title);
            return new ValueRow(null, row);
        }
        final TextSettingsCell cell = new TextSettingsCell(ctx);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValue(title, items[Math.max(0, Math.min(items.length - 1, checked))], true);
        final Runnable action = () -> showChoiceDialog(title, items, listener, cell);
        cell.setOnClickListener(v -> action.run());
        final View wrapper = addTallRow(cell, action);
        registerSearchEntry(wrapper, title);
        return new ValueRow(cell, null);
    }

    protected void addInfo(String text) {
        if (NkgramM3.enabled()) {
            final TextView info = new TextView(ctx);
            info.setText(text);
            info.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            info.setTextColor(NkgramM3Colors.onSurfaceVariant());
            info.setLineSpacing(AndroidUtilities.dp(2), 1f);
            info.setPadding(AndroidUtilities.dp(28), AndroidUtilities.dp(10), AndroidUtilities.dp(28), AndroidUtilities.dp(14));
            cards.addOutsideCard(info, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchChrome(info);
            return;
        }
        final TextInfoPrivacyCell cell = new TextInfoPrivacyCell(ctx);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        cell.setText(text);
        cards.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        registerSearchChrome(cell);
    }

    /* ============================ Слайдеры ============================ */

    protected SeekBar addFloatSlider(String key, String title, float min, float max, float def, boolean percent, final View preview) {
        return addFloatSlider(key, title, min, max, def, percent, preview, null);
    }

    protected SeekBar addFloatSlider(String key, String title, float min, float max, float def, boolean percent, final View preview, final SliderListener listener) {
        final SeekBar seekBar = createSlider();
        seekBar.setMax(100);

        final float current = prefs.getFloat(key, def);
        final int initialProgress = (int) ((current - min) / (max - min) * 100);
        seekBar.setProgress(Math.max(0, Math.min(100, initialProgress)));

        final TextView valueView;
        if (NkgramM3.enabled()) {
            // своя подпись значения на каждый слайдер: общий TextView писал бы всё в последний
            valueView = new TextView(ctx);
            final LinearLayout container = createM3SliderContainer(title, seekBar, valueView);
            cards.addView(container, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchEntry(container, title);
        } else {
            final FrameLayout container = new FrameLayout(ctx);
            container.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            cards.addView(container, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchEntry(container, title);

            final TextView label = new TextView(ctx);
            label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            label.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            label.setText(title);
            container.addView(label, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.TOP, 18, 12, 0, 0));

            valueView = new TextView(ctx);
            valueView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            valueView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
            container.addView(valueView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.RIGHT | Gravity.TOP, 0, 14, 18, 0));

            container.addView(seekBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.TOP, 18, 40, 18, 0));
        }

        valueView.setText(formatSliderValue(min + (max - min) * initialProgress / 100f, percent));
        seekBar.setOnSeekBarChangeListener(new SimpleSliderListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                final float v = min + (max - min) * progress / 100f;
                valueView.setText(formatSliderValue(v, percent));
                if (fromUser) {
                    prefs.edit().putFloat(key, v).apply();
                    if (preview != null) {
                        preview.invalidate();
                    }
                    if (listener != null) {
                        listener.onValueChanged(v);
                    }
                }
            }
        });
        return seekBar;
    }

    /** Целочисленный слайдер (например, радиус пузырей). */
    protected SeekBar addIntSlider(String title, int current, int max, final SliderListener listener) {
        return addIntSlider(title, current, 0, max, listener);
    }

    /** Целочисленный слайдер с произвольным диапазоном; возвращает SeekBar, чтобы синхронизировать значение. */
    protected SeekBar addIntSlider(String title, int current, int min, int max, final SliderListener listener) {
        final SeekBar seekBar = createSlider();
        seekBar.setMax(Math.max(1, max - min));
        seekBar.setProgress(Math.max(0, Math.min(max - min, current - min)));

        final TextView valueView;
        if (NkgramM3.enabled()) {
            valueView = new TextView(ctx);
            final LinearLayout container = createM3SliderContainer(title, seekBar, valueView);
            cards.addView(container, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchEntry(container, title);
        } else {
            final FrameLayout container = new FrameLayout(ctx);
            container.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
            cards.addView(container, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchEntry(container, title);

            final TextView label = new TextView(ctx);
            label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            label.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            label.setText(title);
            container.addView(label, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.TOP, 18, 12, 0, 0));

            valueView = new TextView(ctx);
            valueView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            valueView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2));
            container.addView(valueView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.RIGHT | Gravity.TOP, 0, 14, 18, 0));

            container.addView(seekBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.TOP, 18, 40, 18, 0));
        }

        valueView.setText(String.valueOf(Math.max(min, Math.min(max, current))));
        seekBar.setOnSeekBarChangeListener(new SimpleSliderListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                final int result = min + progress;
                valueView.setText(String.valueOf(result));
                if (fromUser && listener != null) {
                    listener.onValueChanged(result);
                }
            }
        });
        return seekBar;
    }

    /** Базовый слайдер: M3-виджет в пресете Material 3, системный — в классике. */
    private SeekBar createSlider() {
        final boolean glass = SharedConfig.nkgramGlassEnabled()
                || org.telegram.messenger.MessagesController.getGlobalMainSettings().getBoolean("nkgram_liquid_glass_everywhere", false);
        if (NkgramM3.enabled() || glass) {
            final NkgramM3Slider slider = new NkgramM3Slider(ctx);
            slider.setPadding(AndroidUtilities.dp(4), 0, AndroidUtilities.dp(4), 0);
            return slider;
        }
        return new SeekBar(ctx);
    }

    /** Строка M3-слайдера: подпись, текущее значение и сам слайдер. */
    private LinearLayout createM3SliderContainer(String title, SeekBar seekBar, TextView valueView) {
        final LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(14), AndroidUtilities.dp(20), AndroidUtilities.dp(10));

        final TextView label = new TextView(ctx);
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        label.setTextColor(NkgramM3Colors.onSurface());
        label.setText(title);

        final LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(label, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));

        // valueView создаётся вызывающим кодом: у каждого слайдера своя подпись значения
        valueView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        valueView.setTextColor(NkgramM3Colors.onPrimaryContainer());
        // значение — тональный чип: в M3 Expressive это отдельный элемент, а не серый текст
        valueView.setBackground(NkgramM3.pill(NkgramM3Colors.primaryContainer()));
        valueView.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(4), AndroidUtilities.dp(12), AndroidUtilities.dp(4));
        header.addView(valueView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        container.addView(header, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        container.addView(seekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 0));
        return container;
    }

    /** Пустой слушатель: реализуем только нужный колбэк. */
    private abstract static class SimpleSliderListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }

    protected static String formatSliderValue(float value, boolean percent) {
        return percent
                ? Math.round(value * 100f) + "%"
                : String.format(java.util.Locale.US, "%.1f", value);
    }

    /* ============================ Цвета ============================ */

    protected static final String[] COLOR_NAMES = {
            "Белый", "Чёрный", "Красный", "Оранжевый", "Жёлтый", "Зелёный",
            "Бирюзовый", "Синий", "Фиолетовый", "Розовый", "Серый", "По умолчанию"
    };
    protected static final String[] COLOR_HEXES = {
            "#FFFFFF", "#000000", "#E53935", "#FB8C00", "#FDD835", "#43A047",
            "#00ACC1", "#1E88E5", "#8E24AA", "#D81B60", "#9E9E9E", ""
    };

    protected static String colorLabel(String hex) {
        return hex == null || hex.isEmpty() ? "По умолчанию" : hex;
    }

    /** Индекс значения в массиве вариантов (0, если не найдено). */
    protected static int indexOfString(String[] items, String value) {
        if (items == null || value == null) {
            return 0;
        }
        for (int i = 0; i < items.length; i++) {
            if (items[i].equals(value)) {
                return i;
            }
        }
        return 0;
    }

    /** Строка выбора HEX-цвета из готовой палитры. */
    protected ValueRow addColorCell(String key, String title, String def) {
        if (NkgramM3.enabled()) {
            final M3Row row = new M3Row(ctx, 0, title, null, true);
            row.setValue(colorLabel(prefs.getString(key, def)));
            row.setOnClickListener(v -> {
                if (getParentActivity() == null) {
                    return;
                }
                final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
                builder.setTitle(title);
                builder.setItems(COLOR_NAMES, (dialog, which) -> {
                    prefs.edit().putString(key, COLOR_HEXES[which]).apply();
                    row.setValue(COLOR_NAMES[which]);
                });
                builder.setNegativeButton("Отмена", null);
                showDialog(builder.create());
            });
            cards.addView(row, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
            registerSearchEntry(row, title);
            return new ValueRow(null, row);
        }

        final TextSettingsCell cell = new TextSettingsCell(ctx);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndValue(title, colorLabel(prefs.getString(key, def)), true);
        final Runnable action = () -> {
            if (getParentActivity() == null) {
                return;
            }
            final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
            builder.setTitle(title);
            builder.setItems(COLOR_NAMES, (dialog, which) -> {
                prefs.edit().putString(key, COLOR_HEXES[which]).apply();
                cell.setTextAndValue(title, COLOR_NAMES[which], true);
            });
            builder.setNegativeButton("Отмена", null);
            showDialog(builder.create());
        };
        cell.setOnClickListener(v -> action.run());
        final View wrapper = addTallRow(cell, action);
        registerSearchEntry(wrapper, title);
        return new ValueRow(cell, null);
    }

    /* ============================ Диалоги ============================ */

    protected void showChoiceDialog(String title, String[] items, final ChoiceListener listener, final TextSettingsCell cell) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(title);
        builder.setItems(items, (dialog, which) -> {
            if (cell != null) {
                cell.setTextAndValue(title, items[which], true);
            }
            if (listener != null) {
                listener.onItemSelected(which);
            }
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    /** То же для M3-строки: выбранное значение остаётся в её правой части. */
    protected void showChoiceDialog(String title, String[] items, final ChoiceListener listener, final M3Row row) {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(title);
        builder.setItems(items, (dialog, which) -> {
            if (row != null) {
                row.setValue(items[which]);
            }
            if (listener != null) {
                listener.onItemSelected(which);
            }
        });
        builder.setNegativeButton("Отмена", null);
        showDialog(builder.create());
    }

    /* ============================ M3-строка ============================ */

    /**
     * Универсальная строка Material 3: тональная иконка слева, название и подпись,
     * значение и/или шеврон справа. Ripple ограничен скруглением.
     */
    protected static class M3Row extends LinearLayout {

        private final TextView titleView;
        private final TextView valueView;
        private final LinearLayout trailing;
        /** Свитч, который «дышит» при нажатии на строку. */
        private NkgramM3Switch pressTarget;

        M3Row(Context context, int iconRes, CharSequence title, CharSequence subtitle, boolean withChevron) {
            super(context);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(AndroidUtilities.dp(NkgramM3.ROW_HEIGHT_DP));
            setPadding(AndroidUtilities.dp(20), AndroidUtilities.dp(12), AndroidUtilities.dp(16), AndroidUtilities.dp(12));
            setBaselineAligned(false);

            if (iconRes != 0) {
                final FrameLayout iconContainer = new FrameLayout(context);
                iconContainer.setBackground(NkgramM3.circle(NkgramM3Colors.primaryContainer()));
                final ImageView icon = new ImageView(context);
                icon.setImageResource(iconRes);
                icon.setColorFilter(new PorterDuffColorFilter(NkgramM3Colors.onPrimaryContainer(), PorterDuff.Mode.SRC_IN));
                iconContainer.addView(icon, LayoutHelper.createFrame(NkgramM3.ICON_SIZE_DP, NkgramM3.ICON_SIZE_DP, Gravity.CENTER));
                addView(iconContainer, LayoutHelper.createLinear(NkgramM3.ICON_CONTAINER_DP, NkgramM3.ICON_CONTAINER_DP,
                        Gravity.CENTER_VERTICAL, 0, 0, 16, 0));
            }

            final LinearLayout textColumn = new LinearLayout(context);
            textColumn.setOrientation(VERTICAL);
            textColumn.setGravity(Gravity.CENTER_VERTICAL);
            addView(textColumn, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, Gravity.CENTER_VERTICAL));

            titleView = new TextView(context);
            titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            titleView.setTextColor(NkgramM3Colors.onSurface());
            titleView.setText(title);
            textColumn.addView(titleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

            final TextView subtitleView = new TextView(context);
            subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            subtitleView.setTextColor(NkgramM3Colors.onSurfaceVariant());
            subtitleView.setText(subtitle == null ? "" : subtitle);
            subtitleView.setVisibility(subtitle == null ? GONE : VISIBLE);
            subtitleView.setLineSpacing(AndroidUtilities.dp(1), 1f);
            textColumn.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 2, 0, 0));

            trailing = new LinearLayout(context);
            trailing.setOrientation(HORIZONTAL);
            trailing.setGravity(Gravity.CENTER_VERTICAL);
            addView(trailing, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));

            valueView = new TextView(context);
            valueView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            valueView.setTextColor(NkgramM3Colors.onSurfaceVariant());
            valueView.setVisibility(GONE);
            /*
             * Значение — вспомогательный текст справа, а не второй заголовок. Без ограничения
             * ширины длинное значение (например, описание стиля) отжимало колонку с названием
             * до нуля, и название переносилось по одной букве на строку.
             */
            valueView.setSingleLine(true);
            valueView.setEllipsize(TextUtils.TruncateAt.END);
            valueView.setGravity(Gravity.END);
            valueView.setMaxWidth(AndroidUtilities.dp(190));
            trailing.addView(valueView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_VERTICAL));

            if (withChevron) {
                final ImageView arrow = new ImageView(context);
                final Drawable chevron = context.getResources().getDrawable(R.drawable.nk_m3_chevron, context.getTheme());
                if (chevron != null) {
                    chevron.mutate().setColorFilter(new PorterDuffColorFilter(NkgramM3Colors.onSurfaceVariant(), PorterDuff.Mode.SRC_IN));
                    arrow.setImageDrawable(chevron);
                }
                if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) {
                    arrow.setScaleX(-1f);
                }
                trailing.addView(arrow, LayoutHelper.createLinear(20, 20, Gravity.CENTER_VERTICAL, 8, 0, 0, 0));
            }

            NkgramM3.applyRipple(this, 18);
        }

        void setTitle(CharSequence title) {
            titleView.setText(title);
        }

        void setValue(CharSequence value) {
            valueView.setText(value);
            valueView.setVisibility(value == null || value.length() == 0 ? GONE : VISIBLE);
        }

        void addTrailingView(View view) {
            trailing.addView(view, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                    Gravity.CENTER_VERTICAL, 8, 0, 0, 0));
        }

        /** Связывает строку со свитчем: состояние нажатия нужно только для анимации. */
        void setPressTarget(NkgramM3Switch view) {
            pressTarget = view;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            if (pressTarget != null) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        pressTarget.setPressedState(true);
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        pressTarget.setPressedState(false);
                        break;
                    default:
                        break;
                }
            }
            return super.dispatchTouchEvent(ev);
        }
    }

    /* ============================ Карточки ============================ */

    /**
     * Контейнер, раскладывающий строки по карточкам. В пресете Material 3 карточки —
     * крупные (28 dp) тональные контейнеры с экспрессивной анимацией появления; вне
     * пресета всё как раньше.
     */
    protected static class CardHostLayout extends LinearLayout {

        private final boolean m3 = NkgramM3.enabled();
        private final ArrayList<LinearLayout> allCards = new ArrayList<>();
        private LinearLayout card;
        private int cardIndex;

        public CardHostLayout(Context context) {
            super(context);
            setOrientation(VERTICAL);
        }

        /** Все карточки — нужны поиску, чтобы прятать полностью пустые. */
        public List<LinearLayout> getAllCards() {
            return allCards;
        }

        public void startCard() {
            card = new LinearLayout(getContext());
            card.setOrientation(VERTICAL);
            card.setClipToOutline(true);

            if (m3) {
                card.setBackground(NkgramM3.shape(NkgramM3Colors.surfaceContainer(), NkgramM3.RADIUS_XL_DP));
                card.setElevation(0f);
            } else {
                final GradientDrawable bg = new GradientDrawable();
                bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
                bg.setCornerRadius(AndroidUtilities.dp(18));
                card.setBackground(bg);
                card.setElevation(AndroidUtilities.dp(1));
            }

            final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT);
            if (m3) {
                final int m = AndroidUtilities.dp(12);
                lp.setMargins(m, AndroidUtilities.dp(2), m, AndroidUtilities.dp(6));
            } else {
                final int m = AndroidUtilities.dp(10);
                lp.setMargins(m, AndroidUtilities.dp(2), m, AndroidUtilities.dp(10));
            }
            super.addView(card, lp);
            allCards.add(card);

            if (!SharedConfig.nkgram_clean_no_animations) {
                card.setAlpha(0f);
                card.setTranslationY(AndroidUtilities.dp(m3 ? 18 : 14));
                card.animate().alpha(1f).translationY(0f)
                        .setDuration(m3 ? NkgramM3.DURATION_MEDIUM1 : 240)
                        .setStartDelay(cardIndex * (m3 ? 60L : 40L))
                        .setInterpolator(m3 ? NkgramM3.emphasized() : new android.view.animation.DecelerateInterpolator())
                        .start();
            }
            cardIndex++;
        }

        /** Заголовок раздела или сноска: вне карточки, по всей ширине страницы. */
        public void addOutsideCard(View child, ViewGroup.LayoutParams params) {
            super.addView(child, params);
        }

        @Override
        public void addView(View child, ViewGroup.LayoutParams params) {
            if (card != null && !(child instanceof HeaderCell) && !(child instanceof TextInfoPrivacyCell)) {
                if (!m3 && (child instanceof TextCheckCell || child instanceof TextSettingsCell || child instanceof TextCell)) {
                    if (Build.VERSION.SDK_INT >= 21) {
                        ((FrameLayout) child).setForeground(
                                Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_ALL));
                    }
                }
                card.addView(child, new LinearLayout.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
                return;
            }
            super.addView(child, params);
        }
    }
}
