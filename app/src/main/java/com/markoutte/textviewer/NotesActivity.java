package com.markoutte.textviewer;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.content.DialogInterface;
import android.annotation.TargetApi;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.LabeledIntent;
import android.graphics.drawable.Icon;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.MediaStore;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.chooser.ChooserAction;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** A simple expandable tree of in-app Markdown notes and folders. */
public class NotesActivity extends Activity {

    private static final String NOTES_STATE_PREFS = "notes_tree_state";
    private static final String KEY_EXPANDED_FOLDERS = "expanded_folders";
    private static final String KEY_SELECTED_FOLDER = "selected_folder";

    private File root;
    private File selectedFolder;
    private final Set<String> expandedFolders = new HashSet<>();
    private LinearLayout tree;
    private TextView subtitle;
    protected ScrollView scroll;
    protected LinearLayout actionPill;
    protected View notesToolbar;
    protected View notesToolbarDivider;
    private boolean chromeHidden;
    protected boolean suppressChromeScroll;
    private int lastChromeScrollY;
    private int toolbarFullHeight;
    private ValueAnimator toolbarAnimator;
    private EditText searchInput;
    private ImageButton searchButton;
    private View newFolderButton;
    private View newNoteButton;
    private View newTranslationButton;
    private View newCanvasButton;
    private View newPhotoButton;
    private ImageButton newAudioButton;
    private ImageButton newReminderButton;
    private boolean trashExpanded;
    private boolean trashMode;
    private File pendingPhotoTemp;
    private File pendingPhotoFolder;
    private static final int REQUEST_TAKE_PHOTO = 2006;
    private CommentAudioRecorder audioRecorder;
    private File recordingFile;
    private final List<Integer> recordingSamples = new ArrayList<>();
    private float audioButtonSignalTarget = 1.5f;
    private AudioPulseDrawable audioButtonPulseDrawable;
    private ValueAnimator audioButtonScaleAnimator;
    private boolean audioButtonDragging;
    private float audioDragStartRawX;
    private float audioDragStartRawY;
    private android.graphics.drawable.Drawable audioButtonIdleBackground;
    private final CommentAudioPlayer audioPlayer = new CommentAudioPlayer();
    private final Handler audioHandler = new Handler(Looper.getMainLooper());
    private final Map<CommentAudio, NoteAudioView> audioViews = new LinkedHashMap<>();
    private final Set<String> transcribingAudioPaths = new HashSet<>();
    private NoteAudioView.Listener audioNoteListener;
    private final Runnable audioPlaybackTicker = new Runnable() {
        @Override
        public void run() {
            refreshAudioViews();
            if (audioPlayer.getPlayingPath() != null) {
                audioHandler.postDelayed(this, 80L);
            }
        }
    };
    private final Runnable audioSampler = new Runnable() {
        @Override
        public void run() {
            if (audioRecorder != null && audioRecorder.isRecording()) {
                int amplitude = audioRecorder.getMaxAmplitude();
                recordingSamples.add(amplitude);
                updateAudioButtonSignal(amplitude);
                audioHandler.postDelayed(this, 60L);
            }
        }
    };
    private static final int REQUEST_RECORD_AUDIO = 2005;
    private static final int REQUEST_IMPORT_NOTES = 2009;
    private static final int REQUEST_NOTIFICATIONS = 2008;
    private boolean pendingAutoStartAudio;
    private boolean notesImporting;
    private View notesImportButton;
    protected boolean searchActive;
    private boolean updatingSearchField;
    private String searchQuery = "";
    private final Set<String> matchingNotes = new HashSet<>();
    private final Set<String> matchingFolders = new HashSet<>();
    private final Set<String> savedExpandedFolders = new HashSet<>();
    private File savedSelectedFolder;
    private int savedScrollY;
    private int systemBarBottomInset;
    private boolean imeAnimationActive;
    private long imeAnimationStartMs;
    private long imeAnimationDurationMs;
    private int imeAnimationSamples;
    private int lastImeBottom;
    private float notesPillImeLift;
    private float notesPillSlideOffset;

    protected boolean hostManagesLayout() {
        return false;
    }

    protected boolean hostHandlesNotesScroll() {
        return false;
    }

    protected void onSearchActiveChanged(boolean active) {
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        AppLog.init(getApplicationContext());
        if (hostManagesLayout()) return;
        setContentView(R.layout.activity_notes);
        bindNotesPage();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        View rootView = findViewById(R.id.home_root);
        if (rootView == null) rootView = findViewById(R.id.notes_root);
        if (rootView != null) rootView.requestApplyInsets();
    }

    protected void bindNotesPage() {
        NoteStore.cleanupSampleNotes(this);
        NoteStore.migrateLegacyNoteFiles(this);
        NoteStore.cleanupTrash(this);
        root = NoteStore.root(this);
        selectedFolder = root;
        restoreNotesTreeState();
        scroll = findViewById(R.id.notes_tree).getParent() instanceof ScrollView
                ? (ScrollView) findViewById(R.id.notes_tree).getParent() : null;
        tree = findViewById(R.id.notes_tree);
        subtitle = findViewById(R.id.notes_subtitle);
        ImageButton back = findViewById(R.id.notes_back);
        if (back != null) {
            back.setVisibility(View.GONE);
            back.setOnClickListener(v -> finish());
        }
        notesImportButton = findViewById(R.id.notes_import);
        if (notesImportButton != null) {
            notesImportButton.setOnClickListener(v -> pickNotesArchive());
        }
        View exportButton = findViewById(R.id.notes_export);
        exportButton.setOnClickListener(v -> exportNotes(exportButton));
        actionPill = findViewById(R.id.notes_action_pill);
        notesToolbar = findViewById(R.id.notes_toolbar);
        notesToolbarDivider = findViewById(R.id.notes_toolbar_divider);
        if (scroll != null) {
            scroll.getViewTreeObserver().addOnScrollChangedListener(this::onNotesScrolled);
        }
        newFolderButton = findViewById(R.id.notes_new_folder);
        newNoteButton = findViewById(R.id.notes_new_note);
        newTranslationButton = findViewById(R.id.notes_new_translation);
        newReminderButton = findViewById(R.id.notes_new_reminder);
        newCanvasButton = findViewById(R.id.notes_new_canvas);
        newPhotoButton = findViewById(R.id.notes_new_photo);
        newAudioButton = findViewById(R.id.notes_new_audio);
        audioButtonIdleBackground = newAudioButton.getBackground();
        if (actionPill != null) {
            actionPill.setClipChildren(false);
            actionPill.setClipToPadding(false);
        }
        ReminderScheduler.rescheduleAll(this);
        newFolderButton.setOnClickListener(v -> promptCreate(true));
        newNoteButton.setOnClickListener(v -> createNewNote());
        if (newTranslationButton != null) {
            newTranslationButton.setOnClickListener(v -> createNewTranslation());
        }
        newReminderButton.setOnClickListener(v -> showReminderDialog(null));
        newCanvasButton.setOnClickListener(v -> createNewCanvas());
        newPhotoButton.setOnClickListener(v -> takePhoto());
        newAudioButton.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                v.setPressed(true);
                vibrateAudioButton();
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                }
                onAudioButtonPressed();
                if (audioRecorder != null && audioRecorder.isRecording()) {
                    startAudioButtonDrag(v, event.getRawX(), event.getRawY());
                }
                return true;
            }
            if (action == android.view.MotionEvent.ACTION_MOVE) {
                updateAudioButtonDrag(event.getRawX(), event.getRawY());
                return true;
            }
            if (action == android.view.MotionEvent.ACTION_UP
                    || action == android.view.MotionEvent.ACTION_CANCEL) {
                v.setPressed(false);
                vibrateAudioButton();
                if (v.getParent() != null) {
                    v.getParent().requestDisallowInterceptTouchEvent(false);
                }
                stopAudioRecording();
                endAudioButtonDrag();
                return true;
            }
            return true;
        });
        audioNoteListener = new NoteAudioView.Listener() {
            @Override
            public void onTogglePlay(CommentAudio audio, NoteAudioView view) {
                if (audio == null || audio.path == null
                        || !new File(audio.path).isFile()) return;
                audioPlayer.toggle(audio.path, () -> runOnUiThread(() -> {
                    refreshAudioViews();
                    startAudioPlaybackTicker();
                }));
                refreshAudioViews();
                startAudioPlaybackTicker();
            }

            @Override
            public void onSeek(CommentAudio audio, float fraction, NoteAudioView view) {
                if (audio == null || audio.path == null
                        || !new File(audio.path).isFile()) return;
                long duration = Math.max(0L, audio.duration);
                long position = Math.round(duration * Math.max(0f,
                        Math.min(1f, fraction)));
                audioPlayer.playFrom(audio.path, position, () -> runOnUiThread(() -> {
                    refreshAudioViews();
                    startAudioPlaybackTicker();
                }));
                refreshAudioViews();
                startAudioPlaybackTicker();
            }

            @Override
            public void onTranscribe(CommentAudio audio, NoteAudioView view) {
                transcribeAudioNote(audio, view);
            }

            @Override
            public void onTranscribeLongPress(final CommentAudio audio,
                                              final NoteAudioView view) {
                WhisperModels.showManagerDialog(NotesActivity.this,
                        () -> transcribeAudioNote(audio, view));
            }

            @Override
            public void onLongPress(CommentAudio audio, NoteAudioView view) {
                if (audio == null || audio.path == null) return;
                showItemMenu(new File(audio.path));
            }
        };
        searchInput = findViewById(R.id.notes_search_input);
        searchButton = findViewById(R.id.notes_search);
        searchButton.setOnClickListener(v -> {
            if (searchActive) closeSearch();
            else openSearch();
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!updatingSearchField) updateSearchFilter(s == null ? "" : s.toString());
            }
        });
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            setupImeAnimation();
        }
        handleNotesLaunchIntent(getIntent());
    }

    static final String ACTION_NEW_NOTE =
            "com.markoutte.textviewer.action.NEW_NOTE";
    static final String ACTION_NEW_CANVAS =
            "com.markoutte.textviewer.action.NEW_CANVAS";
    static final String ACTION_RECORD_AUDIO =
            "com.markoutte.textviewer.action.RECORD_AUDIO";
    static final String ACTION_TAKE_PHOTO =
            "com.markoutte.textviewer.action.TAKE_PHOTO";
    static final String ACTION_NEW_REMINDER =
            "com.markoutte.textviewer.action.NEW_REMINDER";

    private void handleNotesLaunchIntent(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra(EXTRA_START_AUDIO, false)) {
            intent.removeExtra(EXTRA_START_AUDIO);
            pendingAutoStartAudio = true;
            if (newAudioButton != null) newAudioButton.post(this::startAudioFromShortcut);
        }
        if (intent.getBooleanExtra(EXTRA_TAKE_PHOTO, false)) {
            intent.removeExtra(EXTRA_TAKE_PHOTO);
            if (newPhotoButton != null) newPhotoButton.post(this::takePhoto);
        }
        handleNotesShortcut(intent);
    }

    private boolean handleNotesShortcut(Intent intent) {
        if (!BuildConfig.NOTES_APP || intent == null) return false;
        String action = intent.getAction();
        if (!ACTION_NEW_NOTE.equals(action)
                && !ACTION_NEW_CANVAS.equals(action)
                && !ACTION_RECORD_AUDIO.equals(action)
                && !ACTION_TAKE_PHOTO.equals(action)
                && !ACTION_NEW_REMINDER.equals(action)) {
            return false;
        }
        intent.setAction(null);
        if (ACTION_NEW_NOTE.equals(action)) {
            createNewNote();
            return true;
        }
        if (ACTION_NEW_CANVAS.equals(action)) {
            createNewCanvas();
            return true;
        }
        if (ACTION_RECORD_AUDIO.equals(action)) {
            requestAudioShortcut();
            return true;
        }
        if (ACTION_TAKE_PHOTO.equals(action)) {
            requestPhotoShortcut();
            return true;
        }
        requestReminderShortcut();
        return true;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleNotesLaunchIntent(intent);
    }

    private void startAudioFromShortcut() {
        if (!pendingAutoStartAudio) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},
                    REQUEST_RECORD_AUDIO);
            return;
        }
        pendingAutoStartAudio = false;
        startAudioRecording();
    }

    static final String EXTRA_START_AUDIO =
            "com.markoutte.textviewer.extra.START_AUDIO";
    static final String EXTRA_TAKE_PHOTO =
            "com.markoutte.textviewer.extra.TAKE_PHOTO";

    protected void requestAudioShortcut() {
        pendingAutoStartAudio = true;
        if (newAudioButton != null) {
            newAudioButton.post(this::startAudioFromShortcut);
        }
    }

    protected void requestReminderShortcut() {
        if (newReminderButton != null) {
            newReminderButton.post(() -> {
                if (!isFinishing() && !isDestroyed()) showReminderDialog(null);
            });
        }
    }

    protected void requestPhotoShortcut() {
        if (newPhotoButton != null) {
            newPhotoButton.post(this::takePhoto);
        }
    }

    protected boolean isNotesSearchActive() {
        return searchActive;
    }

    @TargetApi(Build.VERSION_CODES.R)
    private void setupImeAnimation() {
        getWindow().setDecorFitsSystemWindows(false);
        View rootView = findViewById(R.id.home_root);
        if (rootView == null) rootView = findViewById(R.id.notes_root);
        if (rootView == null) return;
        rootView.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            systemBarBottomInset = bars.bottom;
            applyPillImeInset(insets.getInsets(WindowInsets.Type.ime()).bottom);
            return insets;
        });
        rootView.setWindowInsetsAnimationCallback(
                new WindowInsetsAnimation.Callback(
                        WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
                    @Override
                    public WindowInsetsAnimation.Bounds onStart(
                            WindowInsetsAnimation animation,
                            WindowInsetsAnimation.Bounds bounds) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                            imeAnimationActive = true;
                            imeAnimationStartMs = SystemClock.uptimeMillis();
                            imeAnimationDurationMs = animation.getDurationMillis();
                            imeAnimationSamples = 0;
                            AppLog.log("IME", "anim start duration="
                                    + imeAnimationDurationMs + "ms ime=" + lastImeBottom
                                    + " lift=" + Math.round(Math.max(0,
                                    lastImeBottom - systemBarBottomInset))
                                    + " frac=" + formatAnimValue(animation.getFraction())
                                    + " interp="
                                    + formatAnimValue(animation.getInterpolatedFraction()));
                        }
                        return bounds;
                    }

                    @Override
                    public WindowInsets onProgress(WindowInsets insets,
                                                   List<WindowInsetsAnimation> runningAnimations) {
                        int imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
                        if (imeAnimationActive && imeAnimationSamples < 80) {
                            WindowInsetsAnimation imeAnim = null;
                            for (WindowInsetsAnimation anim : runningAnimations) {
                                if ((anim.getTypeMask() & WindowInsets.Type.ime()) != 0) {
                                    imeAnim = anim;
                                    break;
                                }
                            }
                            long elapsed = Math.max(0L,
                                    SystemClock.uptimeMillis() - imeAnimationStartMs);
                            if (imeAnim != null) {
                                AppLog.log("IME", "progress t=" + elapsed + "ms"
                                        + " frac=" + formatAnimValue(imeAnim.getFraction())
                                        + " interp="
                                        + formatAnimValue(imeAnim.getInterpolatedFraction())
                                        + " ime=" + imeBottom
                                        + " lift=" + Math.round(Math.max(0,
                                        imeBottom - systemBarBottomInset)));
                            }
                            imeAnimationSamples++;
                        }
                        applyPillImeInset(imeBottom);
                        return insets;
                    }

                    @Override
                    public void onEnd(WindowInsetsAnimation animation) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) != 0
                                && imeAnimationActive) {
                            long elapsed = Math.max(0L,
                                    SystemClock.uptimeMillis() - imeAnimationStartMs);
                            AppLog.log("IME", "anim end t=" + elapsed + "ms"
                                    + " duration=" + imeAnimationDurationMs + "ms"
                                    + " frac=" + formatAnimValue(animation.getFraction())
                                    + " interp="
                                    + formatAnimValue(animation.getInterpolatedFraction())
                                    + " ime=" + lastImeBottom
                                    + " samples=" + imeAnimationSamples);
                            imeAnimationActive = false;
                        }
                    }
                });
    }

    private static String formatAnimValue(float value) {
        return String.format(Locale.US, "%.3f", value);
    }

    protected void onHostImeInset(int imeBottom, int systemBarBottom) {
    }

    private void applyPillImeInset(int imeBottom) {
        lastImeBottom = imeBottom;
        notesPillImeLift = -Math.max(0, imeBottom - systemBarBottomInset);
        applyNotesPillTranslation();
        onHostImeInset(imeBottom, systemBarBottomInset);
    }

    protected void setNotesPillSlide(float slideOffset) {
        notesPillSlideOffset = slideOffset;
        applyNotesPillTranslation();
    }

    private void applyNotesPillTranslation() {
        if (actionPill == null) return;
        actionPill.setTranslationY(notesPillImeLift + notesPillSlideOffset);
    }

    @Override
    public void onBackPressed() {
        if (searchActive) {
            closeSearch();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (root != null) {
            renderTree();
            ReminderScheduler.rescheduleAll(this);
        }
        if (chromeHidden) setChromeHidden(false);
        resetChromeScrollTracking();
        PillNotifications.registerActionPillUpdater(this,
                this::updateActionPillForNotification);
    }

    private void onNotesScrolled() {
        if (hostHandlesNotesScroll()) return;
        if (scroll == null) return;
        int y = scroll.getScrollY();
        int dy = y - lastChromeScrollY;
        lastChromeScrollY = y;
        if (suppressChromeScroll) return;
        if (searchActive) return;
        if (y <= dp(4)) {
            setChromeHidden(false);
            return;
        }
        int threshold = dp(6);
        if (dy > threshold) setChromeHidden(true);
        else if (dy < -threshold) setChromeHidden(false);
    }

    private void setChromeHidden(boolean hidden) {
        if (chromeHidden == hidden) return;
        chromeHidden = hidden;
        if (notesToolbar != null) {
            if (toolbarAnimator != null) toolbarAnimator.cancel();
            if (toolbarFullHeight <= 0 && notesToolbar.getHeight() > 0) {
                toolbarFullHeight = notesToolbar.getHeight();
            }
            int full = toolbarFullHeight > 0 ? toolbarFullHeight : dp(48);
            ViewGroup.LayoutParams params = notesToolbar.getLayoutParams();
            int start = params.height >= 0 ? params.height : (hidden ? notesToolbar.getHeight() : 0);
            if (!hidden) {
                notesToolbar.setVisibility(View.VISIBLE);
            }
            if (notesToolbarDivider != null) {
                notesToolbarDivider.setVisibility(hidden ? View.GONE : View.VISIBLE);
            }
            final int target = hidden ? 0 : full;
            toolbarAnimator = ValueAnimator.ofInt(start, target);
            toolbarAnimator.setDuration(180L);
            toolbarAnimator.addUpdateListener(animation -> {
                ViewGroup.LayoutParams lp = notesToolbar.getLayoutParams();
                lp.height = (Integer) animation.getAnimatedValue();
                notesToolbar.setLayoutParams(lp);
            });
            toolbarAnimator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (!chromeHidden) {
                        ViewGroup.LayoutParams lp = notesToolbar.getLayoutParams();
                        lp.height = toolbarFullHeight > 0
                                ? toolbarFullHeight : ViewGroup.LayoutParams.WRAP_CONTENT;
                        notesToolbar.setLayoutParams(lp);
                        notesToolbar.setVisibility(View.VISIBLE);
                    } else {
                        notesToolbar.setVisibility(View.GONE);
                    }
                }
            });
            toolbarAnimator.start();
        }
        if (actionPill != null) {
            actionPill.animate().cancel();
            if (hidden) {
                actionPill.animate().alpha(0f).setDuration(140L)
                        .withEndAction(() -> {
                            if (chromeHidden) actionPill.setVisibility(View.INVISIBLE);
                        }).start();
            } else {
                actionPill.setVisibility(View.VISIBLE);
                actionPill.animate().alpha(1f).setDuration(180L).start();
            }
        }
        updateActionPillForNotification();
    }

    private void resetChromeScrollTracking() {
        lastChromeScrollY = scroll == null ? 0 : scroll.getScrollY();
    }

    void onBeforePillNotification() {
        if (chromeHidden) setChromeHidden(false);
        if (actionPill != null) {
            actionPill.animate().cancel();
            actionPill.setVisibility(View.VISIBLE);
            actionPill.setAlpha(1f);
        }
    }

    protected void updateActionPillForNotification() {
        if (actionPill == null) return;
        boolean active = PillNotifications.isNotificationVisible();
        boolean owned = PillNotifications.isPillOwnedByNotification(actionPill);
        if (active && !owned) {
            actionPill.animate().cancel();
            actionPill.setVisibility(View.INVISIBLE);
            actionPill.setAlpha(1f);
        } else if (!active) {
            actionPill.animate().cancel();
            if (chromeHidden) {
                actionPill.setVisibility(View.INVISIBLE);
            } else {
                PillNotifications.showActionPillSmoothly(actionPill);
            }
        }
    }

    @Override
    protected void onPause() {
        PillNotifications.unregisterActionPillUpdater(this);
        persistNotesTreeState();
        if (audioRecorder != null && audioRecorder.isRecording()) {
            stopAudioRecording();
        }
        endAudioButtonDrag();
        audioPlayer.stop();
        audioHandler.removeCallbacks(audioPlaybackTicker);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        endAudioButtonDrag();
        if (audioRecorder != null) {
            audioRecorder.cancel();
            audioRecorder = null;
        }
        audioHandler.removeCallbacksAndMessages(null);
        audioPlayer.release();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_NOTIFICATIONS) return;
        if (requestCode != REQUEST_RECORD_AUDIO) return;
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted && pendingAutoStartAudio) {
            pendingAutoStartAudio = false;
            startAudioRecording();
        } else if (!granted) {
            pendingAutoStartAudio = false;
            PillNotifications.makeText(this, R.string.comment_audio_permission_denied,
                    PillNotifications.LENGTH_SHORT).show();
        } else {
            pendingAutoStartAudio = false;
        }
    }

    private void onAudioButtonPressed() {
        if (audioRecorder != null && audioRecorder.isRecording()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},
                    REQUEST_RECORD_AUDIO);
            return;
        }
        startAudioRecording();
    }

    private void startAudioRecording() {
        if (selectedFolder == null || !selectedFolder.isDirectory()) selectedFolder = root;
        File target = NoteStore.createUntitledAudio(this, selectedFolder);
        if (target == null) {
            PillNotifications.makeText(this, R.string.comment_audio_recording_failed,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        CommentAudioRecorder recorder = new CommentAudioRecorder();
        if (!recorder.start(target)) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            PillNotifications.makeText(this, R.string.comment_audio_recording_failed,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        audioPlayer.stop();
        audioRecorder = recorder;
        recordingFile = target;
        recordingSamples.clear();
        audioHandler.removeCallbacks(audioSampler);
        audioHandler.postDelayed(audioSampler, 60L);
        updateAudioRecordButton();
    }

    private void stopAudioRecording() {
        if (audioRecorder == null) return;
        audioHandler.removeCallbacks(audioSampler);
        CommentAudioRecorder recorder = audioRecorder;
        File file = recordingFile;
        if (recorder.isRecording()) recordingSamples.add(recorder.getMaxAmplitude());
        long duration = recorder.stop();
        audioRecorder = null;
        recordingFile = null;
        updateAudioRecordButton();
        if (duration >= 0 && file != null && file.isFile() && file.length() > 0) {
            String waveform = AudioWaveform.fromSamples(recordingSamples);
            recordingSamples.clear();
            if (!waveform.isEmpty()) AudioWaveform.writeSidecar(file, waveform);
            expandedFolders.add(canonical(selectedFolder));
            renderTree();
            PillNotifications.makeText(this, R.string.notes_audio_saved,
                    PillNotifications.LENGTH_SHORT).show();
        } else {
            recordingSamples.clear();
            if (file != null) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
            PillNotifications.makeText(this, R.string.comment_audio_recording_failed,
                    PillNotifications.LENGTH_SHORT).show();
            renderTree();
        }
    }

    private void vibrateAudioButton() {
        try {
            android.os.Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                android.os.VibratorManager manager =
                        (android.os.VibratorManager) getSystemService(
                                android.content.Context.VIBRATOR_MANAGER_SERVICE);
                vibrator = manager != null ? manager.getDefaultVibrator() : null;
            } else {
                //noinspection deprecation
                vibrator = (android.os.Vibrator) getSystemService(
                        android.content.Context.VIBRATOR_SERVICE);
            }
            if (vibrator == null || !vibrator.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(
                        40L, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                //noinspection deprecation
                vibrator.vibrate(40L);
            }
        } catch (Throwable ignored) {
            // Vibration is best effort and may be unavailable on this device.
        }
    }

    private void startAudioButtonDrag(View source, float rawX, float rawY) {
        if (audioButtonDragging || newAudioButton == null) return;
        int width = newAudioButton.getWidth();
        int height = newAudioButton.getHeight();
        if (width <= 0 || height <= 0) return;
        audioButtonDragging = true;
        audioDragStartRawX = rawX;
        audioDragStartRawY = rawY;
        audioButtonPulseDrawable = new AudioPulseDrawable(color(R.color.danger));
        audioButtonPulseDrawable.setScale(1.5f);
        audioButtonSignalTarget = 1.5f;
        newAudioButton.setBackground(audioButtonPulseDrawable);
        newAudioButton.setColorFilter(Color.WHITE);
        newAudioButton.setAlpha(1f);
        newAudioButton.setElevation(dp(12));
        newAudioButton.setTranslationX(0f);
        newAudioButton.setTranslationY(0f);
        newAudioButton.setPivotX(width / 2f);
        newAudioButton.setPivotY(height / 2f);
        newAudioButton.setScaleX(1f);
        newAudioButton.setScaleY(1f);
    }

    private void updateAudioButtonSignal(int amplitude) {
        if (!audioButtonDragging || audioButtonPulseDrawable == null) return;
        float normalized = Math.max(0f, Math.min(1f, amplitude / 32767f));
        float level = (float) Math.sqrt(normalized);
        float target = 1.5f + 1.5f * level;
        target = Math.max(1.5f, Math.min(3f, target));
        if (Math.abs(target - audioButtonSignalTarget) < 0.02f) return;
        audioButtonSignalTarget = target;
        if (audioButtonScaleAnimator != null) {
            audioButtonScaleAnimator.cancel();
            audioButtonScaleAnimator = null;
        }
        float from = audioButtonPulseDrawable.getScale();
        audioButtonScaleAnimator = ValueAnimator.ofFloat(from, target);
        audioButtonScaleAnimator.setDuration(150L);
        audioButtonScaleAnimator.setInterpolator(
                new android.view.animation.DecelerateInterpolator());
        audioButtonScaleAnimator.addUpdateListener(animation -> {
            if (audioButtonPulseDrawable != null) {
                audioButtonPulseDrawable.setScale((Float) animation.getAnimatedValue());
            }
        });
        audioButtonScaleAnimator.start();
    }

    private void updateAudioButtonDrag(float rawX, float rawY) {
        if (!audioButtonDragging || newAudioButton == null) return;
        newAudioButton.setTranslationX(rawX - audioDragStartRawX);
        newAudioButton.setTranslationY(rawY - audioDragStartRawY);
    }

    private void endAudioButtonDrag() {
        if (audioButtonScaleAnimator != null) {
            audioButtonScaleAnimator.cancel();
            audioButtonScaleAnimator = null;
        }
        audioButtonPulseDrawable = null;
        audioButtonSignalTarget = 1.5f;
        boolean wasDragging = audioButtonDragging;
        audioButtonDragging = false;
        if (newAudioButton != null) {
            newAudioButton.animate().cancel();
            newAudioButton.setScaleX(1f);
            newAudioButton.setScaleY(1f);
            newAudioButton.setTranslationX(0f);
            newAudioButton.setTranslationY(0f);
            newAudioButton.setElevation(0f);
            if (audioButtonIdleBackground != null) {
                newAudioButton.setBackground(audioButtonIdleBackground);
            }
            newAudioButton.setAlpha(1f);
            if (wasDragging) updateAudioRecordButton();
        }
    }

    private void updateAudioRecordButton() {
        if (newAudioButton == null) return;
        boolean recording = audioRecorder != null && audioRecorder.isRecording();
        newAudioButton.setColorFilter(color(recording ? R.color.danger : R.color.accent));
        newAudioButton.setAlpha(recording ? 0.75f : 1f);
        newAudioButton.setContentDescription(getString(recording
                ? R.string.comment_audio_stop : R.string.notes_new_audio));
    }

    private void bindResponsiveMaxWidth(final View row, final TextView name,
                                       final int reservedDp) {
        row.addOnLayoutChangeListener((v, left, top, right, bottom,
                                       oldLeft, oldTop, oldRight, oldBottom) -> {
            int width = right - left;
            if (width <= 0) return;
            int maxWidth = Math.max(dp(80), width - dp(reservedDp));
            if (name.getMaxWidth() != maxWidth) name.setMaxWidth(maxWidth);
        });
    }

    private void restoreNotesTreeState() {
        expandedFolders.clear();
        selectedFolder = root;
        if (root == null) return;
        String rootKey = canonical(root);
        expandedFolders.add(rootKey);
        SharedPreferences prefs = getSharedPreferences(NOTES_STATE_PREFS, MODE_PRIVATE);
        Set<String> saved = prefs.getStringSet(KEY_EXPANDED_FOLDERS, null);
        if (saved != null) {
            for (String path : saved) {
                if (path == null || path.isEmpty()) continue;
                File folder = new File(path);
                if (folder.isDirectory() && NoteStore.isInside(root, folder)) {
                    expandedFolders.add(canonical(folder));
                }
            }
        }
        String selectedPath = prefs.getString(KEY_SELECTED_FOLDER, "");
        if (selectedPath != null && !selectedPath.isEmpty()) {
            File folder = new File(selectedPath);
            if (folder.isDirectory() && NoteStore.isInside(root, folder)) {
                selectedFolder = folder;
                File current = folder;
                while (current != null && NoteStore.isInside(root, current)) {
                    expandedFolders.add(canonical(current));
                    if (canonical(current).equals(rootKey)) break;
                    current = current.getParentFile();
                }
            }
        }
    }

    private void persistNotesTreeState() {
        if (root == null) return;
        Set<String> source = searchActive && savedSelectedFolder != null
                ? savedExpandedFolders : expandedFolders;
        File targetFolder = searchActive && savedSelectedFolder != null
                ? savedSelectedFolder : selectedFolder;
        Set<String> valid = new HashSet<>();
        if (source != null) {
            for (String path : source) {
                if (path == null || path.isEmpty()) continue;
                File folder = new File(path);
                if (folder.isDirectory() && NoteStore.isInside(root, folder)) {
                    valid.add(canonical(folder));
                }
            }
        }
        if (valid.isEmpty()) valid.add(canonical(root));
        String selectedPath = targetFolder != null && targetFolder.isDirectory()
                && NoteStore.isInside(root, targetFolder)
                ? canonical(targetFolder) : canonical(root);
        getSharedPreferences(NOTES_STATE_PREFS, MODE_PRIVATE).edit()
                .putStringSet(KEY_EXPANDED_FOLDERS, valid)
                .putString(KEY_SELECTED_FOLDER, selectedPath)
                .apply();
    }

    private void renderTree() {
        if (!root.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            root.mkdirs();
        }
        if (selectedFolder == null || !selectedFolder.isDirectory()
                || !NoteStore.isInside(root, selectedFolder)) {
            selectedFolder = root;
        }
        if (!expandedFolders.contains(canonical(root))) expandedFolders.add(canonical(root));
        persistNotesTreeState();
        NoteStore.cleanupTrash(this);
        subtitle.setText(getString(R.string.notes_create_in, folderPath(selectedFolder)));
        audioViews.clear();
        audioPlayer.stop();
        audioHandler.removeCallbacks(audioPlaybackTicker);
        tree.removeAllViews();
        List<File> rootChildren = NoteStore.children(root);
        if (rootChildren.isEmpty()) {
            addEmptyView(R.string.notes_empty);
            addTrashFolderRow();
            return;
        }
        if (!searchQuery.isEmpty()) {
            int before = tree.getChildCount();
            addFilteredDirectoryChildren(root, 0);
            if (tree.getChildCount() == before) {
                addEmptyView(R.string.notes_search_empty);
            }
            return;
        }
        addDirectoryChildren(root, 0);
        addTrashFolderRow();
    }

    private void addEmptyView(int textRes) {
        TextView empty = new TextView(this);
        empty.setText(textRes);
        empty.setTextColor(color(R.color.text_secondary));
        empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, dp(40), 0, dp(40));
        tree.addView(empty, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addFilteredDirectoryChildren(File dir, int depth) {
        List<File> children = NoteStore.children(dir);
        for (File child : children) {
            if (child.isDirectory()) {
                String key = canonical(child);
                if (!matchingFolders.contains(key)) continue;
                addFolderRow(child, depth);
                if (expandedFolders.contains(key)) {
                    int before = tree.getChildCount();
                    addFilteredDirectoryChildren(child, depth + 1);
                    if (tree.getChildCount() > before) addFolderEndWave(child, depth);
                }
            } else if (NoteStore.isNoteLikeFile(child)
                    && matchingNotes.contains(canonical(child))) {
                addNoteRow(child);
            }
        }
    }

    private void animatePillChange(boolean opening, Runnable onStart, Runnable onEnd) {
        PillAnimation.animate(actionPill, opening, onStart, onEnd);
    }

    private void openSearch() {
        if (searchActive) return;
        searchActive = true;
        onSearchActiveChanged(true);
        savedExpandedFolders.clear();
        savedExpandedFolders.addAll(expandedFolders);
        savedSelectedFolder = selectedFolder;
        savedScrollY = scroll != null ? scroll.getScrollY() : 0;
        updatingSearchField = true;
        searchInput.setText("");
        updatingSearchField = false;
        searchQuery = "";
        matchingNotes.clear();
        matchingFolders.clear();
        animatePillChange(true, () -> {
            if (!searchActive) return;
            AppLog.log("IME", "show request at pill anim start");
            searchInput.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(
                    INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
            }
        }, null);
        newFolderButton.setVisibility(View.GONE);
        newNoteButton.setVisibility(View.GONE);
        if (newTranslationButton != null) newTranslationButton.setVisibility(View.GONE);
        if (newReminderButton != null) newReminderButton.setVisibility(View.GONE);
        newCanvasButton.setVisibility(View.GONE);
        newAudioButton.setVisibility(View.GONE);
        newPhotoButton.setVisibility(View.GONE);
        searchInput.setVisibility(View.VISIBLE);
        searchButton.setImageResource(R.drawable.ic_close);
        searchButton.setContentDescription(getString(R.string.search_close));
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) actionPill.getLayoutParams();
        params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        params.leftMargin = dp(8);
        params.rightMargin = dp(8);
        actionPill.setLayoutParams(params);
        actionPill.setPadding(dp(6), dp(6), dp(6), dp(6));
        searchButton.setPadding(dp(12), dp(12), dp(12), dp(12));
    }

    private void closeSearch() {
        if (!searchActive) return;
        searchActive = false;
        onSearchActiveChanged(false);
        updatingSearchField = true;
        searchInput.setText("");
        updatingSearchField = false;
        searchQuery = "";
        matchingNotes.clear();
        matchingFolders.clear();
        expandedFolders.clear();
        expandedFolders.addAll(savedExpandedFolders);
        if (savedSelectedFolder != null) selectedFolder = savedSelectedFolder;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            AppLog.log("IME", "hide request");
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
        searchInput.clearFocus();
        renderTree();
        animatePillChange(false, null, () -> {
            if (scroll != null) {
                suppressChromeScroll = true;
                scroll.scrollTo(0, savedScrollY);
                lastChromeScrollY = savedScrollY;
                scroll.post(() -> {
                    suppressChromeScroll = false;
                    lastChromeScrollY = scroll.getScrollY();
                });
            }
        });
        newFolderButton.setVisibility(View.VISIBLE);
        newNoteButton.setVisibility(View.VISIBLE);
        if (newTranslationButton != null) newTranslationButton.setVisibility(View.VISIBLE);
        if (newReminderButton != null) newReminderButton.setVisibility(View.VISIBLE);
        newCanvasButton.setVisibility(View.VISIBLE);
        newAudioButton.setVisibility(View.VISIBLE);
        newPhotoButton.setVisibility(View.VISIBLE);
        searchInput.setVisibility(View.GONE);
        searchButton.setImageResource(R.drawable.ic_search);
        searchButton.setContentDescription(getString(R.string.notes_search_hint));
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) actionPill.getLayoutParams();
        params.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        params.leftMargin = 0;
        params.rightMargin = 0;
        actionPill.setLayoutParams(params);
        actionPill.setPadding(dp(6), dp(6), dp(6), dp(6));
        searchButton.setPadding(dp(12), dp(12), dp(12), dp(12));
    }

    private void updateSearchFilter(String raw) {
        String query = raw == null ? "" : raw.trim();
        if (query.equals(searchQuery)) return;
        searchQuery = query;
        matchingNotes.clear();
        matchingFolders.clear();
        if (!searchQuery.isEmpty()) {
            collectSearchMatches(root, searchQuery.toLowerCase(Locale.ROOT));
        }
        renderTree();
    }

    private boolean collectSearchMatches(File dir, String lowerQuery) {
        boolean any = false;
        for (File child : NoteStore.children(dir)) {
            if (child.isDirectory()) {
                if (collectSearchMatches(child, lowerQuery)) {
                    String key = canonical(child);
                    matchingFolders.add(key);
                    expandedFolders.add(key);
                    any = true;
                }
            } else if (NoteStore.isNoteLikeFile(child) && noteMatchesQuery(child, lowerQuery)) {
                matchingNotes.add(canonical(child));
                any = true;
            }
        }
        return any;
    }

    private boolean noteMatchesQuery(File note, String lowerQuery) {
        if (NoteStore.displayName(note).toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        if (NoteStore.isAudioFile(note) || NoteStore.isImageFile(note)) return false;
        String content = NoteStore.read(note);
        if (NoteStore.isCanvasFile(note)) {
            content = content.replaceAll("(?s)<metadata[^>]*>.*?</metadata>", " ");
        } else if (NoteStore.isTranslationFile(note)) {
            String fallback = TranslationNote.defaultSourceLanguage();
            TranslationNote translation = TranslationNote.parse(content, fallback,
                    TranslationNote.defaultTargetLanguage(fallback));
            content = translation.sourceText + "\n" + translation.targetText
                    + "\n" + TranslationNote.languageName(translation.sourceLanguage)
                    + "\n" + TranslationNote.languageName(translation.targetLanguage);
        }
        return content.toLowerCase(Locale.ROOT).contains(lowerQuery);
    }

    private void addDirectoryChildren(File dir, int depth) {
        List<File> children = NoteStore.children(dir);
        for (File child : children) {
            if (child.isDirectory()) {
                addFolderRow(child, depth);
                if (expandedFolders.contains(canonical(child))) {
                    if (!NoteStore.children(child).isEmpty()) {
                        addDirectoryChildren(child, depth + 1);
                        addFolderEndWave(child, depth);
                    }
                }
            } else if (NoteStore.isNoteLikeFile(child)) {
                addNoteRow(child);
            }
        }
    }

    private void addFolderRow(final File folder, int depth) {
        boolean selected = canonical(selectedFolder).equals(canonical(folder));
        boolean expanded = expandedFolders.contains(canonical(folder));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(10), 0, dp(10), 0);
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                ripple, true)) {
            row.setBackgroundResource(ripple.resourceId);
        }
        row.setClickable(true);
        row.setFocusable(true);

        row.addView(createDepthBullets(depth + 1,
                color(selected ? R.color.accent : R.color.text_secondary), expanded));

        TextView name = new TextView(this);
        name.setText(folder.getName());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        name.setTextColor(color(selected ? R.color.accent : R.color.text_primary));
        name.setTypeface(Typeface.create(expanded || selected
                ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        if (expanded) {
            int screenWidth = WindowSize.width(this);
            name.setMaxWidth(Math.max(dp(80), screenWidth - dp(120)));
            row.addView(name, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            bindResponsiveMaxWidth(row, name, 120);
            WaveLineView wave = new WaveLineView(this,
                    color(selected ? R.color.accent : R.color.text_secondary));
            LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(
                    0, dp(24), 1f);
            waveParams.leftMargin = dp(8);
            row.addView(wave, waveParams);
        } else {
            row.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }

        row.setOnClickListener(v -> {
            String key = canonical(folder);
            if (expandedFolders.contains(key)) {
                expandedFolders.remove(key);
                if (selectedFolder != null
                        && NoteStore.isInside(folder, selectedFolder)) {
                    selectedFolder = root;
                }
            } else {
                expandedFolders.add(key);
                selectedFolder = folder;
            }
            renderTree();
        });
        row.setOnLongClickListener(v -> {
            showItemMenu(folder);
            return true;
        });
        tree.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private View createDepthBullets(int count, int textColor, boolean pointsDown) {
        DepthBulletsView view = new DepthBulletsView(this, count, textColor);
        view.setPointsDown(pointsDown);
        return view;
    }

    private void addFolderEndWave(final File folder, int depth) {
        boolean selected = canonical(selectedFolder).equals(canonical(folder));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(36));
        row.setPadding(dp(10), 0, dp(10), dp(2));
        row.setClickable(true);
        row.setFocusable(false);
        row.setContentDescription(getString(
                R.string.notes_collapse_folder, folder.getName()));
        int colorRes = selected ? R.color.accent : R.color.text_secondary;
        DepthBulletsView bullets = new DepthBulletsView(this, depth + 1,
                color(colorRes));
        bullets.setPointsUp(true);
        row.addView(bullets);
        WaveLineView wave = new WaveLineView(this, color(colorRes));
        row.addView(wave, new LinearLayout.LayoutParams(
                0, dp(24), 1f));
        row.setOnClickListener(v -> {
            expandedFolders.remove(canonical(folder));
            if (selectedFolder != null
                    && NoteStore.isInside(folder, selectedFolder)) {
                selectedFolder = root;
            }
            renderTree();
        });
        tree.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addNoteRow(final File note) {
        if (NoteStore.isReminderFile(note)) {
            addReminderCard(note);
            return;
        }
        if (NoteStore.isCanvasFile(note)) {
            addCanvasRow(note);
            return;
        }
        if (NoteStore.isAudioFile(note)) {
            addAudioRow(note);
            return;
        }
        if (NoteStore.isImageFile(note)) {
            addPhotoRow(note);
            return;
        }
        if (NoteStore.isTranslationFile(note)) {
            addTranslationRow(note);
            return;
        }
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackgroundResource(R.drawable.note_card_background);
        card.setMinimumHeight(dp(84));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        NotePreview preview = buildNotePreview(NoteStore.read(note),
                NoteStore.displayName(note));
        if (preview.title != null) {
            TextView title = new TextView(this);
            title.setText(preview.title);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setTextColor(color(R.color.text_primary));
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(title, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        TextView body = new TextView(this);
        body.setText(preview.body);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        body.setTextColor(color(R.color.text_secondary));
        body.setLineSpacing(0f, 1.12f);
        int maxLines = preview.title != null ? 2 : 3;
        body.setMaxLines(maxLines);
        body.setMinLines(maxLines);
        body.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (preview.title != null) bodyParams.topMargin = dp(3);
        card.addView(body, bodyParams);

        card.setOnClickListener(v -> {
            if (trashMode) showItemMenu(note);
            else openNote(note, false);
        });
        card.setOnLongClickListener(v -> {
            showItemMenu(note);
            return true;
        });
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(8);
        tree.addView(card, cardParams);
    }

    private void addTranslationRow(final File note) {
        String fallbackSource = TranslationNote.defaultSourceLanguage();
        TranslationNote translation = TranslationNote.parse(NoteStore.read(note),
                fallbackSource, TranslationNote.defaultTargetLanguage(fallbackSource));
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackgroundResource(R.drawable.note_card_background);
        card.setMinimumHeight(dp(84));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        String displayName = NoteStore.displayName(note);
        if (!displayName.isEmpty() && !isUntitledDefaultName(displayName)) {
            TextView title = new TextView(this);
            title.setText(displayName);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setTextColor(color(R.color.text_primary));
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(title, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        TextView direction = new TextView(this);
        direction.setText(TranslationNote.languageLabel(translation.sourceLanguage)
                + " → " + TranslationNote.languageLabel(translation.targetLanguage));
        direction.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        direction.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        direction.setTextColor(color(R.color.accent));
        LinearLayout.LayoutParams directionParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        directionParams.topMargin = dp(2);
        card.addView(direction, directionParams);

        TextView source = new TextView(this);
        source.setText(translation.sourceText.isEmpty()
                ? getString(R.string.translation_note_source_hint) : translation.sourceText);
        source.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        source.setTextColor(color(translation.sourceText.isEmpty()
                ? R.color.text_secondary : R.color.text_primary));
        source.setMaxLines(2);
        source.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams sourceParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sourceParams.topMargin = dp(6);
        card.addView(source, sourceParams);

        TextView target = new TextView(this);
        target.setText(translation.targetText.isEmpty()
                ? getString(R.string.translation_note_target_hint) : translation.targetText);
        target.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        target.setTextColor(color(R.color.text_secondary));
        target.setMaxLines(2);
        target.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams targetParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        targetParams.topMargin = dp(2);
        card.addView(target, targetParams);

        card.setOnClickListener(v -> {
            if (trashMode) showItemMenu(note);
            else openTranslationNote(note, false);
        });
        card.setOnLongClickListener(v -> {
            showItemMenu(note);
            return true;
        });
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(8);
        tree.addView(card, cardParams);
    }

    private void showReminderDialog(final File editFile) {
        final Reminder existing = editFile == null ? null : Reminder.parse(editFile);
        int year;
        int month;
        int day;
        int hour = 0;
        int minute = 0;
        boolean hasTime = false;
        Calendar now = Calendar.getInstance();
        year = now.get(Calendar.YEAR);
        month = now.get(Calendar.MONTH) + 1;
        day = now.get(Calendar.DAY_OF_MONTH);
        if (existing != null) {
            try {
                String[] dateParts = existing.date.split("-");
                if (dateParts.length == 3) {
                    year = Integer.parseInt(dateParts[0]);
                    month = Integer.parseInt(dateParts[1]);
                    day = Integer.parseInt(dateParts[2]);
                }
            } catch (Exception ignored) {
                // Keep today's date.
            }
            if (!existing.time.isEmpty()) {
                try {
                    String[] timeParts = existing.time.split(":");
                    if (timeParts.length == 2) {
                        hour = Integer.parseInt(timeParts[0]);
                        minute = Integer.parseInt(timeParts[1]);
                        hasTime = true;
                    }
                } catch (Exception ignored) {
                    hasTime = false;
                }
            }
        }
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(20), dp(20), 0);

        final EditText input = new EditText(this);
        input.setSingleLine(false);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setHorizontallyScrolling(false);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(3);
        input.setMaxLines(3);
        input.setLines(3);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackgroundResource(R.drawable.dialog_input_background);
        input.setHint(existing == null ? R.string.reminder_new_title
                : R.string.reminder_text_hint);
        if (existing != null) input.setText(existing.text);
        container.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final DrumDateTimePicker picker = new DrumDateTimePicker(this);
        picker.setDateTime(year, month, day, hasTime, hour, minute);
        LinearLayout.LayoutParams pickerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        pickerParams.topMargin = dp(12);
        container.addView(picker, pickerParams);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setView(container)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.reminder_today, null);
        if (existing != null) builder.setTitle(R.string.reminder_edit_title);
        final AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)
                    .setOnClickListener(v -> picker.setToday());
            dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String text = input.getText() == null
                            ? "" : input.getText().toString().trim();
                    if (text.isEmpty()) {
                        PillNotifications.makeText(NotesActivity.this, R.string.reminder_empty,
                                PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    String date = String.format(Locale.US, "%04d-%02d-%02d",
                            picker.getYear(), picker.getMonth(), picker.getDay());
                    String time = picker.hasTime()
                            ? String.format(Locale.US, "%02d:%02d",
                            picker.getHour(), picker.getMinute())
                            : "";
                    if (saveReminder(editFile, text, date, time)) {
                        dialog.dismiss();
                    }
                });
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        input.requestFocus();
    }

    private boolean saveReminder(File editFile, String text, String date, String time) {
        if (editFile != null) {
            Reminder existing = Reminder.parse(editFile);
            if (existing != null && existing.text.equals(text)
                    && existing.date.equals(date) && existing.time.equals(time)) {
                NoteStore.write(editFile, Reminder.content(text, date, time));
                ReminderScheduler.schedule(this, editFile);
                renderTree();
                return true;
            }
        }
        File parent = editFile != null ? editFile.getParentFile() : selectedFolder;
        if (parent == null || !parent.isDirectory() || NoteStore.isInTrash(this, parent)) {
            parent = root;
        }
        File created = NoteStore.createReminder(this, parent, text, date, time);
        if (created == null) {
            PillNotifications.makeText(this, R.string.reminder_save_failed,
                    PillNotifications.LENGTH_SHORT).show();
            return false;
        }
        if (editFile != null) {
            ReminderScheduler.cancel(this, editFile);
            NoteStore.delete(editFile);
        }
        ReminderScheduler.schedule(this, created);
        expandedFolders.add(canonical(parent));
        renderTree();
        requestNotificationPermissionIfNeeded();
        PillNotifications.makeText(this, editFile == null ? R.string.reminder_created
                : R.string.reminder_created, PillNotifications.LENGTH_SHORT).show();
        return true;
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
    }

    private void completeReminder(final File note) {
        if (note == null) return;
        ReminderScheduler.cancel(this, note);
        File moved = NoteStore.moveToTrash(this, note);
        if (moved != null) {
            PillNotifications.makeText(this, R.string.reminder_completed, PillNotifications.LENGTH_SHORT).show();
        }
        renderTree();
    }

    private void addReminderCard(final File note) {
        final Reminder reminder = Reminder.parse(note);
        if (reminder == null) return;
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackgroundResource(R.drawable.reminder_card_background);
        card.setMinimumHeight(dp(76));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        LinearLayout textBox = new LinearLayout(this);
        textBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(reminder.text);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setTextColor(color(R.color.reminder_text));
        title.setMaxLines(3);
        title.setEllipsize(TextUtils.TruncateAt.END);
        textBox.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView due = new TextView(this);
        due.setText(getString(R.string.reminder_due,
                Reminder.formatDueDisplay(reminder)));
        due.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        due.setTextColor(color(R.color.reminder_text));
        due.setAlpha(0.78f);
        LinearLayout.LayoutParams dueParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        dueParams.topMargin = dp(4);
        textBox.addView(due, dueParams);
        card.addView(textBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!trashMode) {
            TextView complete = new TextView(this);
            complete.setText(R.string.reminder_complete);
            complete.setTextColor(color(R.color.reminder_text));
            complete.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            complete.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            complete.setGravity(Gravity.CENTER);
            complete.setPadding(dp(12), dp(8), dp(12), dp(8));
            complete.setBackgroundResource(R.drawable.reminder_complete_button);
            complete.setClickable(true);
            complete.setOnClickListener(v -> completeReminder(note));
            LinearLayout.LayoutParams completeParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            completeParams.leftMargin = dp(10);
            card.addView(complete, completeParams);
            card.setOnClickListener(v -> showReminderDialog(note));
        } else {
            card.setOnClickListener(v -> showItemMenu(note));
        }
        card.setOnLongClickListener(v -> {
            showItemMenu(note);
            return true;
        });
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(8);
        tree.addView(card, cardParams);
    }

    private void addTrashFolderRow() {
        final boolean expanded = trashExpanded;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        row.setPadding(dp(10), 0, dp(10), 0);
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                ripple, true)) {
            row.setBackgroundResource(ripple.resourceId);
        }
        row.setClickable(true);
        row.setFocusable(true);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_delete);
        icon.setColorFilter(color(expanded ? R.color.danger : R.color.text_secondary));
        row.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView name = new TextView(this);
        name.setText(R.string.trash_title);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        name.setTextColor(color(expanded ? R.color.danger : R.color.text_primary));
        name.setTypeface(Typeface.create(expanded ? "sans-serif-medium" : "sans-serif",
                Typeface.NORMAL));
        name.setSingleLine(true);
        LinearLayout.LayoutParams nameParams;
        if (expanded) {
            int screenWidth = WindowSize.width(this);
            name.setMaxWidth(Math.max(dp(80), screenWidth - dp(120)));
            nameParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            nameParams.leftMargin = dp(10);
            row.addView(name, nameParams);
            bindResponsiveMaxWidth(row, name, 120);
            WaveLineView wave = new WaveLineView(this, color(R.color.danger));
            LinearLayout.LayoutParams waveParams = new LinearLayout.LayoutParams(
                    0, dp(24), 1f);
            waveParams.leftMargin = dp(8);
            row.addView(wave, waveParams);
        } else {
            nameParams = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nameParams.leftMargin = dp(10);
            row.addView(name, nameParams);
        }
        row.setOnClickListener(v -> {
            trashExpanded = !trashExpanded;
            renderTree();
        });
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(8);
        tree.addView(row, rowParams);
        if (!expanded) return;
        List<File> items = NoteStore.listTrash(this);
        if (items.isEmpty()) {
            addEmptyView(R.string.trash_empty);
            return;
        }
        boolean previous = trashMode;
        trashMode = true;
        try {
            for (File item : items) {
                if (item.isDirectory()) addTrashFolderCard(item);
                else addNoteRow(item);
            }
        } finally {
            trashMode = previous;
        }
    }

    private void addTrashFolderCard(final File folder) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackgroundResource(R.drawable.note_card_background);
        card.setMinimumHeight(dp(56));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_folder);
        icon.setColorFilter(color(R.color.text_secondary));
        card.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView name = new TextView(this);
        name.setText(NoteStore.displayName(folder));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        name.setTextColor(color(R.color.text_primary));
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameParams.leftMargin = dp(10);
        card.addView(name, nameParams);
        card.setOnClickListener(v -> showItemMenu(folder));
        card.setOnLongClickListener(v -> {
            showItemMenu(folder);
            return true;
        });
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(8);
        tree.addView(card, cardParams);
    }

    private void takePhoto() {
        if (audioRecorder != null && audioRecorder.isRecording()) {
            stopAudioRecording();
        }
        audioPlayer.stop();
        if (selectedFolder == null || !selectedFolder.isDirectory()) selectedFolder = root;
        File cacheDir = new File(getCacheDir(), "note_photos");
        if (!cacheDir.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            cacheDir.mkdirs();
        }
        File temp = new File(cacheDir, "photo-" + System.currentTimeMillis()
                + "-" + System.nanoTime() + ".jpg");
        Uri uri = NotesPhotoProvider.uriForFile(temp);
        Intent capture = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        capture.putExtra(MediaStore.EXTRA_OUTPUT, uri);
        capture.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        capture.setClipData(ClipData.newUri(getContentResolver(), "photo", uri));
        pendingPhotoTemp = temp;
        pendingPhotoFolder = selectedFolder;
        try {
            startActivityForResult(capture, REQUEST_TAKE_PHOTO);
        } catch (Exception e) {
            pendingPhotoTemp = null;
            pendingPhotoFolder = null;
            PillNotifications.makeText(this, R.string.notes_photo_failed, PillNotifications.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_IMPORT_NOTES) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                importNotesArchive(data.getData());
            }
            return;
        }
        if (requestCode != REQUEST_TAKE_PHOTO) return;
        File temp = pendingPhotoTemp;
        File folder = pendingPhotoFolder;
        pendingPhotoTemp = null;
        pendingPhotoFolder = null;
        if (folder == null || !folder.isDirectory()) folder = root;
        File saved = null;
        if (resultCode == RESULT_OK) {
            if (temp != null && temp.isFile() && temp.length() > 0) {
                File target = NoteStore.createUntitledPhoto(this, folder);
                if (target != null && copyPhoto(temp, target)) saved = target;
            } else if (data != null && data.getExtras() != null) {
                Object extra = data.getExtras().get("data");
                if (extra instanceof Bitmap) {
                    File target = NoteStore.createUntitledPhoto(this, folder);
                    if (target != null) {
                        try (FileOutputStream out = new FileOutputStream(target)) {
                            if (((Bitmap) extra).compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                                out.flush();
                                saved = target;
                            }
                        } catch (Exception ignored) {
                            // Reported below.
                        }
                    }
                }
            }
        }
        if (temp != null) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
        if (saved != null) {
            expandedFolders.add(canonical(folder));
            renderTree();
            PillNotifications.makeText(this, R.string.notes_photo_saved, PillNotifications.LENGTH_SHORT).show();
        } else if (resultCode == RESULT_OK) {
            PillNotifications.makeText(this, R.string.notes_photo_failed, PillNotifications.LENGTH_SHORT).show();
        }
    }

    private static boolean copyPhoto(File source, File target) {
        if (source.renameTo(target)) return true;
        try (FileInputStream in = new FileInputStream(source);
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            out.flush();
            return true;
        } catch (Exception ignored) {
            //noinspection ResultOfMethodCallIgnored
            target.delete();
            return false;
        }
    }

    private void addPhotoRow(final File note) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackgroundResource(R.drawable.note_card_background);
        card.setMinimumHeight(dp(168));
        card.setPadding(dp(8), dp(8), dp(8), dp(8));

        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Bitmap bitmap = decodeSampledBitmap(note, dp(480), dp(320));
        if (bitmap != null) image.setImageBitmap(bitmap);
        card.addView(image, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(152)));

        card.setOnClickListener(v -> {
            if (trashMode) showItemMenu(note);
            else openImageNote(note);
        });
        card.setOnLongClickListener(v -> {
            showItemMenu(note);
            return true;
        });
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(8);
        tree.addView(card, cardParams);
    }

    private static Bitmap decodeSampledBitmap(File file, int reqWidth, int reqHeight) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), options);
        if (options.outWidth <= 0 || options.outHeight <= 0) return null;
        int sample = 1;
        while (options.outWidth / sample > reqWidth * 2
                || options.outHeight / sample > reqHeight * 2) {
            sample *= 2;
        }
        options.inJustDecodeBounds = false;
        options.inSampleSize = sample;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    private void openImageNote(File note) {
        Intent intent = new Intent(this, ViewerActivity.class);
        intent.setAction(Intent.ACTION_VIEW);
        intent.putExtra(ViewerActivity.EXTRA_LOCAL_PATH, note.getAbsolutePath());
        startActivity(intent);
    }

    private void addAudioRow(final File note) {
        String waveform = AudioWaveform.resolveCached(note);
        final CommentAudio audio = new CommentAudio(0L, 0L, note.getAbsolutePath(),
                audioDuration(note), waveform, note.lastModified());
        final NoteAudioView view = new NoteAudioView(this, audio, audioNoteListener);
        view.setTranscribing(transcribingAudioPaths.contains(audio.path));
        audioViews.put(audio, view);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        params.bottomMargin = dp(8);
        tree.addView(view, params);
        refreshAudioViews();
        if (waveform.isEmpty()) {
            AudioWaveform.resolveAsync(note, resolved -> {
                if (resolved == null || resolved.isEmpty()) return;
                audio.waveform = resolved;
                if (view.getParent() != null) view.setWaveform(resolved);
            });
        }
    }

    private long audioDuration(File file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(file.getAbsolutePath());
            String value = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (value != null) return Long.parseLong(value);
        } catch (Exception ignored) {
            // Duration is optional for the card.
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
                // Ignore release failures.
            }
        }
        return 0L;
    }

    private void transcribeAudioNote(final CommentAudio audio, final NoteAudioView view) {
        if (audio == null || audio.path == null) return;
        final File audioFile = new File(audio.path);
        if (!audioFile.isFile() || transcribingAudioPaths.contains(audio.path)) return;
        if (!WhisperModels.hasSeenFirstUse(this)) {
            WhisperModels.promptFirstUse(this, () -> {
                if (isFinishing() || isDestroyed()) return;
                transcribeAudioNote(audio, view);
            });
            return;
        }
        if (!transcribingAudioPaths.add(audio.path)) return;
        if (view != null) view.setTranscribing(true);
        PillNotifications.makeText(this, R.string.comment_audio_transcribing, PillNotifications.LENGTH_SHORT).show();
        LocalWhisper.transcribeAsync(this, audio.path, new LocalWhisper.Callback() {
            @Override
            public void onResult(String text) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    transcribingAudioPaths.remove(audio.path);
                    NoteAudioView current = audioViews.get(audio);
                    if (current != null) current.setTranscribing(false);
                    String transcript = text == null ? "" : text.trim();
                    if (transcript.isEmpty()) {
                        PillNotifications.makeText(NotesActivity.this,
                                R.string.comment_audio_transcribe_empty,
                                PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    File folder = audioFile.getParentFile();
                    if (folder == null) folder = root;
                    File created = NoteStore.createNote(NotesActivity.this,
                            folder, transcript);
                    if (created == null) {
                        PillNotifications.makeText(NotesActivity.this,
                                R.string.notes_create_failed, PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    NoteStore.write(created, transcript + "\n");
                    expandedFolders.add(canonical(folder));
                    renderTree();
                    PillNotifications.makeText(NotesActivity.this,
                            R.string.notes_transcription_created,
                            PillNotifications.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    transcribingAudioPaths.remove(audio.path);
                    NoteAudioView current = audioViews.get(audio);
                    if (current != null) current.setTranscribing(false);
                    String error = getString(R.string.comment_audio_transcribe_failed);
                    if (message != null && !message.trim().isEmpty()) {
                        error += ": " + message;
                    }
                    PillNotifications.makeText(NotesActivity.this, error, PillNotifications.LENGTH_LONG).show();
                });
            }
        });
    }

    private void startAudioPlaybackTicker() {
        audioHandler.removeCallbacks(audioPlaybackTicker);
        audioHandler.post(audioPlaybackTicker);
    }

    private void refreshAudioViews() {
        for (Map.Entry<CommentAudio, NoteAudioView> entry : audioViews.entrySet()) {
            CommentAudio audio = entry.getKey();
            NoteAudioView view = entry.getValue();
            boolean current = audioPlayer.isCurrent(audio.path);
            boolean playing = current && audioPlayer.isPlaying(audio.path);
            float progress = current ? audioPlayer.getProgress() : 0f;
            view.setPlaybackState(playing, progress);
        }
    }

    private void addCanvasRow(final File note) {
        LinearLayout card = new SquareCardLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setClickable(true);
        card.setFocusable(true);
        card.setBackgroundResource(R.drawable.note_card_background);
        card.setPadding(dp(8), dp(8), dp(8), dp(8));

        InfiniteCanvasView preview = new InfiniteCanvasView(this);
        preview.setPreviewMode(true);
        preview.restoreFromSvg(NoteStore.read(note));
        card.addView(preview, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        card.setOnClickListener(v -> {
            if (trashMode) showItemMenu(note);
            else openCanvas(note);
        });
        card.setOnLongClickListener(v -> {
            showItemMenu(note);
            return true;
        });
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(8);
        tree.addView(card, cardParams);
    }

    /** Full-width drawing card whose height matches its width. */
    private static final class SquareCardLayout extends LinearLayout {
        SquareCardLayout(Context context) {
            super(context);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int widthMode = MeasureSpec.getMode(widthMeasureSpec);
            if (widthMode == MeasureSpec.UNSPECIFIED) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                return;
            }
            int side = MeasureSpec.getSize(widthMeasureSpec);
            super.onMeasure(widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY));
        }
    }

    private static final class NotePreview {
        final String title;
        final String body;

        NotePreview(String title, String body) {
            this.title = title;
            this.body = body;
        }
    }

    private NotePreview buildNotePreview(String markdown, String displayName) {
        String source = markdown == null ? "" : markdown
                .replace("\r\n", "\n").replace('\r', '\n');
        String[] rawLines = source.split("\n", -1);
        String name = displayName == null ? "" : displayName.trim();
        String title = name.isEmpty() || isUntitledDefaultName(name) ? null : name;
        StringBuilder body = new StringBuilder();
        for (String raw : rawLines) {
            String trimmed = raw == null ? "" : raw.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.equals("---") || trimmed.equals("***") || trimmed.equals("___")) {
                continue;
            }
            if (trimmed.startsWith("```")) continue;
            if (isTableSeparatorLine(trimmed)) continue;
            String line = cleanPreviewLine(trimmed).replace('|', ' ').trim();
            if (line.isEmpty()) continue;
            if (title != null && body.length() == 0 && line.equalsIgnoreCase(title)) {
                continue;
            }
            if (body.length() > 0) body.append(' ');
            body.append(line);
            if (body.length() >= 600) break;
        }
        if (body.length() == 0 && title == null) {
            String fallback = cleanInlineMarkdown(name);
            if (!fallback.isEmpty()) body.append(fallback);
        }
        return new NotePreview(title, body.toString());
    }

    private static boolean isTableSeparatorLine(String line) {
        if (line == null || line.indexOf('-') < 0) return false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c != '|' && c != '-' && c != ':' && c != ' '
                    && c != '\t' && c != '+') {
                return false;
            }
        }
        return true;
    }

    private boolean isUntitledDefaultName(String name) {
        if (name == null) return false;
        String prefix = getString(R.string.notes_untitled, "").trim();
        if (prefix.isEmpty() || !name.startsWith(prefix)) return false;
        String tail = name.substring(prefix.length()).trim();
        if (tail.isEmpty()) return true;
        boolean digitsOnly = true;
        for (int i = 0; i < tail.length(); i++) {
            if (!Character.isDigit(tail.charAt(i))) {
                digitsOnly = false;
                break;
            }
        }
        if (digitsOnly) return true;
        return tail.matches("\\d{4}-\\d{2}-\\d{2} \\d{2}-\\d{2}-\\d{2}"
                + "( \\(\\d+\\))?");
    }

    private static String extractHeading(String line) {
        int hashes = 0;
        while (hashes < line.length() && line.charAt(hashes) == '#') hashes++;
        if (hashes < 1 || hashes > 6) return null;
        if (hashes >= line.length() || !Character.isWhitespace(line.charAt(hashes))) return null;
        String heading = line.substring(hashes).trim();
        while (heading.endsWith("#")) {
            heading = heading.substring(0, heading.length() - 1).trim();
        }
        return heading;
    }

    private static String cleanPreviewLine(String line) {
        String cleaned = line;
        while (cleaned.startsWith(">")) cleaned = cleaned.substring(1).trim();
        if (cleaned.startsWith("#")) cleaned = cleaned.replaceFirst("^#{1,6}\\s*", "");
        cleaned = cleaned.replaceFirst("^(?:[-*+]|\\d+\\.)\\s+", "");
        cleaned = cleaned.replaceFirst("^\\[[ xX]\\]\\s*", "");
        return cleanInlineMarkdown(cleaned);
    }

    private static String cleanInlineMarkdown(String text) {
        if (text == null) return "";
        String cleaned = text;
        cleaned = cleaned.replaceAll("!\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        cleaned = cleaned.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
        cleaned = cleaned.replaceAll("`([^`]*)`", "$1");
        cleaned = cleaned.replaceAll("(\\*\\*|__)(.*?)\\1", "$2");
        cleaned = cleaned.replaceAll("(\\*|_)(.*?)\\1", "$2");
        cleaned = cleaned.replaceAll("~~(.*?)~~", "$1");
        cleaned = cleaned.replaceAll("<[^>]+>", "");
        cleaned = cleaned.replace("&nbsp;", " ");
        return cleaned.replaceAll("\\s+", " ").trim();
    }

    private void pickNotesArchive() {
        if (notesImporting) return;
        AppLog.log("NOTES", "import picker opened");
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/zip", "application/x-zip-compressed",
                "application/x-zip", "application/octet-stream"
        });
        try {
            startActivityForResult(intent, REQUEST_IMPORT_NOTES);
        } catch (Exception e) {
            AppLog.log("NOTES", "import picker failed: " + e);
            PillNotifications.makeText(this, R.string.notes_import_failed,
                    PillNotifications.LENGTH_SHORT).show();
        }
    }

    private void importNotesArchive(final Uri uri) {
        if (notesImporting || uri == null) return;
        notesImporting = true;
        if (notesImportButton != null) notesImportButton.setEnabled(false);
        AppLog.log("NOTES", "import start uri=" + uri);
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // Temporary read grant is enough for this import.
        }
        final Context app = getApplicationContext();
        AppExecutors.io().execute(() -> {
            NotesImporter.Result result = null;
            try {
                result = NotesImporter.importArchive(app, uri);
            } catch (Exception e) {
                AppLog.log("NOTES", "import failed: " + e);
            }
            final NotesImporter.Result finalResult = result;
            runOnUiThread(() -> {
                notesImporting = false;
                if (notesImportButton != null) notesImportButton.setEnabled(true);
                if (isFinishing() || isDestroyed()) return;
                if (finalResult == null || !finalResult.success) {
                    AppLog.log("NOTES", "import result failed uri=" + uri);
                    PillNotifications.makeText(this, R.string.notes_import_failed,
                            PillNotifications.LENGTH_SHORT).show();
                    return;
                }
                AppLog.log("NOTES", "import result files=" + finalResult.files
                        + " folders=" + finalResult.folders
                        + " skipped=" + finalResult.skipped + " uri=" + uri);
                if (finalResult.total() == 0) {
                    PillNotifications.makeText(this, R.string.notes_import_empty,
                            PillNotifications.LENGTH_SHORT).show();
                    return;
                }
                if (searchActive) closeSearch();
                selectedFolder = root;
                if (root != null) expandedFolders.add(canonical(root));
                renderTree();
                ReminderScheduler.rescheduleAll(this);
                PillNotifications.makeText(this, getString(R.string.notes_import_done,
                        finalResult.total()), PillNotifications.LENGTH_SHORT).show();
            });
        });
    }

    private void exportNotes(View exportButton) {
        if (root == null) return;
        exportButton.setEnabled(false);
        final File notesRoot = root;
        AppExecutors.io().execute(() -> {
            File zipFile = null;
            boolean success = false;
            try {
                File exportDir = new File(getCacheDir(), "notes_export");
                if (!exportDir.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    exportDir.mkdirs();
                }
                File[] oldFiles = exportDir.listFiles();
                if (oldFiles != null) {
                    for (File old : oldFiles) {
                        if (old.isFile()) {
                            //noinspection ResultOfMethodCallIgnored
                            old.delete();
                        }
                    }
                }
                String stamp = new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US)
                        .format(new Date());
                String fileName = getString(R.string.notes_export_title)
                        + " (" + stamp + ").zip";
                zipFile = new File(exportDir, fileName);
                zipNotes(notesRoot, zipFile);
                success = zipFile.isFile();
            } catch (Exception e) {
                AppLog.log("NOTES", "export failed: " + e);
            }
            final boolean ok = success;
            final File result = zipFile;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                exportButton.setEnabled(true);
                if (!ok || result == null) {
                    PillNotifications.makeText(this, R.string.notes_export_failed,
                            PillNotifications.LENGTH_SHORT).show();
                    return;
                }
                shareNotesArchive(result);
            });
        });
    }

    private static void zipNotes(File rootDir, File zipFile) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(
                new BufferedOutputStream(new FileOutputStream(zipFile)))) {
            zipNotesDirectory(rootDir, "", zip);
        }
    }

    private static void zipNotesDirectory(File dir, String prefix,
                                          ZipOutputStream zip) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) return;
        Arrays.sort(files, (left, right) ->
                left.getName().compareToIgnoreCase(right.getName()));
        byte[] buffer = new byte[8192];
        Set<String> usedNames = new HashSet<>();
        for (File file : files) {
            if (file.getName().startsWith(".")) continue;
            String entryName = prefix + file.getName();
            if (file.isDirectory()) {
                zip.putNextEntry(new ZipEntry(entryName + "/"));
                zip.closeEntry();
                zipNotesDirectory(file, entryName + "/", zip);
            } else if (NoteStore.isNoteLikeFile(file)) {
                String baseName = NoteStore.displayName(file);
                String ext = NoteStore.isTranslationFile(file) ? NoteStore.TRANSLATION_EXTENSION
                        : (NoteStore.isCanvasFile(file) ? ".svg"
                        : (NoteStore.isAudioFile(file) ? ".m4a"
                        : (NoteStore.isImageFile(file) ? ".jpg"
                        : (NoteStore.isReminderFile(file) ? Reminder.EXTENSION : ".md"))));
                String visibleName = baseName + ext;
                int suffix = 2;
                while (!usedNames.add(visibleName.toLowerCase(Locale.ROOT))) {
                    visibleName = baseName + " (" + suffix + ")" + ext;
                    suffix++;
                }
                entryName = prefix + visibleName;
                zip.putNextEntry(new ZipEntry(entryName));
                try (FileInputStream in = new FileInputStream(file)) {
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        zip.write(buffer, 0, read);
                    }
                }
                zip.closeEntry();
            }
        }
    }

    private void shareNotesArchive(File zipFile) {
        Uri uri = NotesExportProvider.uriForFile(zipFile);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("application/zip");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, zipFile.getName());
        send.putExtra(Intent.EXTRA_TITLE, zipFile.getName());
        send.setClipData(ClipData.newUri(getContentResolver(), zipFile.getName(), uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent save = new Intent(this, SaveNotesExportActivity.class);
        save.setData(uri);
        save.putExtra(Intent.EXTRA_TITLE, zipFile.getName());
        Intent saveAndClear = new Intent(save);
        saveAndClear.putExtra(SaveNotesExportActivity.EXTRA_CLEAR_NOTES, true);
        try {
            Intent chooser = Intent.createChooser(send,
                    getString(R.string.notes_export_chooser));
            if (Build.VERSION.SDK_INT >= 34) {
                addSaveChooserAction(chooser, save, R.string.notes_export_save,
                        R.drawable.ic_save, 7001);
                addSaveChooserAction(chooser, saveAndClear,
                        R.string.notes_export_save_clear,
                        R.drawable.ic_delete, 7002);
            } else {
                LabeledIntent labeledSave = new LabeledIntent(save, getPackageName(),
                        R.string.notes_export_save, R.drawable.ic_save);
                LabeledIntent labeledClear = new LabeledIntent(saveAndClear,
                        getPackageName(), R.string.notes_export_save_clear,
                        R.drawable.ic_delete);
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS,
                        new Intent[]{labeledSave, labeledClear});
            }
            startActivity(chooser);
        } catch (Exception e) {
            PillNotifications.makeText(this, R.string.notes_export_failed,
                    PillNotifications.LENGTH_SHORT).show();
        }
    }

    @TargetApi(34)
    protected void addSaveChooserAction(Intent chooser, Intent save,
                                        int labelRes, int iconRes, int requestCode) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getActivity(this, requestCode, save, flags);
        ChooserAction action = new ChooserAction.Builder(
                Icon.createWithResource(this, iconRes),
                getString(labelRes),
                pending).build();
        android.os.Parcelable[] existing = chooser.getParcelableArrayExtra(
                Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS);
        ChooserAction[] actions;
        if (existing == null) {
            actions = new ChooserAction[1];
        } else {
            actions = new ChooserAction[existing.length + 1];
            for (int i = 0; i < existing.length; i++) {
                actions[i] = (ChooserAction) existing[i];
            }
        }
        actions[actions.length - 1] = action;
        chooser.putExtra(Intent.EXTRA_CHOOSER_CUSTOM_ACTIONS, actions);
    }

    private void createNewCanvas() {
        if (selectedFolder == null || !selectedFolder.isDirectory()) selectedFolder = root;
        File created = NoteStore.createUntitledCanvas(this, selectedFolder);
        if (created == null) {
            PillNotifications.makeText(this, R.string.notes_create_failed, PillNotifications.LENGTH_SHORT).show();
            return;
        }
        expandedFolders.add(canonical(selectedFolder));
        renderTree();
        openCanvas(created);
    }

    private void openCanvas(File canvasFile) {
        Intent intent = new Intent(this, CanvasActivity.class);
        intent.putExtra(CanvasActivity.EXTRA_CANVAS_PATH, canvasFile.getAbsolutePath());
        startActivity(intent);
    }

    private void openNote(File note, boolean isNew) {
        Intent intent = new Intent(this, NoteEditorActivity.class);
        intent.putExtra(NoteEditorActivity.EXTRA_NOTE_PATH, note.getAbsolutePath());
        if (isNew) intent.putExtra(NoteEditorActivity.EXTRA_NEW_NOTE, true);
        startActivity(intent);
    }

    private void createNewTranslation() {
        if (selectedFolder == null || !selectedFolder.isDirectory()) selectedFolder = root;
        String sourceLanguage = TranslationNote.defaultSourceLanguage();
        String targetLanguage = TranslationNote.defaultTargetLanguage(sourceLanguage);
        File created = NoteStore.createUntitledTranslation(this, selectedFolder,
                sourceLanguage, targetLanguage);
        if (created == null) {
            PillNotifications.makeText(this, R.string.notes_create_failed,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        expandedFolders.add(canonical(selectedFolder));
        renderTree();
        openTranslationNote(created, true);
    }

    private void openTranslationNote(File note, boolean isNew) {
        Intent intent = new Intent(this, TranslationNoteActivity.class);
        intent.putExtra(TranslationNoteActivity.EXTRA_NOTE_PATH, note.getAbsolutePath());
        if (isNew) intent.putExtra(TranslationNoteActivity.EXTRA_NEW_NOTE, true);
        startActivity(intent);
    }

    private void createNewNote() {
        if (selectedFolder == null || !selectedFolder.isDirectory()) selectedFolder = root;
        File created = NoteStore.createUntitledNote(this, selectedFolder);
        if (created == null) {
            PillNotifications.makeText(this, R.string.notes_create_failed, PillNotifications.LENGTH_SHORT).show();
            return;
        }
        expandedFolders.add(canonical(selectedFolder));
        renderTree();
        openNote(created, true);
    }

    private void promptCreate(final boolean folder) {
        if (selectedFolder == null || !selectedFolder.isDirectory()) selectedFolder = root;
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setHint(folder ? R.string.notes_folder_name_hint
                : R.string.notes_note_name_hint);
        input.setText(folder ? getString(R.string.notes_default_folder)
                : getString(R.string.notes_default_note));
        input.selectAll();
        FrameLayout wrapper = new FrameLayout(this);
        int pad = dp(20);
        wrapper.setPadding(pad, dp(6), pad, 0);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(folder ? R.string.notes_new_folder : R.string.notes_new_note)
                .setView(wrapper)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = input.getText() == null ? "" : input.getText().toString();
                    if (name.trim().isEmpty()) {
                        dialog.dismiss();
                        return;
                    }
                    File created;
                    if (folder) {
                        created = NoteStore.createFolder(this, selectedFolder, name);
                    } else {
                        created = NoteStore.createNote(this, selectedFolder, name);
                    }
                    if (created == null) {
                        PillNotifications.makeText(this, R.string.notes_create_failed,
                                PillNotifications.LENGTH_SHORT).show();
                        return;
                    }
                    dialog.dismiss();
                    if (folder) {
                        selectedFolder = created;
                        expandedFolders.add(canonical(selectedFolder));
                        renderTree();
                    } else {
                        expandedFolders.add(canonical(selectedFolder));
                        renderTree();
                        openNote(created, true);
                    }
                }));
        dialog.getWindow();
        dialog.setOnDismissListener(d -> {});
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        input.requestFocus();
    }

    private static final class CardMenuItem {
        final int labelRes;
        final int iconRes;
        final int colorRes;
        final Runnable action;

        CardMenuItem(int labelRes, int iconRes, int colorRes, Runnable action) {
            this.labelRes = labelRes;
            this.iconRes = iconRes;
            this.colorRes = colorRes;
            this.action = action;
        }
    }

    private void showItemMenu(final File file) {
        if (file == null) return;
        final List<CardMenuItem> actions = new ArrayList<>();
        if (NoteStore.isInTrash(this, file)) {
            actions.add(new CardMenuItem(R.string.trash_restore, R.drawable.ic_undo,
                    R.color.accent, () -> restoreFromTrash(file)));
            if (!file.isDirectory() && NoteStore.isNoteLikeFile(file)) {
                actions.add(new CardMenuItem(R.string.notes_export_note,
                        R.drawable.ic_export, R.color.accent, () -> exportNote(file)));
            }
            actions.add(new CardMenuItem(R.string.trash_delete_forever,
                    R.drawable.ic_delete, R.color.danger, () -> confirmDelete(file)));
        } else if (NoteStore.isReminderFile(file)) {
            actions.add(new CardMenuItem(R.string.reminder_edit_title,
                    R.drawable.ic_reminder, R.color.text_secondary,
                    () -> showReminderDialog(file)));
            actions.add(new CardMenuItem(R.string.notes_rename, R.drawable.ic_edit,
                    R.color.text_secondary, () -> promptRename(file)));
            actions.add(new CardMenuItem(R.string.notes_move, R.drawable.ic_folder,
                    R.color.text_secondary, () -> promptMove(file)));
            actions.add(new CardMenuItem(R.string.notes_export_note,
                    R.drawable.ic_export, R.color.accent, () -> exportNote(file)));
            actions.add(new CardMenuItem(R.string.notes_delete, R.drawable.ic_delete,
                    R.color.danger, () -> confirmDelete(file)));
        } else {
            actions.add(new CardMenuItem(R.string.notes_rename, R.drawable.ic_edit,
                    R.color.text_secondary, () -> promptRename(file)));
            actions.add(new CardMenuItem(R.string.notes_move, R.drawable.ic_folder,
                    R.color.text_secondary, () -> promptMove(file)));
            if (!file.isDirectory() && NoteStore.isNoteLikeFile(file)) {
                actions.add(new CardMenuItem(R.string.notes_export_note,
                        R.drawable.ic_export, R.color.accent, () -> exportNote(file)));
            }
            actions.add(new CardMenuItem(R.string.notes_delete, R.drawable.ic_delete,
                    R.color.danger, () -> confirmDelete(file)));
        }
        showCardMenu(actions);
    }

    private void showCardMenu(final List<CardMenuItem> actions) {
        if (actions == null || actions.isEmpty()) return;
        final CardMenuItem[] items = actions.toArray(new CardMenuItem[0]);
        android.widget.BaseAdapter adapter = new android.widget.BaseAdapter() {
            @Override
            public int getCount() {
                return items.length;
            }

            @Override
            public Object getItem(int position) {
                return items[position];
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                CardMenuItem item = items[position];
                LinearLayout row = new LinearLayout(NotesActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(52));
                row.setPadding(dp(20), dp(12), dp(20), dp(12));
                TypedValue ripple = new TypedValue();
                if (getTheme().resolveAttribute(
                        android.R.attr.selectableItemBackground, ripple, true)) {
                    row.setBackgroundResource(ripple.resourceId);
                }
                ImageView icon = new ImageView(NotesActivity.this);
                icon.setImageResource(item.iconRes);
                icon.setColorFilter(color(item.colorRes));
                row.addView(icon, new LinearLayout.LayoutParams(dp(22), dp(22)));
                TextView label = new TextView(NotesActivity.this);
                label.setText(item.labelRes);
                label.setTextColor(color(item.colorRes == R.color.danger
                        ? R.color.danger : R.color.text_primary));
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
                LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                labelParams.leftMargin = dp(16);
                row.addView(label, labelParams);
                return row;
            }
        };
        new AlertDialog.Builder(this)
                .setAdapter(adapter, (dialog, which) -> items[which].action.run())
                .show();
    }

    private static String noteExportExtension(File note) {
        if (NoteStore.isTranslationFile(note)) return NoteStore.TRANSLATION_EXTENSION;
        if (NoteStore.isCanvasFile(note)) return NoteStore.SVG_EXTENSION;
        if (NoteStore.isAudioFile(note)) return NoteStore.AUDIO_EXTENSION;
        if (NoteStore.isImageFile(note)) return NoteStore.IMAGE_EXTENSION;
        if (NoteStore.isReminderFile(note)) return Reminder.EXTENSION;
        return NoteStore.EXTENSION;
    }

    private static String noteExportMimeType(File note) {
        if (NoteStore.isTranslationFile(note)) return "application/xliff+xml";
        if (NoteStore.isCanvasFile(note)) return "image/svg+xml";
        if (NoteStore.isAudioFile(note)) return "audio/mp4";
        if (NoteStore.isImageFile(note)) return "image/jpeg";
        if (NoteStore.isReminderFile(note)) return "text/plain";
        return "text/markdown";
    }

    private static String sanitizeExportName(String raw) {
        String name = raw == null ? "" : raw.trim();
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", "_").trim();
        while (name.endsWith(".")) name = name.substring(0, name.length() - 1).trim();
        if (name.length() > 120) name = name.substring(0, 120).trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) return "Note";
        return name;
    }

    private void exportNote(final File note) {
        if (note == null || !note.isFile() || !NoteStore.isNoteLikeFile(note)) return;
        final String extension = noteExportExtension(note);
        final String mimeType = noteExportMimeType(note);
        AppExecutors.io().execute(() -> {
            File result = null;
            try {
                File exportDir = new File(getCacheDir(), "notes_export");
                if (!exportDir.isDirectory() && !exportDir.mkdirs()) {
                    throw new IOException("Could not create export directory");
                }
                File[] oldFiles = exportDir.listFiles();
                if (oldFiles != null) {
                    for (File old : oldFiles) {
                        if (old.isFile()) {
                            //noinspection ResultOfMethodCallIgnored
                            old.delete();
                        }
                    }
                }
                String base = sanitizeExportName(NoteStore.displayName(note));
                String fileName = base + extension;
                File exported = new File(exportDir, fileName);
                int suffix = 2;
                while (exported.exists()) {
                    fileName = base + " (" + suffix + ")" + extension;
                    exported = new File(exportDir, fileName);
                    suffix++;
                }
                try (FileInputStream in = new FileInputStream(note);
                     FileOutputStream out = new FileOutputStream(exported)) {
                    byte[] buffer = new byte[16384];
                    int read;
                    while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                    out.flush();
                }
                if (exported.isFile()) result = exported;
            } catch (Exception e) {
                AppLog.log("NOTES", "note export failed: " + e);
            }
            final File exported = result;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (exported == null) {
                    PillNotifications.makeText(this, R.string.notes_export_note_failed,
                            PillNotifications.LENGTH_SHORT).show();
                    return;
                }
                AppLog.log("NOTES", "note exported file=" + exported.getName());
                shareExportedNote(exported, mimeType);
            });
        });
    }

    private void shareExportedNote(File exported, String mimeType) {
        Uri uri = NotesExportProvider.uriForFile(exported);
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mimeType);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, exported.getName());
        send.putExtra(Intent.EXTRA_TITLE, exported.getName());
        send.setClipData(ClipData.newUri(getContentResolver(), exported.getName(), uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent save = new Intent(this, SaveNotesExportActivity.class);
        save.setData(uri);
        save.putExtra(Intent.EXTRA_TITLE, exported.getName());
        save.putExtra(SaveNotesExportActivity.EXTRA_MIME_TYPE, mimeType);
        save.putExtra(SaveNotesExportActivity.EXTRA_SAVED_MESSAGE_RES,
                R.string.notes_export_note_saved);
        save.putExtra(SaveNotesExportActivity.EXTRA_FAILED_MESSAGE_RES,
                R.string.notes_export_note_failed);
        try {
            Intent chooser = Intent.createChooser(send,
                    getString(R.string.notes_export_note));
            if (Build.VERSION.SDK_INT >= 34) {
                addSaveChooserAction(chooser, save, R.string.notes_export_save,
                        R.drawable.ic_save, 7004);
            } else {
                LabeledIntent labeledSave = new LabeledIntent(save, getPackageName(),
                        R.string.notes_export_save, R.drawable.ic_save);
                chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS,
                        new Intent[]{labeledSave});
            }
            startActivity(chooser);
        } catch (Exception e) {
            PillNotifications.makeText(this, R.string.notes_export_note_failed,
                    PillNotifications.LENGTH_SHORT).show();
        }
    }

    private void restoreFromTrash(final File file) {
        if (file == null) return;
        boolean directory = file.isDirectory();
        File restored = NoteStore.restoreFromTrash(this, file);
        if (restored == null) {
            PillNotifications.makeText(this, R.string.trash_restore_failed,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (directory) {
            ReminderScheduler.rescheduleAll(this);
        } else if (NoteStore.isReminderFile(restored)) {
            ReminderScheduler.schedule(this, restored);
        }
        File parent = restored.getParentFile();
        if (parent != null) expandedFolders.add(canonical(parent));
        PillNotifications.makeText(this, R.string.trash_restored, PillNotifications.LENGTH_SHORT).show();
        renderTree();
    }

    private void promptMove(final File file) {
        if (file == null || !file.exists() || NoteStore.isInTrash(this, file)) return;
        List<File> folders = new ArrayList<>();
        collectMoveFolders(root, file, folders);
        if (folders.isEmpty()) {
            PillNotifications.makeText(this, R.string.notes_no_other_folders,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        Collections.sort(folders, (left, right) ->
                folderPath(left).compareToIgnoreCase(folderPath(right)));
        List<IconMenu.Item> actions = new ArrayList<>();
        for (File folder : folders) {
            actions.add(new IconMenu.Item(folderPath(folder),
                    R.drawable.ic_folder, R.color.text_secondary,
                    () -> moveItemToFolder(file, folder)));
        }
        IconMenu.showActionsWithCancel(this, getString(R.string.notes_move_to),
                actions);
    }

    private void collectMoveFolders(File dir, File source, List<File> out) {
        if (dir == null || !dir.isDirectory()) return;
        File currentParent = source.getParentFile();
        if (root != null && NoteStore.isInside(root, dir)
                && !NoteStore.isInTrash(this, dir)
                && !samePath(dir, currentParent)
                && !(source.isDirectory() && NoteStore.isInside(source, dir))) {
            out.add(dir);
        }
        for (File child : NoteStore.children(dir)) {
            if (child.isDirectory()) collectMoveFolders(child, source, out);
        }
    }

    private void moveItemToFolder(final File file, final File destination) {
        if (file == null || destination == null) return;
        boolean directory = file.isDirectory();
        boolean reminder = !directory && NoteStore.isReminderFile(file);
        String oldPath = canonical(file);
        String selectedPath = selectedFolder == null ? null : canonical(selectedFolder);
        if (reminder) ReminderScheduler.cancel(this, file);
        File moved = NoteStore.moveToFolder(this, file, destination);
        if (moved == null) {
            if (reminder) ReminderScheduler.schedule(this, file);
            PillNotifications.makeText(this, R.string.notes_move_failed,
                    PillNotifications.LENGTH_SHORT).show();
            return;
        }
        if (directory) {
            ReminderScheduler.rescheduleAll(this);
            String newPath = canonical(moved);
            Set<String> remapped = new HashSet<>();
            for (String path : expandedFolders) {
                if (path.equals(oldPath)
                        || path.startsWith(oldPath + File.separator)) {
                    remapped.add(newPath + path.substring(oldPath.length()));
                } else {
                    remapped.add(path);
                }
            }
            expandedFolders.clear();
            expandedFolders.addAll(remapped);
            if (selectedPath != null
                    && (selectedPath.equals(oldPath)
                    || selectedPath.startsWith(oldPath + File.separator))) {
                selectedFolder = new File(newPath + selectedPath.substring(oldPath.length()));
            }
        } else if (reminder) {
            ReminderScheduler.schedule(this, moved);
        }
        expandedFolders.add(canonical(destination));
        PillNotifications.makeText(this, R.string.notes_moved, PillNotifications.LENGTH_SHORT).show();
        renderTree();
    }

    private static boolean samePath(File left, File right) {
        return left != null && right != null && canonical(left).equals(canonical(right));
    }

    private void promptRename(final File file) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        String currentName = NoteStore.displayName(file);
        if (isUntitledDefaultName(currentName)) {
            input.setHint(currentName);
            input.setText("");
        } else {
            input.setText(currentName);
            input.setSelection(input.getText().length());
        }
        FrameLayout wrapper = new FrameLayout(this);
        int pad = dp(20);
        wrapper.setPadding(pad, dp(6), pad, 0);
        wrapper.addView(input, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.notes_rename)
                .setView(wrapper)
                .setPositiveButton(android.R.string.ok, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = input.getText() == null ? "" : input.getText().toString();
                    if (name.trim().isEmpty()) {
                        dialog.dismiss();
                        return;
                    }
                    boolean renamingFolder = file.isDirectory();
                    String oldPath = canonical(file);
                    String selectedPath = selectedFolder == null
                            ? null : canonical(selectedFolder);
                    File renamed = NoteStore.renameTo(file, name);
                    if (renamed != null) {
                        if (!renamingFolder && NoteStore.isReminderFile(renamed)) {
                            ReminderScheduler.cancel(this, file);
                            ReminderScheduler.schedule(this, renamed);
                        }
                        if (renamingFolder) {
                            ReminderScheduler.rescheduleAll(this);
                            String newPath = canonical(renamed);
                            Set<String> remapped = new HashSet<>();
                            for (String path : expandedFolders) {
                                if (path.equals(oldPath)
                                        || path.startsWith(oldPath + File.separator)) {
                                    remapped.add(newPath + path.substring(oldPath.length()));
                                } else {
                                    remapped.add(path);
                                }
                            }
                            expandedFolders.clear();
                            expandedFolders.addAll(remapped);
                            if (selectedPath != null
                                    && (selectedPath.equals(oldPath)
                                    || selectedPath.startsWith(oldPath + File.separator))) {
                                selectedFolder = new File(
                                        newPath + selectedPath.substring(oldPath.length()));
                            }
                        }
                        renderTree();
                    } else {
                        PillNotifications.makeText(this, R.string.notes_rename_failed,
                                PillNotifications.LENGTH_SHORT).show();
                    }
                    dialog.dismiss();
                }));
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        input.requestFocus();
        input.post(() -> {
            if (!dialog.isShowing()) return;
            InputMethodManager imm = (InputMethodManager) getSystemService(
                    INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    private void confirmDelete(final File file) {
        final boolean inTrash = NoteStore.isInTrash(this, file);
        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        int titlePadH = dp(24);
        titleBox.setPadding(titlePadH, dp(16), titlePadH, dp(4));
        TextView titleView = new TextView(this);
        titleView.setText(R.string.notes_delete);
        titleView.setTextColor(color(R.color.text_primary));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleBox.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView nameView = new TextView(this);
        nameView.setText(NoteStore.displayName(file));
        nameView.setTextColor(color(R.color.text_secondary));
        nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        nameView.setMaxLines(2);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nameParams.topMargin = dp(2);
        titleBox.addView(nameView, nameParams);
        new AlertDialog.Builder(this)
                .setCustomTitle(titleBox)
                .setMessage(inTrash ? R.string.trash_delete_confirm
                        : R.string.notes_move_to_trash_confirm)
                .setPositiveButton(R.string.notes_delete, (dialog, which) -> {
                    boolean containedSelection = selectedFolder != null
                            && NoteStore.isInside(file, selectedFolder);
                    String deletedPath = canonical(file);
                    boolean removed = false;
                    if (inTrash) {
                        ReminderScheduler.cancel(this, file);
                        NoteStore.delete(file);
                        removed = true;
                        PillNotifications.makeText(this, R.string.trash_deleted,
                                PillNotifications.LENGTH_SHORT).show();
                    } else {
                        if (NoteStore.isReminderFile(file)) {
                            ReminderScheduler.cancel(this, file);
                        }
                        removed = NoteStore.moveToTrash(this, file) != null;
                        if (removed) {
                            PillNotifications.makeText(this, R.string.notes_moved_to_trash,
                                    PillNotifications.LENGTH_SHORT).show();
                        }
                    }
                    if (removed && containedSelection) selectedFolder = root;
                    if (removed) {
                        java.util.Iterator<String> iterator = expandedFolders.iterator();
                        while (iterator.hasNext()) {
                            String path = iterator.next();
                            if (path.equals(deletedPath)
                                    || path.startsWith(deletedPath + File.separator)) {
                                iterator.remove();
                            }
                        }
                    }
                    renderTree();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String folderPath(File folder) {
        if (folder == null || !NoteStore.isInside(root, folder)) {
            return getString(R.string.notes_root);
        }
        try {
            String rootPath = root.getCanonicalPath();
            String path = folder.getCanonicalPath();
            if (path.equals(rootPath)) return getString(R.string.notes_root);
            String relative = path.substring(rootPath.length() + 1);
            return getString(R.string.notes_root) + " / "
                    + relative.replace(File.separator, " / ");
        } catch (Exception ignored) {
            return getString(R.string.notes_root);
        }
    }

    private static String canonical(File file) {
        try {
            return file.getCanonicalPath();
        } catch (Exception ignored) {
            return file.getAbsolutePath();
        }
    }

    private int color(int resId) {
        return getColor(resId);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
