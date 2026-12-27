package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.UnderlineSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Two-field XLIFF translation note editor. */
public class TranslationNoteActivity extends Activity {

    static final String EXTRA_NOTE_PATH = "com.markoutte.textviewer.extra.NOTE_PATH";
    static final String EXTRA_NEW_NOTE = "com.markoutte.textviewer.extra.NEW_NOTE";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private File noteFile;
    private EditText sourceEdit;
    private EditText targetEdit;
    private TextView sourceLanguageButton;
    private TextView targetLanguageButton;
    private ImageButton autoTranslateButton;
    private ImageButton evaluateButton;
    private ProgressBar autoTranslateProgress;
    private String sourceLanguage;
    private String targetLanguage;
    private boolean loading;
    private boolean finishing;
    private volatile boolean destroyed;
    private boolean autoFocus;
    private int translateRequestId;
    private volatile boolean checkRunning;
    private volatile int checkRequestId;
    private volatile int checkHyMtGeneration;
    private boolean qwenDownloadingHere;
    private boolean reviewActive;
    private String reviewBaseTarget = "";
    private final List<TranslationReview.Suggestion> reviewSuggestions = new ArrayList<>();
    private boolean reviewTracking;
    private float reviewDownX;
    private float reviewDownY;
    private long reviewDownTime;
    private int reviewTouchSlop;

    private final Runnable saveRunnable = this::saveNow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppLog.init(getApplicationContext());
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        String path = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_NOTE_PATH);
        autoFocus = getIntent() != null && getIntent().getBooleanExtra(EXTRA_NEW_NOTE, false);
        File root = NoteStore.root(this);
        noteFile = path == null ? null : new File(path);
        if (noteFile == null || !NoteStore.isInside(root, noteFile)
                || !NoteStore.isTranslationFile(noteFile)) {
            PillNotifications.makeText(this, R.string.notes_open_failed,
                    PillNotifications.LENGTH_SHORT).show();
            finish();
            return;
        }
        setContentView(R.layout.activity_translation_note);
        ImageButton back = findViewById(R.id.translation_back);
        back.setOnClickListener(v -> finishWithSave());
        TextView title = findViewById(R.id.translation_title);
        String displayName = NoteStore.displayName(noteFile);
        title.setText(displayName.isEmpty() ? getString(R.string.notes_new_translation)
                : displayName);

        sourceEdit = findViewById(R.id.translation_source_text);
        targetEdit = findViewById(R.id.translation_target_text);
        sourceLanguageButton = findViewById(R.id.translation_source_language);
        targetLanguageButton = findViewById(R.id.translation_target_language);
        autoTranslateButton = findViewById(R.id.translation_auto_translate);
        evaluateButton = findViewById(R.id.translation_evaluate);
        autoTranslateProgress = findViewById(R.id.translation_auto_progress);
        autoTranslateButton.setOnClickListener(v -> translateAutomatically());
        evaluateButton.setOnClickListener(v -> evaluateTranslation());
        reviewTouchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        installReviewTouch();
        ImageButton swap = findViewById(R.id.translation_swap);

        String fallbackSource = TranslationNote.defaultSourceLanguage();
        TranslationNote note = TranslationNote.parse(NoteStore.read(noteFile),
                fallbackSource, TranslationNote.defaultTargetLanguage(fallbackSource));
        sourceLanguage = note.sourceLanguage;
        targetLanguage = note.targetLanguage;

        loading = true;
        sourceEdit.setText(note.sourceText);
        targetEdit.setText(note.targetText);
        loading = false;
        updateLanguageButtons();

        TextWatcher watcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (!loading && !reviewActive) scheduleSave();
            }
        };
        sourceEdit.addTextChangedListener(watcher);
        targetEdit.addTextChangedListener(watcher);
        sourceLanguageButton.setOnClickListener(v -> showLanguageDialog(true));
        targetLanguageButton.setOnClickListener(v -> showLanguageDialog(false));
        swap.setOnClickListener(v -> swapDirection());

        if (autoFocus) {
            sourceEdit.requestFocus();
            sourceEdit.postDelayed(() -> {
                if (isFinishing() || isDestroyed()) return;
                sourceEdit.requestFocus();
                InputMethodManager imm = (InputMethodManager) getSystemService(
                        Context.INPUT_METHOD_SERVICE);
                if (imm != null) {
                    imm.showSoftInput(sourceEdit, InputMethodManager.SHOW_IMPLICIT);
                }
            }, 150L);
        }
        AppLog.log("NOTE", "open translation path=" + noteFile.getName()
                + " new=" + autoFocus + " source=" + sourceLanguage
                + " target=" + targetLanguage);
    }

    private void updateLanguageButtons() {
        sourceLanguageButton.setText(TranslationNote.languageLabel(sourceLanguage));
        targetLanguageButton.setText(TranslationNote.languageLabel(targetLanguage));
    }

    private void showLanguageDialog(final boolean source) {
        final String current = source ? sourceLanguage : targetLanguage;
        List<String> codes = TranslationNote.languageCodes();
        String[] names = new String[codes.size()];
        int checked = 0;
        for (int i = 0; i < codes.size(); i++) {
            names[i] = TranslationNote.languageLabel(codes.get(i));
            if (codes.get(i).equals(current)) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.translation_note_select_language)
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    cancelReviewMode();
                    cancelCheck();
                    if (source) sourceLanguage = codes.get(which);
                    else targetLanguage = codes.get(which);
                    updateLanguageButtons();
                    scheduleSave();
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void swapDirection() {
        cancelReviewMode();
        cancelCheck();
        String oldSourceLanguage = sourceLanguage;
        sourceLanguage = targetLanguage;
        targetLanguage = oldSourceLanguage;
        CharSequence oldSource = sourceEdit.getText();
        CharSequence oldTarget = targetEdit.getText();
        loading = true;
        sourceEdit.setText(oldTarget == null ? "" : oldTarget);
        targetEdit.setText(oldSource == null ? "" : oldSource);
        loading = false;
        updateLanguageButtons();
        scheduleSave();
    }

    private void updateBusyUi() {
        boolean busy = translateRequestId != 0 || checkRunning || qwenDownloadingHere;
        if (autoTranslateButton != null) {
            autoTranslateButton.setEnabled(!busy);
            autoTranslateButton.setAlpha(busy ? 0.35f : 1f);
        }
        if (evaluateButton != null) {
            evaluateButton.setEnabled(!busy);
            evaluateButton.setAlpha(busy ? 0.35f : 1f);
        }
        if (autoTranslateProgress != null) {
            autoTranslateProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        }
    }

    private void translateAutomatically() {
        if (translateRequestId != 0 || checkRunning || sourceEdit == null
                || targetEdit == null) return;
        cancelReviewMode();
        cancelCheck();
        String original = sourceEdit.getText() == null
                ? "" : sourceEdit.getText().toString().trim();
        if (original.isEmpty()) {
            PillNotifications.makeText(this, R.string.translation_note_source_empty,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (HyMtModel.isDownloading()) {
            PillNotifications.makeText(this,
                    getString(R.string.translation_model_downloading,
                            Math.max(0, HyMtModel.getPercent())),
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (!HyMtModel.isInstalled(this)) {
            LocalTranslation.showMissingModelDialog(this);
            return;
        }
        final String targetCode = targetLanguage;
        final String targetName = TranslationNote.modelLanguageName(targetCode);
        final int requestId = HyMtModel.beginTranslation();
        translateRequestId = requestId;
        updateBusyUi();
        final Context appContext = getApplicationContext();
        AppExecutors.io().execute(() -> {
            if (destroyed || translateRequestId != requestId) return;
            String result = null;
            try {
                result = HyMtModel.translate(appContext, original, targetName, requestId);
            } catch (Throwable failure) {
                AppLog.log("TRANSLATE", "translation note failed: " + failure);
            }
            final String translated = result == null ? null : result.trim();
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || translateRequestId != requestId) return;
                translateRequestId = 0;
                updateBusyUi();
                if (translated == null || translated.isEmpty()) {
                    PillNotifications.makeText(TranslationNoteActivity.this,
                            R.string.translation_failed, PillNotifications.LENGTH_SHORT).show();
                    return;
                }
                loading = true;
                targetEdit.setText(translated);
                loading = false;
                scheduleSave();
            });
        });
    }

    private void cancelCheck() {
        if (!checkRunning) return;
        checkRequestId++;
        checkRunning = false;
        QwenModel.cancelGeneration();
        int hyGeneration = checkHyMtGeneration;
        checkHyMtGeneration = 0;
        if (hyGeneration != 0) HyMtModel.cancelGeneration(hyGeneration);
        updateBusyUi();
    }

    private void evaluateTranslation() {
        if (checkRunning || translateRequestId != 0 || sourceEdit == null
                || targetEdit == null) return;
        cancelReviewMode();
        String source = sourceEdit.getText() == null
                ? "" : sourceEdit.getText().toString().trim();
        String target = currentTargetText().trim();
        if (source.isEmpty()) {
            PillNotifications.makeText(this, R.string.translation_note_source_empty,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (target.isEmpty()) {
            PillNotifications.makeText(this, R.string.translation_note_target_empty,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (QwenModel.isDownloading()) {
            PillNotifications.makeText(this,
                    getString(R.string.rss_qwen_downloading,
                            Math.max(0, QwenModel.getPercent())),
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (!QwenModel.isInstalled(this)) {
            showTranslationCheckDownloadDialog();
            return;
        }
        startTranslationCheck(source, target);
    }

    private void showTranslationCheckDownloadDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.translation_check_model_title)
                .setMessage(R.string.translation_check_model_message)
                .setPositiveButton(R.string.rss_qwen_download_action,
                        (dialog, which) -> downloadQwenForCheck())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void downloadQwenForCheck() {
        if (qwenDownloadingHere) return;
        qwenDownloadingHere = true;
        updateBusyUi();
        QwenModel.startDownload(this, new QwenModel.Listener() {
            @Override public void onProgress(int percent) {
                if (destroyed || isFinishing()) return;
                AppLog.log("TRANSLATE", "qwen download percent=" + percent);
            }
            @Override public void onFinished(boolean success) {
                if (destroyed || isFinishing()) return;
                qwenDownloadingHere = false;
                updateBusyUi();
                if (success) {
                    PillNotifications.makeText(TranslationNoteActivity.this,
                            R.string.rss_qwen_downloaded, PillNotifications.LENGTH_SHORT).show();
                    evaluateTranslation();
                } else {
                    PillNotifications.makeText(TranslationNoteActivity.this,
                            R.string.rss_qwen_download_failed,
                            PillNotifications.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void startTranslationCheck(String source, String target) {
        final String sourceLanguageSnapshot = sourceLanguage;
        final String targetLanguageSnapshot = targetLanguage;
        final int requestId = ++checkRequestId;
        checkRunning = true;
        updateBusyUi();
        final Context appContext = getApplicationContext();
        final String targetName = TranslationNote.modelLanguageName(targetLanguageSnapshot);
        AppExecutors.io().execute(() -> {
            if (destroyed || checkRequestId != requestId) return;
            String reference = null;
            if (HyMtModel.isInstalled(appContext) && !HyMtModel.isDownloading()) {
                int hyGeneration = HyMtModel.beginTranslation();
                checkHyMtGeneration = hyGeneration;
                try {
                    reference = HyMtModel.translate(appContext, source, targetName,
                            hyGeneration);
                } catch (Throwable failure) {
                    AppLog.log("TRANSLATE", "check reference translation failed: " + failure);
                }
                if (checkHyMtGeneration == hyGeneration) checkHyMtGeneration = 0;
            }
            if (destroyed || checkRequestId != requestId) return;
            String generated = null;
            try {
                QwenModel.resetCancellation();
                String prompt = TranslationReview.buildPrompt(sourceLanguageSnapshot,
                        targetLanguageSnapshot, source, target, reference);
                generated = QwenModel.generate(appContext, prompt, 1024);
            } catch (Throwable failure) {
                AppLog.log("TRANSLATE", "translation check failed: " + failure);
            }
            final String response = generated;
            final String referenceTranslation = reference == null ? null : reference.trim();
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || checkRequestId != requestId) return;
                checkRunning = false;
                updateBusyUi();
                if (response != null) {
                    String preview = response.replace('\n', ' ').replace('\r', ' ');
                    if (preview.length() > 1200) preview = preview.substring(0, 1200);
                    AppLog.log("TRANSLATE", "check raw=" + preview);
                }
                if (referenceTranslation != null) {
                    AppLog.log("TRANSLATE", "check reference="
                            + referenceTranslation.replace('\n', ' '));
                }
                String currentSource = sourceEdit.getText() == null
                        ? "" : sourceEdit.getText().toString().trim();
                String currentTarget = currentTargetText().trim();
                if (!currentSource.equals(source) || !currentTarget.equals(target)
                        || !sourceLanguage.equals(sourceLanguageSnapshot)
                        || !targetLanguage.equals(targetLanguageSnapshot)) {
                    return;
                }
                List<TranslationReview.Suggestion> suggestions = response == null
                        ? null : TranslationReview.parse(response, target,
                                targetLanguageSnapshot, source);
                AppLog.log("TRANSLATE", "check suggestions="
                        + (suggestions == null ? "null" : String.valueOf(suggestions.size()))
                        + " sourceLen=" + source.length() + " targetLen=" + target.length()
                        + " sourceLang=" + sourceLanguageSnapshot
                        + " targetLang=" + targetLanguageSnapshot);
                if ((suggestions == null || suggestions.isEmpty())
                        && referenceTranslation != null
                        && !referenceTranslation.isEmpty()
                        && !referenceTranslation.equals(target)) {
                    List<TranslationReview.Suggestion> referenceSuggestions =
                            TranslationReview.diffAgainstReference(target,
                                    referenceTranslation,
                                    getString(R.string.translation_suggestion_reference_reason),
                                    targetLanguageSnapshot, source);
                    if (!referenceSuggestions.isEmpty()) suggestions = referenceSuggestions;
                }
                if (suggestions == null) {
                    PillNotifications.makeText(TranslationNoteActivity.this,
                            R.string.translation_check_failed,
                            PillNotifications.LENGTH_SHORT).show();
                    return;
                }
                if (suggestions.isEmpty()) {
                    PillNotifications.makeText(TranslationNoteActivity.this,
                            R.string.translation_check_ok,
                            PillNotifications.LENGTH_SHORT).show();
                    return;
                }
                enterReviewMode(target, suggestions);
            });
        });
    }

    private String currentTargetText() {
        if (reviewActive) return reviewBaseTarget;
        return targetEdit == null || targetEdit.getText() == null
                ? "" : targetEdit.getText().toString();
    }

    private void enterReviewMode(String baseTarget,
                                 List<TranslationReview.Suggestion> suggestions) {
        if (targetEdit == null || suggestions == null || suggestions.isEmpty()) return;
        reviewActive = true;
        reviewBaseTarget = baseTarget == null ? "" : baseTarget;
        reviewSuggestions.clear();
        reviewSuggestions.addAll(suggestions);
        targetEdit.clearFocus();
        targetEdit.setFocusable(false);
        targetEdit.setFocusableInTouchMode(false);
        targetEdit.setClickable(true);
        targetEdit.setCursorVisible(false);
        InputMethodManager imm = (InputMethodManager) getSystemService(
                Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(targetEdit.getWindowToken(), 0);
        renderReview();
    }

    private void renderReview() {
        if (!reviewActive || targetEdit == null) return;
        String base = reviewBaseTarget == null ? "" : reviewBaseTarget;
        SpannableStringBuilder display = new SpannableStringBuilder();
        int cursor = 0;
        int danger = getColor(R.color.danger);
        int accent = getColor(R.color.accent);
        for (TranslationReview.Suggestion suggestion : reviewSuggestions) {
            int start = Math.max(cursor, Math.min(suggestion.start, base.length()));
            int end = Math.max(start, Math.min(suggestion.end, base.length()));
            if (end <= start) continue;
            display.append(base, cursor, start);
            int displayStart = display.length();
            display.append(base, start, end);
            int oldEnd = display.length();
            display.setSpan(new StrikethroughSpan(), displayStart, oldEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            display.setSpan(new ForegroundColorSpan(danger), displayStart, oldEnd,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (suggestion.newText != null && !suggestion.newText.isEmpty()) {
                int newStart = display.length();
                display.append(suggestion.newText);
                display.setSpan(new UnderlineSpan(), newStart, display.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                display.setSpan(new ForegroundColorSpan(accent), newStart, display.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            suggestion.displayStart = displayStart;
            suggestion.displayEnd = display.length();
            cursor = end;
        }
        display.append(base, Math.min(cursor, base.length()), base.length());
        loading = true;
        targetEdit.setText(display);
        loading = false;
    }

    private void installReviewTouch() {
        if (targetEdit == null) return;
        targetEdit.setOnTouchListener((v, event) -> {
            if (!reviewActive || event == null) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                reviewTracking = true;
                reviewDownX = event.getX();
                reviewDownY = event.getY();
                reviewDownTime = android.os.SystemClock.uptimeMillis();
                return false;
            }
            if (action == MotionEvent.ACTION_MOVE) {
                if (reviewTracking && (Math.abs(event.getX() - reviewDownX) > reviewTouchSlop
                        || Math.abs(event.getY() - reviewDownY) > reviewTouchSlop)) {
                    reviewTracking = false;
                }
                return false;
            }
            if (action == MotionEvent.ACTION_UP) {
                boolean tap = reviewTracking
                        && android.os.SystemClock.uptimeMillis() - reviewDownTime <= 450L
                        && Math.abs(event.getX() - reviewDownX) <= reviewTouchSlop
                        && Math.abs(event.getY() - reviewDownY) <= reviewTouchSlop;
                reviewTracking = false;
                if (tap) {
                    TranslationReview.Suggestion hit = suggestionAt(
                            (EditText) v, event.getX(), event.getY());
                    if (hit != null) showSuggestionDialog(hit);
                }
                return false;
            }
            if (action == MotionEvent.ACTION_CANCEL) reviewTracking = false;
            return false;
        });
    }

    private TranslationReview.Suggestion suggestionAt(EditText view, float x, float y) {
        Layout layout = view.getLayout();
        if (layout == null) return null;
        float contentY = y + view.getScrollY() - view.getTotalPaddingTop();
        if (contentY < 0 || contentY > layout.getHeight()) return null;
        int line = layout.getLineForVertical(
                Math.max(0, Math.min(layout.getHeight() - 1, Math.round(contentY))));
        float contentX = x + view.getScrollX() - view.getTotalPaddingLeft();
        int offset = layout.getOffsetForHorizontal(line, contentX);
        for (TranslationReview.Suggestion suggestion : reviewSuggestions) {
            if (offset >= suggestion.displayStart && offset < suggestion.displayEnd) {
                return suggestion;
            }
        }
        return null;
    }

    private void showSuggestionDialog(final TranslationReview.Suggestion suggestion) {
        if (suggestion == null) return;
        String reason = suggestion.reason == null ? "" : suggestion.reason.trim();
        if (reason.isEmpty()) {
            reason = getString(R.string.translation_suggestion_default_reason);
        }
        String change = suggestion.oldText + " → "
                + (suggestion.newText.isEmpty() ? "∅" : suggestion.newText);
        new AlertDialog.Builder(this)
                .setTitle(R.string.translation_suggestion_title)
                .setMessage(change + "\n\n" + reason)
                .setPositiveButton(R.string.translation_suggestion_apply,
                        (dialog, which) -> applySuggestion(suggestion))
                .setNegativeButton(R.string.translation_suggestion_discard,
                        (dialog, which) -> discardSuggestion(suggestion))
                .show();
    }

    private void applySuggestion(TranslationReview.Suggestion suggestion) {
        if (!reviewActive || !reviewSuggestions.contains(suggestion)) return;
        StringBuilder updated = new StringBuilder(reviewBaseTarget == null
                ? "" : reviewBaseTarget);
        int start = Math.max(0, Math.min(suggestion.start, updated.length()));
        int end = Math.max(start, Math.min(suggestion.end, updated.length()));
        updated.replace(start, end, suggestion.newText == null ? "" : suggestion.newText);
        int delta = (suggestion.newText == null ? 0 : suggestion.newText.length()) - (end - start);
        reviewSuggestions.remove(suggestion);
        for (TranslationReview.Suggestion other : reviewSuggestions) {
            if (other.start >= end) {
                other.start += delta;
                other.end += delta;
            }
        }
        reviewBaseTarget = updated.toString();
        if (reviewSuggestions.isEmpty()) {
            exitReviewMode();
            scheduleSave();
        } else {
            renderReview();
        }
    }

    private void discardSuggestion(TranslationReview.Suggestion suggestion) {
        if (!reviewActive || !reviewSuggestions.remove(suggestion)) return;
        if (reviewSuggestions.isEmpty()) {
            exitReviewMode();
            scheduleSave();
        } else {
            renderReview();
        }
    }

    private void exitReviewMode() {
        if (!reviewActive) return;
        reviewActive = false;
        reviewSuggestions.clear();
        String base = reviewBaseTarget == null ? "" : reviewBaseTarget;
        reviewBaseTarget = "";
        loading = true;
        targetEdit.setText(base);
        loading = false;
        targetEdit.setFocusable(true);
        targetEdit.setFocusableInTouchMode(true);
        targetEdit.setCursorVisible(true);
    }

    private void cancelReviewMode() {
        if (!reviewActive) return;
        exitReviewMode();
        scheduleSave();
    }

    private void scheduleSave() {
        handler.removeCallbacks(saveRunnable);
        handler.postDelayed(saveRunnable, 280L);
    }

    private void saveNow() {
        handler.removeCallbacks(saveRunnable);
        if (noteFile == null || !noteFile.isFile()) return;
        String source = sourceEdit == null || sourceEdit.getText() == null
                ? "" : sourceEdit.getText().toString();
        String target = currentTargetText();
        String xml = TranslationNote.serialize(sourceLanguage, targetLanguage,
                source, target);
        NoteStore.write(noteFile, xml);
    }

    private void finishWithSave() {
        if (finishing) return;
        finishing = true;
        handler.removeCallbacks(saveRunnable);
        String source = sourceEdit == null || sourceEdit.getText() == null
                ? "" : sourceEdit.getText().toString();
        String target = currentTargetText();
        if (source.trim().isEmpty() && target.trim().isEmpty()) {
            if (noteFile != null) NoteStore.delete(noteFile);
        } else {
            saveNow();
        }
        finish();
    }

    @Override
    protected void onPause() {
        saveNow();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        finishWithSave();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (translateRequestId != 0) {
            int request = translateRequestId;
            translateRequestId = 0;
            HyMtModel.cancelGeneration(request);
        }
        if (checkRunning) {
            checkRunning = false;
            checkRequestId++;
            QwenModel.cancelGeneration();
            int hyGeneration = checkHyMtGeneration;
            checkHyMtGeneration = 0;
            if (hyGeneration != 0) HyMtModel.cancelGeneration(hyGeneration);
        }
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
