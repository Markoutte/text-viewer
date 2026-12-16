package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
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
    private volatile boolean selectionActionModeActive;
    private volatile long selectionActionModeEndedAt;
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

    boolean shouldSuppressBackgroundClick() {
        if (selectionActionModeActive) return true;
        long ended = selectionActionModeEndedAt;
        return ended > 0 && SystemClock.uptimeMillis() - ended < 600L;
    }

    private ActionMode.Callback wrapSelectionCallback(ActionMode.Callback callback) {
        if (!selectionCommentsEnabled || selectionCommentListener == null || callback == null
                || callback instanceof SelectionCommentActionModeCallback
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && callback instanceof SelectionCommentActionModeCallbackM)) {
            return callback;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return new SelectionCommentActionModeCallbackM(callback);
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
            selectionActionModeActive = true;
            MenuItem item = menu.add(Menu.NONE, R.id.action_add_comment, Menu.NONE,
                    getContext().getString(R.string.menu_footnote));
            item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS
                    | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
            item.setVisible(selectionCommentsEnabled);
            return true;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            boolean result = delegate.onPrepareActionMode(mode, menu);
            MenuItem item = menu.findItem(R.id.action_add_comment);
            if (item != null) item.setVisible(selectionCommentsEnabled);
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
            return delegate.onActionItemClicked(mode, item);
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
            delegate.onDestroyActionMode(mode);
            selectionActionModeActive = false;
            selectionActionModeEndedAt = SystemClock.uptimeMillis();
        }
    }

    private final class SelectionCommentActionModeCallbackM extends ActionMode.Callback2 {
        private final ActionMode.Callback delegate;

        SelectionCommentActionModeCallbackM(ActionMode.Callback delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean onCreateActionMode(ActionMode mode, Menu menu) {
            if (!delegate.onCreateActionMode(mode, menu)) return false;
            selectionActionModeActive = true;
            MenuItem item = menu.add(Menu.NONE, R.id.action_add_comment, Menu.NONE,
                    getContext().getString(R.string.menu_footnote));
            item.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS
                    | MenuItem.SHOW_AS_ACTION_WITH_TEXT);
            item.setVisible(selectionCommentsEnabled);
            return true;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            boolean result = delegate.onPrepareActionMode(mode, menu);
            MenuItem item = menu.findItem(R.id.action_add_comment);
            if (item != null) item.setVisible(selectionCommentsEnabled);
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
            return delegate.onActionItemClicked(mode, item);
        }

        @Override
        public void onDestroyActionMode(ActionMode mode) {
            delegate.onDestroyActionMode(mode);
            selectionActionModeActive = false;
            selectionActionModeEndedAt = SystemClock.uptimeMillis();
        }

        @Override
        public void onGetContentRect(ActionMode mode, View view, Rect outRect) {
            if (delegate instanceof ActionMode.Callback2) {
                ((ActionMode.Callback2) delegate).onGetContentRect(mode, view, outRect);
            } else {
                super.onGetContentRect(mode, view, outRect);
            }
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
