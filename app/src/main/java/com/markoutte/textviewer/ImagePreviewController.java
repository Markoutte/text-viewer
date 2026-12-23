package com.markoutte.textviewer;

import android.app.Activity;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.util.Locale;

/** Overlay WebView for Markdown-linked images, including double-tap zoom/drag. */
final class ImagePreviewController {

    private static final int MAX_PREVIEW_IMAGE_SRC_CHARS = 12 * 1024 * 1024;

    interface Host {
        boolean isDestroyed();
        boolean isNetworkAllowed();
        boolean areExternalResourcesAllowed();
        boolean isDarkTheme();
        boolean isPreviewActive();
        boolean isHexEditing();
        boolean isPinching();
        boolean isBasePreviewKind(); // IMAGE/PDF/COMIC with active preview
        boolean isBaseZoomableKind(); // IMAGE/COMIC with active preview and not hex editing
        boolean canOpenMarkdownPreview(); // MARKDOWN active preview, loaded, not loading
        boolean isTouchOnDocumentArea(MotionEvent event);
        ObservableWebView webView();
        FrameLayout contentArea();
        void cancelWebViewTouch(MotionEvent event);
        WebResourceResponse interceptResource(WebResourceRequest request);
        WebResourceResponse interceptResourceUrl(String url);
        boolean handlePreImeBack();
        void handleDocumentScroll(int scrollY);
        void resetHeader();
        void updateEditorControls();
        void cancelPendingToolbarTapToggle();
        void closeSearchIfVisible();
        int color(int resourceId);
    }

    private final Activity activity;
    private final Host host;
    private ObservableWebView overlayView;
    private String overlayTitle;
    private boolean zoomTrackingTap;
    private boolean zoomSecondTap;
    private boolean zoomDragging;
    private long zoomDownTime;
    private float zoomDownX;
    private float zoomDownY;
    private long zoomLastTapUpTime;
    private float zoomLastTapX;
    private float zoomLastTapY;
    private float zoomLastY;

    ImagePreviewController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    boolean isShowing() {
        return overlayView != null;
    }

    boolean isOverlayVisible() {
        return overlayView != null && overlayView.getVisibility() == View.VISIBLE;
    }

    String title() {
        return overlayTitle;
    }

    boolean isDragging() {
        return zoomDragging;
    }

    boolean isUserScrollActive() {
        return overlayView != null && overlayView.isUserScrollActive();
    }

    void clearUserScrollState() {
        if (overlayView != null) overlayView.clearUserScrollState();
    }

    boolean shouldSuppressBackgroundClick() {
        return overlayView != null && overlayView.shouldSuppressBackgroundClick();
    }

    boolean isImagePreview() {
        return host.isBasePreviewKind() || overlayView != null;
    }

    boolean isZoomableImagePreview() {
        return overlayView != null || host.isBaseZoomableKind();
    }

    boolean handleZoomGesture(MotionEvent event) {
        if (!isZoomableImagePreview()) {
            resetZoomGesture();
            return false;
        }
        int action = event.getActionMasked();
        long now = SystemClock.uptimeMillis();
        int touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        int doubleTapSlop = ViewConfiguration.get(activity).getScaledDoubleTapSlop();
        float x = event.getX();
        float y = event.getY();
        if (action == MotionEvent.ACTION_DOWN) {
            zoomSecondTap = false;
            zoomDragging = false;
            zoomTrackingTap = false;
            if (event.getPointerCount() == 1 && host.isTouchOnDocumentArea(event)) {
                if (zoomLastTapUpTime > 0
                        && now - zoomLastTapUpTime <= ViewConfiguration.getDoubleTapTimeout()
                        && Math.abs(x - zoomLastTapX) <= doubleTapSlop
                        && Math.abs(y - zoomLastTapY) <= doubleTapSlop) {
                    zoomSecondTap = true;
                    zoomLastTapUpTime = 0;
                    zoomDownX = x;
                    zoomDownY = y;
                    zoomDownTime = now;
                    zoomLastY = y;
                } else {
                    zoomTrackingTap = true;
                    zoomDownX = x;
                    zoomDownY = y;
                    zoomDownTime = now;
                    zoomLastTapUpTime = 0;
                }
            } else {
                zoomLastTapUpTime = 0;
            }
            return false;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            if (zoomDragging) {
                zoomDragging = false;
                zoomSecondTap = false;
                return true;
            }
            zoomTrackingTap = false;
            zoomSecondTap = false;
            zoomLastTapUpTime = 0;
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (event.getPointerCount() > 1) {
                if (zoomDragging) return true;
                zoomTrackingTap = false;
                zoomSecondTap = false;
                zoomLastTapUpTime = 0;
                return false;
            }
            if (zoomDragging) {
                float dy = y - zoomLastY;
                zoomLastY = y;
                applyZoomDrag(dy);
                return true;
            }
            if (zoomSecondTap) {
                float dx = x - zoomDownX;
                float dy = y - zoomDownY;
                if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx)) {
                    zoomDragging = true;
                    zoomLastY = y;
                    host.cancelWebViewTouch(event);
                    return true;
                }
                if (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop) {
                    zoomSecondTap = false;
                }
                return false;
            }
            if (zoomTrackingTap) {
                if (Math.abs(x - zoomDownX) > touchSlop
                        || Math.abs(y - zoomDownY) > touchSlop) {
                    zoomTrackingTap = false;
                    zoomLastTapUpTime = 0;
                }
            }
            return false;
        }
        if (action == MotionEvent.ACTION_UP) {
            if (zoomDragging) {
                zoomDragging = false;
                zoomSecondTap = false;
                zoomTrackingTap = false;
                return true;
            }
            if (zoomSecondTap) {
                zoomSecondTap = false;
                zoomTrackingTap = false;
                zoomLastTapUpTime = 0;
                return false;
            }
            if (zoomTrackingTap) {
                boolean clean = now - zoomDownTime
                        <= ViewConfiguration.getDoubleTapTimeout()
                        && Math.abs(x - zoomDownX) <= touchSlop
                        && Math.abs(y - zoomDownY) <= touchSlop;
                zoomTrackingTap = false;
                if (clean) {
                    zoomLastTapUpTime = now;
                    zoomLastTapX = x;
                    zoomLastTapY = y;
                } else {
                    zoomLastTapUpTime = 0;
                }
            }
            return false;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            resetZoomGesture();
            return false;
        }
        return false;
    }

    void resetZoomGesture() {
        zoomTrackingTap = false;
        zoomSecondTap = false;
        zoomDragging = false;
        zoomLastTapUpTime = 0;
    }

    private void applyZoomDrag(float deltaY) {
        if (Math.abs(deltaY) < 0.5f) return;
        ObservableWebView target = overlayView != null ? overlayView : host.webView();
        if (target == null) return;
        float sensitivity = 200f * activity.getResources().getDisplayMetrics().density;
        float factor = (float) Math.exp(deltaY / sensitivity);
        factor = Math.max(0.5f, Math.min(2f, factor));
        target.zoomBy(factor);
    }

    void close() {
        if (overlayView == null) return;
        ObservableWebView view = overlayView;
        overlayView = null;
        overlayTitle = null;
        view.stopLoading();
        if (view.getParent() instanceof ViewGroup) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
        view.destroy();
        host.resetHeader();
        host.updateEditorControls();
    }

    void release() {
        if (overlayView == null) return;
        ObservableWebView view = overlayView;
        overlayView = null;
        overlayTitle = null;
        view.stopLoading();
        if (view.getParent() instanceof ViewGroup) {
            ((ViewGroup) view.getParent()).removeView(view);
        }
        view.destroy();
    }

    void openMarkdownImage(String src, String title) {
        host.cancelPendingToolbarTapToggle();
        if (!host.canOpenMarkdownPreview()) return;
        if (!isAllowedPreviewImageSource(src)) return;
        host.closeSearchIfVisible();
        showOverlay(src, DocumentSupport.sanitizeDisplayName(title));
    }

    private boolean isAllowedPreviewImageSource(String src) {
        if (src == null) return false;
        if (src.length() > MAX_PREVIEW_IMAGE_SRC_CHARS) return false;
        String value = src.trim();
        if (value.isEmpty()) return false;
        String lower = value.toLowerCase(Locale.US);
        if (lower.startsWith("data:image/")) {
            int comma = value.indexOf(',');
            if (comma < 0) return false;
            String metadata = lower.substring("data:".length(), comma);
            if (!metadata.endsWith(";base64")) return false;
            String mime = metadata.substring(0, metadata.length() - ";base64".length());
            if (!mime.equals("image/png")
                    && !mime.equals("image/jpeg")
                    && !mime.equals("image/jpg")
                    && !mime.equals("image/gif")
                    && !mime.equals("image/webp")
                    && !mime.equals("image/bmp")
                    && !mime.equals("image/svg+xml")
                    && !mime.equals("image/x-icon")) {
                return false;
            }
            int dataStart = comma + 1;
            if (dataStart >= value.length()) return false;
            for (int i = dataStart; i < value.length(); i++) {
                char c = value.charAt(i);
                boolean base64 = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == '+' || c == '/'
                        || c == '=' || c == '\r' || c == '\n' || c == ' ' || c == '\t';
                if (!base64) return false;
            }
            return true;
        }
        if (host.areExternalResourcesAllowed() && (lower.startsWith("http://")
                || lower.startsWith("https://"))) {
            return value.indexOf('\n') < 0 && value.indexOf('\r') < 0;
        }
        return false;
    }

    void showOverlay(String src, String title) {
        if (host.isDestroyed()) return;
        close();
        final ObservableWebView view = new ObservableWebView(activity);
        view.setBackgroundColor(host.color(R.color.viewer_background));
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        boolean networkAllowed = host.isNetworkAllowed();
        settings.setBlockNetworkLoads(!networkAllowed);
        settings.setBlockNetworkImage(!networkAllowed);
        settings.setLoadsImagesAutomatically(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        view.setVerticalScrollBarEnabled(false);
        view.setHorizontalScrollBarEnabled(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.setOnScrollListener(scrollY -> {
            if (overlayView == view && !host.isPinching() && !zoomDragging) {
                host.handleDocumentScroll(scrollY);
            }
        });
        view.setOnPreImeBackListener(host::handlePreImeBack);
        view.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView webView, String url) {
                return true;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView webView,
                                                    WebResourceRequest request) {
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView webView,
                                                              WebResourceRequest request) {
                return host.interceptResource(request);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView webView,
                                                              String url) {
                return host.interceptResourceUrl(url);
            }
        });
        overlayView = view;
        overlayTitle = title;
        host.contentArea().addView(view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        view.bringToFront();
        view.loadDataWithBaseURL("file:///android_asset/",
                PreviewHtml.imageSrc(src.trim(), title == null ? "" : title,
                        host.isDarkTheme()),
                "text/html", "UTF-8", null);
        host.resetHeader();
        host.updateEditorControls();
    }
}
