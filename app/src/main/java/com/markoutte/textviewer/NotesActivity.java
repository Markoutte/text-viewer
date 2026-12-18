package com.markoutte.textviewer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** A simple expandable tree of in-app Markdown notes and folders. */
public class NotesActivity extends Activity {

    private File root;
    private File selectedFolder;
    private final Set<String> expandedFolders = new HashSet<>();
    private LinearLayout tree;
    private TextView subtitle;
    private ScrollView scroll;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeUtil.isNight(this) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_notes);
        root = NoteStore.root(this);
        selectedFolder = root;
        expandedFolders.add(canonical(root));
        scroll = findViewById(R.id.notes_tree).getParent() instanceof ScrollView
                ? (ScrollView) findViewById(R.id.notes_tree).getParent() : null;
        tree = findViewById(R.id.notes_tree);
        subtitle = findViewById(R.id.notes_subtitle);
        ImageButton back = findViewById(R.id.notes_back);
        back.setOnClickListener(v -> finish());
        findViewById(R.id.notes_new_folder).setOnClickListener(v -> promptCreate(true));
        findViewById(R.id.notes_new_note).setOnClickListener(v -> createNewNote());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (root != null) renderTree();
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
        subtitle.setText(getString(R.string.notes_create_in, folderPath(selectedFolder)));
        tree.removeAllViews();
        List<File> rootChildren = NoteStore.children(root);
        if (rootChildren.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.notes_empty);
            empty.setTextColor(color(R.color.text_secondary));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(40), 0, dp(40));
            tree.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return;
        }
        addDirectoryChildren(root, 0);
    }

    private void addDirectoryChildren(File dir, int depth) {
        List<File> children = NoteStore.children(dir);
        for (File child : children) {
            if (child.isDirectory()) {
                addFolderRow(child, depth);
                if (expandedFolders.contains(canonical(child))) {
                    addDirectoryChildren(child, depth + 1);
                }
            } else if (NoteStore.isNoteFile(child)) {
                addNoteRow(child, depth);
            }
        }
    }

    private void addFolderRow(final File folder, int depth) {
        boolean expanded = expandedFolders.contains(canonical(folder));
        boolean selected = canonical(selectedFolder).equals(canonical(folder));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));
        int start = dp(8 + depth * 18);
        row.setPadding(start, 0, dp(8), 0);
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                ripple, true)) {
            row.setBackgroundResource(ripple.resourceId);
        }
        row.setClickable(true);
        row.setFocusable(true);

        ImageView chevron = new ImageView(this);
        chevron.setImageResource(expanded ? R.drawable.ic_chevron_down
                : R.drawable.ic_chevron_right);
        chevron.setColorFilter(color(R.color.text_secondary));
        row.addView(chevron, new LinearLayout.LayoutParams(dp(28), dp(28)));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_folder);
        icon.setColorFilter(color(selected ? R.color.accent : R.color.text_secondary));
        row.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));

        TextView name = new TextView(this);
        name.setText(folder.getName());
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        name.setTextColor(color(selected ? R.color.accent : R.color.text_primary));
        if (selected) {
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameParams.leftMargin = dp(6);
        row.addView(name, nameParams);

        row.setOnClickListener(v -> {
            String key = canonical(folder);
            if (expandedFolders.contains(key)) {
                expandedFolders.remove(key);
            } else {
                expandedFolders.add(key);
            }
            selectedFolder = folder;
            renderTree();
        });
        row.setOnLongClickListener(v -> {
            showItemMenu(folder);
            return true;
        });
        tree.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addNoteRow(final File note, int depth) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));
        int start = dp(8 + depth * 18 + 28);
        row.setPadding(start, 0, dp(8), 0);
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                ripple, true)) {
            row.setBackgroundResource(ripple.resourceId);
        }
        row.setClickable(true);
        row.setFocusable(true);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_note);
        icon.setColorFilter(color(R.color.text_secondary));
        row.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));

        TextView name = new TextView(this);
        name.setText(NoteStore.displayName(note));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        name.setTextColor(color(R.color.text_primary));
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nameParams.leftMargin = dp(6);
        row.addView(name, nameParams);

        row.setOnClickListener(v -> openNote(note));
        row.setOnLongClickListener(v -> {
            showItemMenu(note);
            return true;
        });
        tree.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void openNote(File note) {
        Intent intent = new Intent(this, NoteEditorActivity.class);
        intent.putExtra(NoteEditorActivity.EXTRA_NOTE_PATH, note.getAbsolutePath());
        startActivity(intent);
    }

    private void createNewNote() {
        if (selectedFolder == null || !selectedFolder.isDirectory()) selectedFolder = root;
        File created = NoteStore.createUntitledNote(this, selectedFolder);
        if (created == null) {
            Toast.makeText(this, R.string.notes_create_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        expandedFolders.add(canonical(selectedFolder));
        renderTree();
        openNote(created);
    }

    private void promptCreate(final boolean folder) {
        if (selectedFolder == null || !selectedFolder.isDirectory()) selectedFolder = root;
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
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
                    if (name.trim().isEmpty()) return;
                    File created;
                    if (folder) {
                        created = NoteStore.createFolder(this, selectedFolder, name);
                    } else {
                        created = NoteStore.createNote(this, selectedFolder, name);
                    }
                    if (created == null) {
                        Toast.makeText(this, R.string.notes_create_failed,
                                Toast.LENGTH_SHORT).show();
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
                        openNote(created);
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

    private void showItemMenu(final File file) {
        String[] actions = {
                getString(R.string.notes_rename),
                getString(R.string.notes_delete)
        };
        new AlertDialog.Builder(this)
                .setTitle(NoteStore.displayName(file))
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) promptRename(file);
                    else confirmDelete(file);
                })
                .show();
    }

    private void promptRename(final File file) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setText(NoteStore.displayName(file));
        input.setSelection(input.getText().length());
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
                    if (name.trim().isEmpty()) return;
                    boolean wasSelected = selectedFolder != null
                            && NoteStore.isInside(file, selectedFolder);
                    if (NoteStore.rename(file, name)) {
                        if (wasSelected) selectedFolder = root;
                        expandedFolders.clear();
                        expandedFolders.add(canonical(root));
                        renderTree();
                    } else {
                        Toast.makeText(this, R.string.notes_rename_failed,
                                Toast.LENGTH_SHORT).show();
                    }
                    dialog.dismiss();
                }));
        dialog.show();
        input.requestFocus();
    }

    private void confirmDelete(final File file) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.notes_delete)
                .setMessage(getString(R.string.notes_delete_confirm,
                        NoteStore.displayName(file)))
                .setPositiveButton(R.string.notes_delete, (dialog, which) -> {
                    boolean containedSelection = selectedFolder != null
                            && NoteStore.isInside(file, selectedFolder);
                    String deletedPath = canonical(file);
                    NoteStore.delete(file);
                    if (containedSelection) selectedFolder = root;
                    java.util.Iterator<String> iterator = expandedFolders.iterator();
                    while (iterator.hasNext()) {
                        String path = iterator.next();
                        if (path.equals(deletedPath)
                                || path.startsWith(deletedPath + File.separator)) {
                            iterator.remove();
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
        return getResources().getColor(resId);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
