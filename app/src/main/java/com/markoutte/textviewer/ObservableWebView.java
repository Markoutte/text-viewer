package com.markoutte.textviewer;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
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

    interface OnSelectionTranslationListener {
        void onTranslateSelection(ObservableWebView view, ActionMode mode);
    }

    interface OnPreImeBackListener {
        boolean onPreImeBack();
    }

    private OnScrollListener scrollListener;
    private boolean userTouchDown;
    private boolean userScrollMoved;
    private float userTouchDownX;
    private float userTouchDownY;
    private int userTouchSlop;
    private long lastUserScrollEndAt;
    private boolean selectionCommentsEnabled;
    private boolean selectionEditEnabled;
    private boolean selectionTranslationEnabled;
    private volatile boolean selectionActionModeActive;
    private volatile long selectionActionModeEndedAt;
    private OnSelectionCommentListener selectionCommentListener;
    private OnSelectionTranslationListener selectionTranslationListener;
    private OnPreImeBackListener preImeBackListener;

    public ObservableWebView(Context context) {
        super(context);
    }

    public ObservableWebView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ObservableWebView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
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

    void setSelectionTranslationEnabled(boolean enabled) {
        selectionTranslationEnabled = enabled;
    }

    void setOnSelectionTranslationListener(OnSelectionTranslationListener listener) {
        selectionTranslationListener = listener;
    }

    void setOnPreImeBackListener(OnPreImeBackListener listener) {
        preImeBackListener = listener;
    }

    @Override
    public boolean onKeyPreIme(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && event != null
                && event.getAction() == KeyEvent.ACTION_DOWN
                && preImeBackListener != null && preImeBackListener.onPreImeBack()) {
            return true;
        }
        return super.onKeyPreIme(keyCode, event);
    }

    private int touchSlop() {
        if (userTouchSlop <= 0) {
            userTouchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        }
        return userTouchSlop;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            userTouchDown = true;
            userScrollMoved = false;
            userTouchDownX = event.getX();
            userTouchDownY = event.getY();
            lastUserScrollEndAt = 0L;
        } else if (action == MotionEvent.ACTION_MOVE && userTouchDown) {
            if (!userScrollMoved) {
                float dx = Math.abs(event.getX() - userTouchDownX);
                float dy = Math.abs(event.getY() - userTouchDownY);
                if (dx > touchSlop() || dy > touchSlop()) {
                    userScrollMoved = true;
                }
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (userScrollMoved) {
                lastUserScrollEndAt = SystemClock.uptimeMillis();
            }
            userTouchDown = false;
            userScrollMoved = false;
        }
        return super.dispatchTouchEvent(event);
    }

    boolean isUserScrollActive() {
        long now = SystemClock.uptimeMillis();
        if (userTouchDown && userScrollMoved) return true;
        return lastUserScrollEndAt > 0 && now - lastUserScrollEndAt <= 600L;
    }

    void clearUserScrollState() {
        userTouchDown = false;
        userScrollMoved = false;
        lastUserScrollEndAt = 0L;
    }

    boolean shouldSuppressBackgroundClick() {
        if (selectionActionModeActive) return true;
        long ended = selectionActionModeEndedAt;
        return ended > 0 && SystemClock.uptimeMillis() - ended < 600L;
    }

    private void menuAddSelectionActions(Menu menu) {
        if (menu == null) return;
        MenuItem comment = Util.ensureActionFirst(menu, R.id.action_add_comment,
                getContext().getString(R.string.menu_footnote), R.id.action_translate);
        if (comment != null) comment.setVisible(selectionCommentsEnabled
                && selectionCommentListener != null);
        if (selectionTranslationEnabled && selectionTranslationListener != null) {
            Util.ensureActionAtEnd(menu, R.id.action_translate,
                    getContext().getString(R.string.menu_local_translate));
        }
    }

    private ActionMode.Callback wrapSelectionCallback(ActionMode.Callback callback) {
        boolean comments = selectionCommentsEnabled && selectionCommentListener != null;
        boolean translation = selectionTranslationEnabled
                && selectionTranslationListener != null;
        if ((!comments && !translation) || callback == null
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
            menuAddSelectionActions(menu);
            return true;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            boolean result = delegate.onPrepareActionMode(mode, menu);
            menuAddSelectionActions(menu);
            return result;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            if (item.getItemId() == R.id.action_translate) {
                if (selectionTranslationListener != null) {
                    selectionTranslationListener.onTranslateSelection(ObservableWebView.this, mode);
                }
                return true;
            }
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
            menuAddSelectionActions(menu);
            return true;
        }

        @Override
        public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
            boolean result = delegate.onPrepareActionMode(mode, menu);
            menuAddSelectionActions(menu);
            return result;
        }

        @Override
        public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
            if (item.getItemId() == R.id.action_translate) {
                if (selectionTranslationListener != null) {
                    selectionTranslationListener.onTranslateSelection(ObservableWebView.this, mode);
                }
                return true;
            }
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
