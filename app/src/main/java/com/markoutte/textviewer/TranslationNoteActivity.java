package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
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
    private ProgressBar autoTranslateProgress;
    private String sourceLanguage;
    private String targetLanguage;
    private boolean loading;
    private boolean finishing;
    private boolean destroyed;
    private boolean autoFocus;
    private int translateRequestId;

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
        autoTranslateProgress = findViewById(R.id.translation_auto_progress);
        autoTranslateButton.setOnClickListener(v -> translateAutomatically());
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
                if (!loading) scheduleSave();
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

    private void setTranslating(boolean translating) {
        if (autoTranslateButton != null) {
            autoTranslateButton.setEnabled(!translating);
            autoTranslateButton.setAlpha(translating ? 0.35f : 1f);
        }
        if (autoTranslateProgress != null) {
            autoTranslateProgress.setVisibility(translating ? View.VISIBLE : View.GONE);
        }
    }

    private void translateAutomatically() {
        if (translateRequestId != 0 || sourceEdit == null || targetEdit == null) return;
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
        setTranslating(true);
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
                setTranslating(false);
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

    private void scheduleSave() {
        handler.removeCallbacks(saveRunnable);
        handler.postDelayed(saveRunnable, 280L);
    }

    private void saveNow() {
        handler.removeCallbacks(saveRunnable);
        if (noteFile == null || !noteFile.isFile()) return;
        String source = sourceEdit == null || sourceEdit.getText() == null
                ? "" : sourceEdit.getText().toString();
        String target = targetEdit == null || targetEdit.getText() == null
                ? "" : targetEdit.getText().toString();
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
        String target = targetEdit == null || targetEdit.getText() == null
                ? "" : targetEdit.getText().toString();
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
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
