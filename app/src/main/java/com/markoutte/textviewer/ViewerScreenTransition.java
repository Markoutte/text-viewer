package com.markoutte.textviewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.util.function.BooleanSupplier;

/** Coordinates snapshot-based forward/back screen transitions for the viewer. */
final class ViewerScreenTransition {

    private interface SnapshotCallback {
        void onSnapshot(ImageView snapshot);
    }

    private final Activity activity;
    private final View screenRoot;
    private final BooleanSupplier destroyedCheck;
    private boolean animating;
    private ValueAnimator animator;
    private ImageView snapshotView;
    private Bitmap snapshotBitmap;
    private int token;

    ViewerScreenTransition(Activity activity, View screenRoot, BooleanSupplier destroyedCheck) {
        this.activity = activity;
        this.screenRoot = screenRoot;
        this.destroyedCheck = destroyedCheck;
    }

    boolean isAnimating() {
        return animating;
    }

    private boolean isDestroyed() {
        return destroyedCheck != null && destroyedCheck.getAsBoolean();
    }

    private ImageView buildSnapshotView(Bitmap bitmap) {
        if (bitmap == null) return null;
        ImageView snapshot = new ImageView(activity);
        snapshot.setImageBitmap(bitmap);
        snapshot.setScaleType(ImageView.ScaleType.FIT_XY);
        snapshot.setClickable(true);
        snapshot.setFocusable(false);
        snapshotBitmap = bitmap;
        return snapshot;
    }

    private ImageView captureSoftwareSnapshot() {
        if (screenRoot == null) return null;
        int width = screenRoot.getWidth();
        int height = screenRoot.getHeight();
        if (width <= 0 || height <= 0) return null;
        try {
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            screenRoot.draw(canvas);
            return buildSnapshotView(bitmap);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void captureScreenSnapshotAsync(final SnapshotCallback callback) {
        if (screenRoot == null) {
            callback.onSnapshot(null);
            return;
        }
        int width = screenRoot.getWidth();
        int height = screenRoot.getHeight();
        if (width <= 0 || height <= 0) {
            callback.onSnapshot(null);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            final Bitmap bitmap;
            try {
                bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            } catch (Throwable ignored) {
                callback.onSnapshot(captureSoftwareSnapshot());
                return;
            }
            final int copyToken = ++token;
            int[] location = new int[2];
            screenRoot.getLocationInWindow(location);
            Rect source = new Rect(location[0], location[1],
                    location[0] + width, location[1] + height);
            try {
                PixelCopy.request(activity.getWindow(), source, bitmap, result -> {
                    if (isDestroyed() || copyToken != token) {
                        if (!bitmap.isRecycled()) bitmap.recycle();
                        return;
                    }
                    if (result == PixelCopy.SUCCESS) {
                        callback.onSnapshot(buildSnapshotView(bitmap));
                    } else {
                        if (!bitmap.isRecycled()) bitmap.recycle();
                        callback.onSnapshot(captureSoftwareSnapshot());
                    }
                }, new Handler(Looper.getMainLooper()));
                return;
            } catch (Throwable ignored) {
                if (!bitmap.isRecycled()) bitmap.recycle();
            }
        }
        callback.onSnapshot(captureSoftwareSnapshot());
    }

    void runForward(final Runnable navigation) {
        animating = true;
        captureScreenSnapshotAsync(snapshot -> {
            if (isDestroyed()) {
                recycleSnapshot(snapshot);
                return;
            }
            animating = false;
            if (snapshot != null) prepareForwardTransition(snapshot);
            navigation.run();
            if (snapshot != null) startForwardTransition(snapshot);
        });
    }

    void runBack(final Runnable navigation) {
        animating = true;
        captureScreenSnapshotAsync(snapshot -> {
            if (isDestroyed()) {
                recycleSnapshot(snapshot);
                return;
            }
            animating = false;
            if (snapshot != null) prepareBackTransition(snapshot);
            navigation.run();
            if (snapshot != null) startBackTransition(snapshot);
        });
    }

    private void recycleSnapshot(ImageView snapshot) {
        if (snapshot != null && snapshot == snapshotView) {
            finishTransition();
        } else if (snapshotBitmap != null) {
            if (!snapshotBitmap.isRecycled()) snapshotBitmap.recycle();
            snapshotBitmap = null;
        }
        if (snapshot != null) snapshot.setImageDrawable(null);
        animating = false;
    }

    private void prepareForwardTransition(ImageView snapshot) {
        if (screenRoot == null || snapshot == null) return;
        if (!(screenRoot.getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) screenRoot.getParent();
        snapshotView = snapshot;
        parent.addView(snapshot, parent.indexOfChild(screenRoot),
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        animating = true;
        screenRoot.setTranslationY(screenRoot.getHeight());
    }

    private void startForwardTransition(final ImageView snapshot) {
        if (snapshot == null || screenRoot == null) return;
        int height = screenRoot.getHeight();
        if (height <= 0) {
            finishTransition();
            return;
        }
        final ValueAnimator valueAnimator = ValueAnimator.ofFloat(height, 0f);
        valueAnimator.setDuration(320L);
        valueAnimator.setInterpolator(new DecelerateInterpolator());
        valueAnimator.addUpdateListener(animation -> {
            if (screenRoot != null) {
                screenRoot.setTranslationY((Float) animation.getAnimatedValue());
            }
        });
        valueAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animator != valueAnimator) return;
                animator = null;
                finishTransition();
            }
        });
        animator = valueAnimator;
        valueAnimator.start();
    }

    private void prepareBackTransition(ImageView snapshot) {
        if (screenRoot == null || snapshot == null) return;
        if (!(screenRoot.getParent() instanceof ViewGroup)) return;
        ViewGroup parent = (ViewGroup) screenRoot.getParent();
        snapshotView = snapshot;
        snapshot.setTranslationY(0f);
        parent.addView(snapshot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        animating = true;
    }

    private void startBackTransition(final ImageView snapshot) {
        if (snapshot == null || screenRoot == null) return;
        int height = screenRoot.getHeight();
        if (height <= 0) {
            finishTransition();
            return;
        }
        final ValueAnimator valueAnimator = ValueAnimator.ofFloat(0f, height);
        valueAnimator.setDuration(280L);
        valueAnimator.setInterpolator(new DecelerateInterpolator());
        valueAnimator.addUpdateListener(animation -> snapshot.setTranslationY(
                (Float) animation.getAnimatedValue()));
        valueAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (animator != valueAnimator) return;
                animator = null;
                finishTransition();
            }
        });
        animator = valueAnimator;
        valueAnimator.start();
    }

    private void finishTransition() {
        View snapshot = snapshotView;
        snapshotView = null;
        if (snapshot != null && snapshot.getParent() instanceof ViewGroup) {
            ((ViewGroup) snapshot.getParent()).removeView(snapshot);
        }
        if (snapshot instanceof ImageView) {
            ((ImageView) snapshot).setImageDrawable(null);
        }
        Bitmap bitmap = snapshotBitmap;
        snapshotBitmap = null;
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
        if (screenRoot != null) {
            screenRoot.setTranslationX(0f);
            screenRoot.setTranslationY(0f);
        }
        animating = false;
    }

    void cancel() {
        token++;
        ValueAnimator current = animator;
        animator = null;
        if (current != null) current.cancel();
        if (snapshotView != null || snapshotBitmap != null) {
            finishTransition();
        }
        if (screenRoot != null) {
            screenRoot.setTranslationX(0f);
            screenRoot.setTranslationY(0f);
        }
        animating = false;
    }
}
