package com.markoutte.textviewer;

import android.content.Context;
import android.webkit.WebView;

/** WebView with a scroll callback, used to auto-hide the document header. */
public class ObservableWebView extends WebView {

    interface OnScrollListener {
        void onScroll(int scrollY);
    }

    private OnScrollListener scrollListener;

    public ObservableWebView(Context context) {
        super(context);
    }

    void setOnScrollListener(OnScrollListener listener) {
        this.scrollListener = listener;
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
