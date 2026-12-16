package com.markoutte.textviewer;

import android.content.Context;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.webkit.WebView;

/** WebView with a scroll callback, used to auto-hide the document header. */
public class ObservableWebView extends WebView {

    interface OnScrollListener {
        void onScroll(int scrollY);
    }

    interface OnSelectionCommentListener {
        void onAddComment(ObservableWebView view, ActionMode mode);
        void onEditComment(ObservableWebView view, ActionMode mode);
    }

    private OnScrollListener scrollListener;
    private boolean selectionCommentsEnabled;
    private boolean selectionEditEnabled;
    private OnSelectionCommentListener selectionCommentListener;

    public ObservableWebView(Context context) {
        super(context);
    }

    void setOnScrollListener(OnScrollListener listener) {
        this.scrollListener = listener;
    }

    void setSelectionCommentsEnabled(boolean enabled) {
        selectionCommentsEnabled = enabled;
    }

    void setSelectionEditEnabled(boolean enabled) {
        selectionEditEnabled = enabled;
    }

    void setOnSelectionCommentListener(OnSelectionCommentListener listener) {
        selectionCommentListener = listener;
    }

    private ActionMode.Callback wrapSelectionCallback(ActionMode.Callback callback) {
        if (!selectionCommentsEnabled || selectionCommentListener == null || callback == null
                || callback instanceof SelectionCommentActionModeCallback) {
            return callback;
        }
        return new SelectionCommentActionModeCallback(callback);
    }

    @Override
    public ActionMode startActionMode(ActionMode.Callback callback, int type) {
        return super.startActionMode(wrapSelectionCallback(callback), type);
    }

    @Override
    public ActionMode startActionMode(ActionMode.Callback callback) {
        return super.startActionMode(wrapSelectionCallback(callback));
    }

    private final class SelectionCommentActionModeCallback implements ActionMode.Callback {
        private final ActionMode.Callback delegate;

        SelectionCommentActionModeCallback(ActionMode.Callback delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            if (!delegate.onCreateActionMode(mode, menu)) return false;
            MenuItem item = menu.add(Menu.NONE, R.id.action_add_comment, Menu.NONE,
                    getContext().getString(R.string.menu_footnote));
            item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS
                    | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
            item.setVisible(selectionCommentsEnabled);
            MenuItem edit = menu.add(Menu.NONE, R.id.action_edit_comment, Menu.NONE,
                    getContext().getString(R.string.menu_edit_footnote));
            edit.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS
                    | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
            edit.setVisible(selectionEditEnabled);
            return true;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            boolean result = delegate.onPrepareActionMode(mode, menu);
            MenuItem item = menu.findItem(R.id.action_add_comment);
            if (item != null) item.setVisible(selectionCommentsEnabled);
            MenuItem edit = menu.findItem(R.id.action_edit_comment);
            if (edit != null) edit.setVisible(selectionEditEnabled);
            return result;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            if (item.getItemId() == R.id.action_add_comment) {
                if (selectionCommentListener != null) {
                    selectionCommentListener.onAddComment(ObservableWebView.this, mode);
                }
                return true;
            }
            if (item.getItemId() == R.id.action_edit_comment) {
                if (selectionCommentListener != null) {
                    selectionCommentListener.onEditComment(ObservableWebView.this, mode);
                }
                return true;
            }
            return delegate.onActionItemClicked(mode, item);
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
            delegate.onDestroyActionMode(mode);
        }
    }

    int contentScrollRange() {
        return computeVerticalScrollRange();
    }

    int contentScrollExtent() {
        return computeVerticalScrollExtent();
    }

    int contentScrollOffset() {
        return computeVerticalScrollOffset();
    }

    @Override
    protected void onScrollChanged(int left, int top, int oldLeft, int oldTop) {
        super.onScrollChanged(left, top, oldLeft, oldTop);
        if (scrollListener != null) {
            scrollListener.onScroll(top);
        }
    }
}
