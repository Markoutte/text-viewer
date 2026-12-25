# Компоненты ESPm (`com.markoutte.textviewer`)

Документ описывает кастомные UI-компоненты и ключевые платформенные модули приложения так, чтобы их можно было воспроизвести в новой сессии без чтения всего исходного кода.

## Общие соглашения

- Пакет: `com.markoutte.textviewer`.
- Минимальная версия: Android API 30 (`minSdk 30`, Android 11), target/compile — 34.
- Только Android framework, без сторонних UI-библиотек (кроме bundled native-библиотек OCR/Whisper/Qwen и ONNX Runtime).
- Размеры задаются в `dp`, шрифты — в `sp`; основной шрифт приложения — sans-serif / `sans-serif-medium`, для редакторов и кода — monospace.
- Основные цвета берутся из `R.color`:
  - `accent` — акцент, ссылки, активные элементы и прогресс;
  - `text_primary`, `text_secondary`, `text_tertiary`;
  - `background`, `surface`, `code_bg`, `divider`, `danger`, `warning`.
- Тёмная тема определяется через `ThemeUtil.isNight(context)`; компоненты, рисуемые вручную, берут цвета из ресурсов или явно учитывают тему.
- Все кастомные `View` используют `Paint.ANTI_ALIAS_FLAG`, поддерживают `invalidate()` при изменении состояния и не держат тяжёлых объектов в `onDraw`.
- Для анимаций используются `ValueAnimator`, `DecelerateInterpolator`/`LinearInterpolator`, `ViewPropertyAnimator` и `TransitionManager` (API 19+).
- Строки локализуются в `values/strings.xml`, `values-ru/strings.xml`, `values-zh/strings.xml`; количество ключей во всех трёх файлах должно совпадать.
- Для событий отладки используется `AppLog.log(tag, message)` (журнал событий в приватном `files/logs/events.log`).

---

## Русские пользовательские названия и соответствия

В переписке и задачах пользователь использует бытовые русские названия элементов. Ниже — расшифровка этих названий, чтобы в новой сессии не путать элементы интерфейса.

| Русское название пользователя | Что это в коде | Поведение / детали |
|---|---|---|
| «переключатель страниц», «компонент для листания страниц», «ползунок страниц» | `IconStepSliderView` в `activity_viewer.xml` (`viewer_page_slider`), режим `isPageControlKind()` | Показывает текущую страницу/общее число страниц, листает PDF/COMIC/EPUB; для EPUB считает страницы от `0.75` высоты экрана и анимирует прокрутку |
| «круг» (в переключателе страниц) | Круглая ручка `IconStepSliderView` (`buttonSize`, `thumbOffset`) | Перетаскивается внутри полосы; в режиме прогресса оттягивается от центра и раскрывает полосу прогресса |
| «полоса», «маленькая полоса», «полоса прогресса», «вертикальная полоса прогресса» | Линия `IconStepSliderView` (`lineHeight`, `drawTwoToneHorizontalLine/VerticalLine`, `drawActionProgress*`) | В обычном режиме короткая полоса с синими/серыми половинами; в режиме прогресса растягивается почти на весь экран; в ландшафте вертикальная и учитывает высоту видимой шапки |
| «капсула», «N/K», «счётчик страниц» | `drawProgressCapsule` / `drawProgressCapsuleVertical` в `IconStepSliderView` | Всплывающая скруглённая подпись `текущая/всего` при перетаскивании прогресса; в портрете над полосой, в ландшафте слева от маркера |
| «оглавление», «содержание» | `showMarkdownHeadings()` → `showHeadingsTreeDialog()` | Диалог дерева глав; текущая глава выделяется акцентом и подложкой, путь к ней раскрывается, список прокручивается к текущему пункту; для PDF/EPUB действие доступно с иконки на переключателе страниц |
| «всплывающая носка», «всплывающая карточка сноски» | `showPopup()` в `preview_comments.js` (`.app-comment-popup`) и `showCommentDetails()` в `ViewerActivity` | Раньше показывалась при нажатии на круг сноски; теперь по нажатию на круг открывается редактор. Popup остаётся только для перехода к сноске из списков/уведомлений |
| «круг сноски», «кружок», «метка сноски» | `.app-comment-flag` / `.app-comment-flag-overlay` в WebView; круглая метка в `WhitespaceLayout` (`commentFlagPaint`, `CommentHit`) | Маленький круг рядом с выделенным текстом; нажатие открывает редактирование комментария |
| «сноска», «комментарий» | `DocumentComment`, `CommentStore`, `CommentDatabase` | Запись с цитатой, текстом, аудио, историей и якорями; создаётся из выделения текста действием «Сноска» или долгим нажатием на изображение/страницу |
| «выделение» (текста) | ActionMode пользовательского `TextView`/`ObservableWebView`; `requestPreviewComment`, `addCommentFromSelection` | Выделение текста само по себе не открывает редактор; после выбора «Сноска» создаётся подсветка/маркер без открытия диалога. Слово «выделение» также может означать подсветку существующей сноски (`.app-comment-highlight` / волнистое подчёркивание в `WhitespaceLayout`) |
| «редактор комментария», «редактирование комментария», «всплывающий диалог» | `showCommentEditorDialog()` в `ViewerActivity` + `SwipeDownDismissLayout` | Всплывающий диалог с отступами `16dp` от краёв, скруглённой карточкой, полем ввода, диктофоном и списком аудио; закрывается свайпом вниз; поле занимает максимум доступной высоты; placeholder `Комментарий к "<текст>"` |
| «диктофон», «иконка диктофона», «микрофон» | `recordButton` (`ic_mic`) в `showCommentEditorDialog` | Кнопка записи в редакторе комментария/заметки; сверху и снизу от блока диктофона одинаковые отступы `18dp`; запись создаёт `AudioNoteView` |
| «журнал», «лог», «события» | `AppLog` (`files/logs/events.log`) | Включается/очищается/копируется через диалог журнала; используется для отладки, в т.ч. `EPUB:`, `COMMENTS:`, `JS/...`, `RSS:` |
| «шапка», «тулбар», «верхняя панель» | `viewer_header` + `headerOverlay` в `ViewerActivity` | Может скрываться при прокрутке; при восстановлении позиции временно подавляется; высота видимой шапки влияет на вертикальную полосу прогресса EPUB |
| «пилюля», «нижняя пилюля» | Нижние скруглённые панели `LinearLayout` с фоном `bubble_background` (`rss_feed_pill`, `recent_action_pill`, `action_pill`, `comments_action_pill` и др.) | В RSS-подписке содержит переключатели режимов и кнопку «Пометить прочитанным»; в режиме выделения кнопки режимов скрываются, остаётся только «Пометить прочитанным»; размер меняется плавно через `TransitionManager`/`ChangeBounds`; тень не должна обрезаться (`padding` у host) |
| «карточка записи», «запись» (RSS) | `addEntryCard()` в `RssFeedActivity`: `rowContainer` (`FrameLayout`) + `card` (`LinearLayout`) + `contentColumn` | Карточка записи подписки; при выделении ширина карточки не меняется, карточка целиком сдвигается вправо через `translationX`, чекбокс выезжает слева поверх карточки; контент карточки не пересоздаётся при выходе из выделения |
| «чекбокс», «галочка», «отметка» | `CheckBox` в карточках записей RSS; `rss_feed_select_all` в шапке; чекбоксы TODO в `note_editor.js`/`PreviewHtml` | В RSS: отметка одной записи и кнопка «Выбрать все»; в заметках: TODO-пункты, чекбокс выровнен с первой строкой текста; в редакторе заметок Enter на пустом TODO завершает список |
| «кнопка выделения», «выделить всё», «выбрать всё» | `rss_feed_select_all` (`CheckBox`) в `RssFeedActivity`; `selectButton` удалён | Появляется слева от названия подписки в режиме выделения, заменяя кнопку «Назад»; отмечает/снимает все записи |
| «пометить прочитанным», «отметить всё прочитанным» | `rss_feed_mark_read` в нижней пилюле RSS | Видна в режиме выделения; активна при выбранных записях; вызывает `RssStore.markEntryRead` |
| «режимы»: «избранные», «непрочитанные», «прочитанные», «поиск» | `rss_mode_favorites`, `rss_mode_new`, `rss_mode_read`, `rss_mode_search` в `rss_feed_mode_group` | Переключают страницы `HomePager` в `RssFeedActivity`; в обычном режиме видны в пилюле, в режиме выделения скрываются |
| «обновление подписки», «обновить» | `RssFetcher.refreshAll/refreshFeed`, `PullRefreshScrollView`, `RssFeedActivity.refreshFeed`, `MainActivity.startRssRefresh` | Загружает RSS/Atom, добавляет новые записи; после завершения обновления запускает обновление описаний только для подписок с новыми записями |
| «обновление содержимого», «описание подписки», «Summarizing content…» | `RssSummarizer.summarizeFeed` / `summarizeAll` / `beginSession` / `commitSession` | Генерация краткого описания подписки (шаблон или Qwen); запускается после refresh и только если `added > 0`; индикатор «Описываем содержание» показывается только для обновляемых подписок |
| «волна», «волнистая линия» | `WaveLineView` (разделитель раскрытой папки/закреплённых файлов) и `RecordingWaveView` (анимация записи) / waveform в `AudioNoteView` | `WaveLineView` — декоративная синусоидальная линия; `RecordingWaveView` — бегущая волна при записи; waveform в аудиокарточках — столбики |
| «точки», «точки страниц» | `PageDotsView` | Индикатор количества страниц в `HomePager` |
| «главный экран», «экраны», «вкладки» | `MainActivity` + `HomePager`: Недавние, Заметки, RSS, Сноски, О приложении | Активный экран сохраняется в `SharedPreferences("home_screen")` и переживает перезапуск/выгрузку процесса |
| «папки», «дерево заметок», «раскрытые папки» | `NotesActivity` (`expandedFolders`, `selectedFolder`), `NoteStore`, `DepthBulletsView` | Раскрытые папки и выбранная папка сохраняются в `SharedPreferences("notes_tree_state")`; состояние переживает перезапуск |
| «заметка», «редактор заметок», «TODO», «чекбокс TODO» | `NoteEditorActivity`, `note_editor.js`, `PreviewHtml.noteEditor`, `PreviewHtml`/`preview.css` | Markdown-редактор с форматированием, списками, таблицами, аудио, фото, канвасом; TODO-пункты с чекбоксом 16×16, выровненным с первой строкой текста |
| «холст», «рисование», «заметка-холст» | `InfiniteCanvasView` + `CanvasActivity` | Бесконечная панорамируемая поверхность с пером, карандашом, маркером, ластиком, фигурами, векторными кривыми и текстом; SVG-экспорт/импорт и автосохранение |
| «палитра», «выбор цвета» | `ColorPaletteView` / палитра в `CanvasActivity` | В `ColorPaletteView` — сетка 4×4 фиксированных цветов; в канвасе — диалог выбора цвета |
| «барабан», «дата/время» | `DrumDateTimePicker` | Пятиколоночный барабан `YYYY.MM.DD HH:MM` с drag/флинг/снапом |
| «аудиозаметка», «голосовая заметка», «карточка аудио» | `NoteAudioView` (список заметок) и `AudioNoteView` (комментарий) | Play/pause, seek по волне, расшифровка, long press/свайп-удаление в зависимости от контекста |
| «свайп вниз», «смахнуть», «закрыть свайпом» | `SwipeDownDismissLayout` (редактор комментария) / `PullRefresh*` (обновление) | В редакторе комментария карточка уезжает вниз за границу экрана или возвращается; в refresh — индикатор раскрывается/отменяется свайпом вверх |
| «потянуть вниз для обновления» | `PullRefreshScrollView` и `PullRefreshContainer` | Ручной pull-to-refresh для RSS и списков |
| «ссылка», «переход по ссылке» | `PreviewLinksBridge`, `BrowserActivity`, `handleWebViewNavigation` | Внешние ссылки открываются через браузер/подтверждение |
| «настройки шрифта», «отступы», «межстрочный интервал» | `ViewerActivity` (`fontSize`, `fontFamily`, `lineSpacingPercent`, `pageMarginDp`, `applyWebFontSettings`) | Применяются к текстовым файлам и WebView-документам; для EPUB пересчитывают количество страниц |
| «закрепление», «запиненные файлы», «недавние» | `RecentFiles` (`pinned`, сортировка) + `MainActivity.refreshRecentFiles` | Закреплённые элементы сверху и отделены волнистой линией; меню по долгому нажатию |
| «PDF-страницы», «COMIC/CBZ-страницы» | `PdfPreview`, `CbzParser`, `PreviewHtml.comic/pdf`, `pageTotalPages/pageCurrentPage` в `ViewerActivity` | PDF: страницы из документа и оглавление; CBZ: только постраничный просмотр без панелей |
| «OCR», «распознавание текста» | `PaddleOcr`, `PaddleOcr.Bridge` в `PreviewHtml`/`preview_comments.js` | Локальное распознавание изображений/CBZ, выбор языка Auto/RU/EN/ZH, выделяемый текстовый слой и комментарии к OCR-тексту |
| «Whisper», «расшифровка голоса» | `LocalWhisper`, `WhisperBridge`, `WhisperModels`, `WhisperDownloadService` | Локальная расшифровка аудиозаметок/комментариев с bundled Whisper tiny |
| «Qwen», «умное описание RSS» | `QwenBridge`, `QwenModel`, `RssSummarizer` | Локальная модель для кратких описаний подписок, если установлена |
| «Локальный перевод», «HY-MT3» | `TranslationBridge`, `HyMtModel`, `LocalTranslation` | Локальный перевод выделенного текста через HY-MT3-1.8B GGUF; диалог «Оригинал / Перевод», замена только в редакторе; загрузка модели в «О программе → Модели» |

---

# 1. `IconStepSliderView`

**Файл:** `app/src/main/java/com/markoutte/textviewer/IconStepSliderView.java`  
**Наследник:** `View`  
**Назначение:** компактный шаговый слайдер с круглой ручкой; используется для размера шрифта, отступов и как переключатель страниц PDF/COMIC/EPUB.

## Геометрия

- Горизонтальная и вертикальная ориентации (`setVertical(boolean)`).
- Размер кнопки:
  - горизонтальная: `min(w - strokeInset, h * 2 / 3)`;
  - вертикальная: `min(w - strokeInset, h * 2 / 3)`;
  - `strokeInset = strokeWidth + 1dp`.
- Длина линии: `max(2dp, buttonSize / 4)`.
- Максимальный ход ручки: `min(max(0, buttonSize / 4), availableTravel)`.
- Кнопка: круг `surface` с обводкой `accent` `1.5dp`; внутри текст `label` (например число страницы или `Aa`), масштабируемый под ширину кнопки, либо иконка `18dp`.
- Линия: `accent` для доступной стороны, серый (`lineDisabledPaint`) для недоступной. Две половины рисуются раздельно внутри общего скруглённого clip-path, чтобы серый не накладывался на синий.

## Состояния и жесты

- `minValue`, `maxValue`, `step`, `value`; методы `setRange`, `setValue`, `getValue`.
- Слушатели:
  - `OnValueChangeListener.onValueChanged(int)`;
  - `OnDragStateListener.onDragStateChanged(boolean)`;
  - `OnVerticalActionListener.onVerticalAction()`.
- Обычный режим:
  - перетаскивание ручки меняет значение по `step` при достижении порога `DIRECTION_THRESHOLD = 0.35`;
  - при достижении края полосы ручка дальше не уходит;
  - удержание у края запускает повтор шагов: `HOLD_DELAY_MS = 250`, `REPEAT_INTERVAL_MS = 250`;
  - при включённом `acceleratingRepeat` после 5 шагов интервал уменьшается на 30 мс до минимума `20 мс`;
  - для экземпляров с вертикальным действием (`verticalActionEnabled`) скорость повтора в обычном режиме зависит от удаления пальца от центра: от 420 мс у края до ~60 мс на дистанции `0.75 * buttonSize`;
  - если сторона недоступна (`value == minValue/maxValue`), движение в неё блокируется, а ручка плавно возвращается в центр (`animateThumbToCenter`).
- Действие по вертикали / оглавление:
  - при включённом `verticalActionGestureEnabled` жест в направлении действия активирует иконку действия (`setVerticalActionIcon`), которое срабатывает при достижении порога одного диаметра кнопки (`contentsThreshold = max(10dp, buttonSize)`);
  - при возврате ближе порога действие отменяется;
  - порог удержания/отмены — один диаметр кнопки.
- Режим прогресса (используется в переключателе страниц):
  - ручка «оттягивается» от центра, полоса морфится в полноэкранную шкалу прогресса;
  - в портрете прогресс раскрывается отклонением вниз; сверху/снизу остаются отступы `18dp`; ручка может опуститься максимум на один радиус с отступом `6dp` от края;
  - в ландшафте прогресс раскрывается отклонением вправо, полоса становится вертикальной на всю доступную высоту за вычетом видимой шапки (`setProgressVerticalTopInset(px)`) и отступов `18dp`;
  - при прогресс-режиме работают повторные шаги со скоростью, зависящей от отклонения; в портрете листание горизонтальным отклонением, в ландшафте — вертикальным;
  - во время прогресса рисуется капсула `value/maxValue`:
    - горизонтально — над полосой по центру текущей позиции;
    - вертикально — слева от маркера;
    - радиус капсулы `24dp`, горизонтальный padding `9dp`, текст `12sp`, белый.
  - при `progressFlipLocked` центральная иконка заменяется на `drawLeftRightIcon` (портрет) или `drawUpDownIcon` (ландшафт).

## Публичный API

```java
setRange(int min, int max, int step)
getValue() / setValue(int value)
setOnValueChangeListener(...)
setOnDragStateListener(...)
setVerticalActionIcon(int resId, OnVerticalActionListener listener)
setVerticalActionGestureEnabled(boolean)
clearVerticalActionIcon()
setTextLabel(String label)
setAcceleratingRepeat(boolean)
setProgressVerticalTopInset(int pixels)
setVertical(boolean) / isVertical()
isDragging()
setIconResource(int resId)
```

## Интеграция

- В `ViewerActivity` переключатель страниц получает `setAcceleratingRepeat(true)`, `setVerticalActionGestureEnabled(true)`.
- Для PDF/EPUB через `setVerticalActionIcon(R.drawable.ic_chapters, ...)` открывается оглавление.
- Для PDF/COMIC/EPUB значение слайдера — номер страницы; `ViewerActivity` преобразует его в `jumpToPage(page)`.
- Для EPUB количество страниц вычисляется из `contentScrollRange / contentScrollExtent` с шагом `0.75 * viewport`, а перелистывание анимируется через `ValueAnimator` по `scrollTo`.
- Для шрифтов/отступов используется горизонтальный компактный вариант с текстовой меткой (`Aa`, число и т.п.).

---

# 2. `ProcessingProgressView`

**Файл:** `.../ProcessingProgressView.java`  
**Наследник:** `View`  
**Назначение:** плавающий индикатор загрузки/обработки, который по нажатию разворачивается в полноэкранную панель со списком задач.

## Визуал

- Свёрнутое состояние: круглая/скруглённая плашка `52dp` в правом нижнем углу, отступы `16dp` справа и снизу.
- Развёрнутое состояние: полноэкранный прямоугольник со скруглением, уменьшающимся до 0 по мере `expansion`.
- Фон: серый из `text_secondary`, в свёрнутом виде `alpha=238`, в развёрнутом — затемнённый на 38%.
- Кольцо-спиннер: радиус `12.5dp`, трек `3dp` белый с alpha 70, дуга белая `3dp` с вращением по времени (период 1150 мс).
- Заголовок: `21sp`, `sans-serif-medium`, белый; подзаголовок/причина: `15sp`; задачи: `16sp` со значением прогресса жирным.
- Текст задач формируется как `•  <label> (<current>/<total>)`, для `total == 100` в процентах, для `total == 1` — `✓`/`×`.
- Контент появляется с alpha-переходом при `expansion > 0.30`.

## API

```java
public static final class Task(String label, int current, int total)
setTasks(List<Task> tasks)
showIndicator()
hideIndicator()
performClick() // переключает развёрнуто/свёрнуто
```

- Анимация разворачивания `320ms`, сворачивания `240ms`, `DecelerateInterpolator`.
- `showIndicator()` показывает виджет в свёрнутом состоянии; `hideIndicator()` скрывает (`GONE`).
- Touch обрабатывается только внутри текущих границ; клик вызывает `performClick()`.

## Интеграция

- `ViewerActivity` показывает задачи чтения, парсинга PDF, извлечения текста/оглавления, кэширования, OCR и т.п.
- `setTasks` вызывается при обновлении прогресса; в конце `hideIndicator()`.

---

# 3. `SwipeDownDismissLayout`

**Файл:** `.../SwipeDownDismissLayout.java`  
**Наследник:** `LinearLayout`  
**Назначение:** корневой контейнер всплывающего/полноэкранного редактора, закрываемый свайпом вниз.

## Поведение

- `touchSlop` из `ViewConfiguration`.
- Минимальный порог закрытия: `48dp`, либо `12%` высоты контейнера (что больше).
- На `ACTION_DOWN` запоминает `rawX/rawY`; разрешает drag только если под пальцем нет прокручиваемого вверх child (`canScrollVertically(-1)` или `scrollY > 0`).
- При движении вниз больше `touchSlop` и больше по вертикали, чем по горизонтали, начинает drag: `translationY = dy - touchSlop`.
- На `ACTION_UP/CANCEL`:
  - если порог достигнут и это `ACTION_UP`, анимирует уход вниз на расстояние не меньше высоты root-view (или экрана) за `170ms` и вызывает `OnDismissListener.onDismissRequested()`;
  - иначе возвращает `translationY = 0` за `150ms`.
- Используется в `showCommentEditorDialog`: контейнер находится в полноэкранном прозрачном `FrameLayout` с отступами карточки от краёв; свайп уводит карточку полностью вниз.

## API

```java
void setOnDismissListener(OnDismissListener listener)
```

---

# 4. `PullRefreshContainer`

**Файл:** `.../PullRefreshContainer.java`  
**Наследник:** `FrameLayout`  
**Назначение:** контейнер с pull-to-refresh индикатором для произвольного содержимого.

## Геометрия/визуал

- `triggerDistance = 72dp`, `maxPullDistance = 140dp`, `cancelThreshold = 56dp`, `indicatorRadius = 20dp`.
- Кружок: `surface` c обводкой `divider` толщиной `max(1dp, density)`; внутри иконка `ic_reload`, tint `accent`.
- Индикатор рисуется в `dispatchDraw`, центрируется по ширине; содержимое сдвигается вниз на `pullDistance * 0.55`.
- После достижения порога включается вращение иконки; при обновлении индикатор можно «смахнуть» вверх для отмены (`cancelThreshold`).

## API

```java
setOnRefreshListener(OnRefreshListener)
setOnRefreshCancelListener(OnRefreshCancelListener)
setPullEnabled(boolean)
setRefreshing(boolean)
```

- Интерцепт только при `!refreshing`, `pullEnabled`, одном пальце, отсутствии возможности прокрутки детей вверх, вертикальном движении больше `touchSlop`.
- Отмена: тап/свайп вверх по индикатору при `refreshing`, смещение больше `cancelThreshold` вызывает `onRefreshCancel()`.
- Аниматоры: возврат/сворачивание/вращение, отмена в `onDetachedFromWindow`.

---

# 5. `PullRefreshScrollView`

**Файл:** `.../PullRefreshScrollView.java`  
**Наследник:** `ScrollView`  
**Назначение:** тот же pull-to-refresh, встроенный в `ScrollView`.

- Те же размеры: `72/140/56/20dp`, цвета/иконка как в `PullRefreshContainer`.
- Интерцепт при `getScrollY() <= 0`, движении вниз больше `touchSlop`.
- `setOnRefreshListener`, `setOnRefreshCancelListener`, `setRefreshing`.
- Используется для лент RSS (`RssFeedActivity`) и контента статьи (`RssEntryActivity`).

---

# 6. `HomePager`

**Файл:** `.../HomePager.java`  
**Наследник:** `ViewGroup`  
**Назначение:** лёгкий горизонтальный пейджер на полноэкранные страницы со снапом; используется для главного экрана и экрана RSS-подписки.

## Поведение

- Дети измеряются ровно `width × height`, раскладываются слева направо `i * width`.
- `scrollTo(currentPage * width, 0)` при смене ширины/первой раскладке.
- Перетаскивание: `VelocityTracker`, `touchSlop`; при отпускании:
  - при `|velocityX| > minFlingVelocity` цель — следующая/предыдущая страница по направлению;
  - иначе — ближайшая по `round(scrollX / width)`.
- Анимация снапа `ValueAnimator` с `DecelerateInterpolator`.
- Мультитач: смена активного указателя при `ACTION_POINTER_DOWN/UP`.
- `setPagingEnabled(false)` отключает свайп и возвращает на текущую страницу.

## API

```java
interface OnPageChangeListener {
    void onPageSelected(int position);
    void onPageScrolled(float position);
}
setOnPageChangeListener(...)
getCurrentPage()
getCurrentPosition()
setPagingEnabled(boolean)
setCurrentPage(int page, boolean animate)
```

- `onPageScrolled(float position)` вызывается с дробной позицией по мере drag/анимации для синхронизации нижних пилюль и заголовков.
- Для сохранения активного экрана главный экран хранит индекс `currentPage` в `SharedPreferences("home_screen")`, ключ `"selected_page"`; при изменении порядка экранов предусмотрены миграции `page_order_v2/v3/v4`.

---

# 7. `PageDotsView`

**Файл:** `.../PageDotsView.java`  
**Наследник:** `View`  
**Назначение:** индикатор страниц в виде точек.

- Радиус точки `3.5dp`, промежуток `9dp`.
- Активная точка — `accent`, неактивные — `text_secondary` с alpha 115.
- `setPageCount(int)`, `setSelectedPage(int)`, `getSelectedPage()`.
- `onMeasure` вычисляет ширину по количеству точек и padding; `onDraw` центрирует ряд.
- Accessibility: `IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS`.

---

# 8. `WhitespaceLayout`

**Файл:** `.../WhitespaceLayout.java`  
**Наследник:** `FrameLayout`  
**Назначение:** контейнер вокруг `TextView` документа, который поверх текста рисует пробельные символы, номера строк и оверлеи комментариев/сносок, не изменяя сам текст.

## Возможности

- Находит вложенный `TextView` (`findTextView`).
- `setShowWhitespace(boolean)`: точки для пробелов, стрелки для табов, `¶` для переводов строк.
- `setShowLineNumbers(boolean)`: нумерация визуальных строк; отступ gutter пересчитывается по ширине максимального номера (`refreshLineNumberGutter`).
- `setComments(List<DocumentComment>)`: подсветка диапазонов комментариев:
  - полупрозрачная жёлтая заливка (`0x55FFD54F`);
  - волнистое подчёркивание (`0xFFFFC107`, амплитуда `1.6dp`, шаг `5dp`, stroke `1.5dp`);
  - круглая метка у конца фрагмента (`radius 5dp`, внутренний радиус `3.2dp`, жёлтая или синяя при наличии аудио);
  - область нажатия метки увеличивается на `12dp`.
- Touch: нажатие в hit-зону метки вызывает `OnCommentClickListener`; касание вне метки передаётся дочернему `TextView` (выделение текста).
- Рисование выполняется в `dispatchDraw` по видимому диапазону строк (`firstLine..lastLine`) для производительности; при прокрутке/изменении текста/комментариев вызывает `invalidate`.
- `OnCommentClickListener.onCommentClick(DocumentComment)`.

## Воспроизведение

1. `FrameLayout` с одним `TextView`.
2. В `onFinishInflate` найти `TextView`.
3. В `dispatchDraw` получить `Layout`, видимый диапазон строк, нарисовать маркеры/номера/комментарии в координатах текста с учётом `paddingLeft/Top` и `scroll`.
4. Для touch-хитов хранить `CommentHit` (координаты + ссылка на комментарий) и проверять в `dispatchTouchEvent` до `super`.

---

# 9. `ObservableWebView`

**Файл:** `.../ObservableWebView.java`  
**Наследник:** `WebView`  
**Назначение:** `WebView` с колбэками прокрутки, определения пользовательского скролла и кастомным контекстным ActionMode для добавления сносок.

## API и поведение

- `setOnScrollListener(OnScrollListener)` — вызывает `onScroll(scrollY)` при `onScrollChanged`.
- `isUserScrollActive()` — true, если палец в движении после slop или прошло ≤600 мс после завершения пользовательской прокрутки; используется для отличия программной прокрутки от пользовательской.
- `clearUserScrollState()` — сбрасывает состояние пользовательской прокрутки.
- `shouldSuppressBackgroundClick()` — подавляет клик фона сразу после закрытия ActionMode (600 мс) или пока активен selection ActionMode.
- `setSelectionCommentsEnabled(boolean)` / `setSelectionEditEnabled(boolean)`.
- `setOnSelectionCommentListener(...)`.
- `startActionMode` оборачивает делегат:
  - добавляет пункт `action_add_comment` («Сноска») после первого существующего пункта (`Util.ensureActionAfterFirst`);
  - скрывает его, если `selectionCommentsEnabled == false`;
  - по клику вызывает `onAddComment/view`.
- Для API 23+ используется `ActionMode.Callback2` с проксированием `onGetContentRect`.
- `contentScrollRange()`, `contentScrollExtent()`, `contentScrollOffset()` — публичные обёртки над `protected` методами `View` для расчёта страниц EPUB.

---

# 10. `WaveLineView`

**Файл:** `.../WaveLineView.java`  
**Наследник:** `View`  
**Назначение:** декоративная волнистая линия-разделитель (конец раскрытой папки, граница закреплённых файлов).

- Цвет задаётся конструктором; alpha 170.
- Stroke `1.4dp`, `ROUND` caps/joins.
- Амплитуда `3.2dp`, половина волны `9dp`; cubic Bezier с вершиной `amplitude * 1.33` попеременно вверх/вниз.
- `IMPORTANT_FOR_ACCESSIBILITY_NO`.

---

# 11. `DepthBulletsView`

**Файл:** `.../DepthBulletsView.java`  
**Наследник:** `View`  
**Назначение:** маркер вложенности папок в дереве заметок.

- `count` — количество уровней; для каждого уровня рисуется круглая точка, последний — скруглённый треугольник.
- `cellWidth = 9.5dp`, `dotRadius = 3.2dp`, размер треугольника `2 * dotRadius`, stroke `2.8dp`, зазор `0.9dp`.
- `setPointsDown(boolean)` / `setPointsUp(boolean)` меняют ориентацию треугольника раскрытой/свёрнутой ветки.
- `onMeasure`: ширина = `count * cellWidth + (count > 1 ? gap : 0) + 8dp`, высота `24dp`.
- `setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO)`.

---

# 12. `ColorPaletteView`

**Файл:** `.../ColorPaletteView.java`  
**Наследник:** `View`  
**Назначение:** квадратная палитра 4×4 для теста экрана/выбора цвета.

- Сетка `4×4`, вписанная в квадрат `min(w,h)`, центрируется.
- Фиксированные цвета:
  ```
  row0: white, white, red,   green
  row1: white, white, blue,  cyan
  row2: magenta, yellow, black, black
  row3: orange, violet, black, black
  ```
- `setOnColorSelectedListener`; клик/тап выбирает цвет ячейки и вызывает `onColorSelected(int)`.
- Учитывает `touchSlop`: drag не считается выбором; `performClick()`.

---

# 13. `InfiniteCanvasView`

**Файл:** `.../InfiniteCanvasView.java`  
**Наследник:** `View`  
**Назначение:** бесконечная панорамируемая/масштабируемая поверхность для рукописных заметок.

## Модель

- `enum Tool { PAN, PEN, PENCIL, HIGHLIGHTER, ERASER, SHAPE, VECTOR, TEXT }`.
- `enum Background { DOTS, LINES, GRID }`.
- `enum ShapeKind { LINE, RECTANGLE, ELLIPSE, ARROW }`.
- Элементы `NoteItem`: штрихи (массив точек), фигуры, векторные кривые, текст.
- Масштаб `0.2..8.0`; мировые координаты через `screenToWorldX/Y`; начальное смещение `(24dp, 24dp)`.
- Undo/redo: до 40 состояний (`MAX_UNDO = 40`), стек копий списка items.

## Взаимодействие

- Один палец:
  - `PAN` — сдвиг offset;
  - `PEN/PENCIL/HIGHLIGHTER` — свободный штрих; толщина/прозрачность зависят от инструмента;
  - `SHAPE` — фигура от точки старта до текущей;
  - `ERASER` — стирание по сегментам с допуском `13dp` в экранных координатах;
  - `VECTOR` — постановка опорной точки и вытягивание управляющих ручек; повторное нажатие рядом с началом (`16dp`) замыкает контур;
  - `TEXT` — тап без движения вызывает `Listener.onTextRequested(worldX, worldY)`.
- Два пальца — pan + pinch zoom (масштаб и смещение относительно средней точки).
- `setListener`, `setTool`, `getTool`, `setShapeKind`, `getShapeKind`, `setBackground`, `getBackgroundType`, `setColor`, `getColor`.
- `canUndo/canRedo/undo/redo`, `addText(worldX, worldY, text)`.
- `finishVectorShape()`, `hasVectorDraft()`.

## Персистентность/экспорт

- `serializeState()` / `restoreState(String json)`.
- `buildSvg()` — экспорт в SVG (фон, штрихи, фигуры, текст, стрелки); `restoreFromSvg(String)` — импорт/восстановление.
- `setPreviewMode(boolean)` — режим только просмотра (touch отключён); `drawPreview` вписывает содержимое в экран.

## UI вокруг

- `CanvasActivity`: верхняя панель (назад, undo, redo, завершение вектора, фон, цвет, экспорт SVG), `InfiniteCanvasView` по центру, нижняя панель инструментов (`PAN, PEN, PENCIL, HIGHLIGHTER, ERASER, SHAPE, VECTOR, TEXT`).
- Автосохранение по `onDocumentChanged` через `Handler.postDelayed`.

---

# 14. `DrumDateTimePicker`

**Файл:** `.../DrumDateTimePicker.java`  
**Наследник:** `View`  
**Назначение:** пятиколоночный барабанный выбор даты/времени `YYYY.MM.DD HH:MM`.

- Колонки: год `2002..2101`, месяц (локальные короткие названия), день (1..29/30/31), час (00..23), минута (00..59).
- Веса колонок: `{1.45, 1.25, 1, 1, 1}`.
- Высота строки `44dp`, ширина по умолчанию `280dp`, высота `3 * rowHeight` (3 видимых ряда).
- Центральная полоса выделения — `code_bg`, скругление `12dp`.
- Центральный текст: `19sp`, `text_primary`, `sans-serif-medium`; боковые — `text_secondary` с alpha по удалённости.
- Год рисуется с приглушёнными первыми двумя цифрами (`2002` → бледное `20` + яркое `02`).
- Жесты:
  - вертикальный drag активной колонки меняет позицию;
  - `VelocityTracker` + `OverScroller` для инерционного fling;
  - при отпускании снап к ближайшему значению (`animateColumnTo` / `ValueAnimator`);
  - при изменении года/месяца пересчитывается число дней и при необходимости корректируется день;
  - при изменении часа/минуты синхронизируется выбор «без времени» (dash index 0).
- API: `setDateTime(year, month, day, hasTime, hour, minute)`, `setToday()`, `getYear/getMonth/getDay/getHour/getMinute/hasTime`.

---

# 15. `AudioNoteView`

**Файл:** `.../AudioNoteView.java`  
**Наследник:** `View`  
**Назначение:** карточка одной голосовой записи в редакторе комментария.

- Размер задаётся layout (`56dp` высота в списке аудио).
- Скруглённая карточка `radius 10dp`, padding `10dp`.
- Слева кнопка play/pause радиусом `15dp`, иконка `24dp`; при воспроизведении прогресс-дуга/полоса.
- Волна: до `maxBars` столбиков (`шаг ~4dp`, ширина `1.6dp`), высота от `3dp` до `waveHeight = height - 18dp`; waveform парсится из строки `CommentAudio.waveform` (CSV 0..100), при отсутствии — детерминированная псевдоволна.
- Справа: длительность (`sp`), кнопка транскрибации (`38dp`), иконка `ic_ai`/транскрибация.
- Жесты:
  - тап по кнопке play → `onTogglePlay`;
  - тап по волне → `onSeek(fraction)`;
  - свайп влево больше порога `max(56dp, 35% ширины)` → анимация уезда и `onSwipeDelete`;
  - тап по кнопке расшифровки → `onTranscribe`, долгое нажатие → `onTranscribeLongPress`.
- `setPlaybackState(playing, progress)`, `setWaveform(String)`, `setTranscribing(boolean)`, `isPlaying()`.
- Цвета: dark — foreground #FFFFFF, iconColor #121212; light — #1C1C1E/white; акцент — `accent`.

---

# 16. `NoteAudioView`

**Файл:** `.../NoteAudioView.java`  
**Наследник:** `View`  
**Назначение:** карточка голосовой заметки в дереве заметок.

- Визуал и геометрия почти совпадают с `AudioNoteView`: карточка `radius 10dp`, play-кнопка, волна, длительность, кнопка расшифровки.
- Отличия:
  - нет swipe-delete, вместо него long press по карточке → `onLongPress(audio, view)` (контекстное меню);
  - `onTranscribe`, `onTranscribeLongPress`;
  - long press запускается через `Handler.postDelayed` (порог по времени), отменяется при движении/поднятии;
  - тап по волне → `onSeek(fraction)`.
- Состояния: `setTranscribing`, `setPlaybackState`, `setWaveform`.

---

# 17. `RecordingWaveView`

**Файл:** `.../RecordingWaveView.java`  
**Наследник:** `View`  
**Назначение:** маленькая анимированная волна во время записи голоса.

- Цвет задаётся конструктором; stroke `2.4dp`, `ROUND`.
- `startWave()` запускает `postOnAnimation(ticker)`; фаза увеличивается на `0.025` за кадр, `stopWave()` останавливает; в `onDetachedFromWindow` обязательно остановить.
- Рисует 2 бегущих гребня (`crests = 2`), 64 шага по ширине; амплитуда `max(5dp, height * 0.28)`, огибающая `sin(pi * t)` с минимумом 0.25, отступы `4dp`.
- Используется в панели записи аудио в редакторе комментария и в заметках.

---

# Ключевые платформенные компоненты

Эти модули не являются `View`, но нужны для воспроизведения поведения приложения.

## Документы и рендеринг

- **`TextLoader`** — чтение локальных файлов/URI, лимиты размера, текст/бинарные данные.
- **`DocumentKind`** — определение типа по расширению/MIME (TEXT, MARKDOWN, TODO, IMAGE, PDF, HEX, HTML, DOT, CSV, FB2, EPUB, DOCX, COMIC).
- **`DocumentEncoding`** — определение кодировок и hex-разбор/сборка.
- **`SyntaxHighlighter`** — подсветка синтаксиса и палитра.
- **`PreviewHtml`** — генерация HTML-обёрток для Markdown/TODO/CSV/FB2/EPUB/DOCX/COMIC/IMAGE/PDF/HEX; в note-editor добавляет стили TODO-пунктов (flex, чекбокс 16×16, выравнивание).
- **`preview.js`, `fb2.js`, `preview_comments.js`, `note_editor.js`, `todo.js`, `csv.js`, `dot.js`, `hex.js`, `rss_math.js`** — клиентская логика просмотра, комментариев, выделения текста, TOC, задач и заметок.
- **`EpubParser`** — распаковка EPUB, сборка spine в единый HTML, ресурсы, CSS, размеры изображений и lazy-loading (`width/height`, `loading="lazy"`, `decoding="async"`).
- **`Fb2Parser`, `DocxParser`, `CbzParser`** — остальные форматы; CBZ — только страницы, без панельной навигации.
- **`PdfPreview`, `PdfTextExtractor`, `PdfDocumentCache`** — рендер страниц PDF, текст, оглавление, кэш, прогресс.
- **`ReloadAnchorScripts`** — JS capture/apply/smooth anchors и диагностика позиции.
- **`ObservableWebView`** — прокрутка/выделение/кастомный ActionMode.
- **`WhitespaceLayout`** — whitespace/line numbers/комментарии в текстовом просмотрщике.

## OCR, аудио, AI

- **`PaddleOcr`** — локальный OCR PaddleOCR PP-OCRv5 mobile (det + eslav/en/ch rec), ONNX Runtime, Auto/RU/EN/ZH, тайлинг/TTA, прогресс задач.
- **`LocalWhisper`, `WhisperBridge`, `WhisperModels`, `WhisperDownloadService`** — локальная расшифровка голоса через bundled `libwhisper.so` и модель Whisper tiny.
- **`AudioPcmDecoder`, `AudioWaveform`, `CommentAudioRecorder`, `CommentAudioPlayer`** — декодирование/волна/запись/воспроизведение аудио.
- **`QwenBridge`, `QwenModel`** — локальная модель для кратких описаний RSS (если установлена).
- **`TranslationBridge`, `HyMtModel`, `LocalTranslation`** — локальный перевод выделенного текста моделью HY-MT3-1.8B (GGUF Q4_K_M), скачиваемой через меню моделей.
- **`AudioNoteView`, `NoteAudioView`, `RecordingWaveView`** — UI-обёртки аудио.
- **`DepthBulletsView`, `ColorPaletteView`, `DrumDateTimePicker`** — прикладные кастомные View.

## Данные и хранение

- **`AppLog`** — асинхронный журнал событий в `files/logs/events.log`, включение/очистка/диалог просмотра, лимиты 512 КБ/256 КБ, очередь 4000 строк.
- **`CommentStore`, `CommentDatabase`, `CommentHistory`, `DocumentComment`, `CommentAudio`** — SQLite-хранилище сносок, аудио, истории изменений и якорных контекстов.
- **`NoteStore`** — дерево заметок/папок/корзины/вложений; **`NoteEditorActivity`** — редактор Markdown-заметок.
- **`RecentFiles`** — недавние файлы (`SharedPreferences`), закрепление `pinned`, сортировка, удаление, лимит 20.
- **`Reminder`, `ReminderScheduler`, `ReminderReceiver`, `ReminderBootReceiver`** — напоминания и уведомления.
- **`StorageAccess`, `RelatedImages`, `RelativeImagePath`** — доступ к внешнему хранилищу и связанным изображениям.
- **`RssDatabase`, `RssStore`, `RssFetcher`, `RssTextExtractor`, `RssSummarizer`** — RSS/Atom: подписки, записи, изображения, полный текст, краткие описания; обновление контента запускается после завершения refresh и только для подписок с новыми записями.
- **`RssFeedActivity`, `RssEntryActivity`** — экран записей подписки (3 режима + поиск, выделение, свайп-выбор) и экран статьи.

## Навигация и общие экраны

- **`MainActivity`** — главный экран на `HomePager`: Недавние, Заметки, RSS, Сноски, О приложении; сохранение активной страницы в `SharedPreferences` с миграциями порядка.
- **`ViewerActivity`** — просмотрщик документов: WebView/TextView/PDF/COMIC/EPUB, тулбар, поиск, комментарии, OCR, переключатель страниц, восстановление позиции, настройки шрифта/отступов.
- **`NotesActivity`** — дерево заметок с папками, поиском, корзиной, созданием заметок/папок/напоминаний/аудио/фото/канваса; сохраняет раскрытые папки и выбранную папку в `SharedPreferences("notes_tree_state")`.
- **`AllCommentsActivity`** — общий список сносок с поиском, выделением и экспортом.
- **`BrowserActivity`, `ColorScreenActivity`, `CanvasActivity`, `SaveNotesExportActivity`** — вспомогательные экраны.

---

# Быстрый чек-лист воспроизведения компонента в новой сессии

1. Проверить, есть ли уже нужный класс в `com.markoutte.textviewer`; не дублировать.
2. Создать класс в том же пакете, унаследовать от нужного `View`/`ViewGroup`; добавить конструкторы `(Context)`, `(Context, AttributeSet)`, `(Context, AttributeSet, int)` при использовании из XML.
3. Повторить геометрию/цвета/анимации из раздела компонента; все размеры переводить через `dp()`/`sp()`.
4. Добавить публичные сеттеры/слушатели и состояние (значения, флаги, таймеры, аниматоры), очищать ресурсы в `onDetachedFromWindow`.
5. Для custom View:
   - `onMeasure` — если размер зависит от содержимого;
   - `onSizeChanged` — пересчёт геометрии;
   - `onDraw` — отрисовка без аллокаций;
   - `onTouchEvent` — корректный `ACTION_DOWN/MOVE/UP/CANCEL`, `requestDisallowInterceptTouchEvent` при drag;
   - accessibility/contentDescription для интерактивных элементов.
6. Для View, работающих с текстом/WebView/PDF, проверить интеграцию с `AppLog` и существующими комментариями/anchors.
7. Добавить/использовать строки в en/ru/zh; проверить равенство количества ключей.
8. Собрать `bash build/build_apk.sh`, скопировать `dist/TextViewer-1.10.apk` в `~/Develop/TextViewer-1.10.apk`, выполнить `node --check` для JS и `node --test app/src/test/js/hex.test.js`, затем `git diff --check`.
