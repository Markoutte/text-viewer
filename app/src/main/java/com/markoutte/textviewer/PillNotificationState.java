package com.markoutte.textviewer;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayDeque;

/** Shared mutable state for the in-app pill notification system. */
final class PillNotificationState {

    final ArrayDeque<PillNotifications.Message> queue = new ArrayDeque<>();

    Dialog pillDialog;
    boolean overlayRiseFromBottom;
    Activity pillActivity;
    FrameLayout pillContainer;
    TextView pillText;
    Runnable hideRunnable;
    ValueAnimator sizeAnimator;
    int generation;
    boolean hiding;
    String currentMessage = "";
    int currentDuration = PillNotifications.LENGTH_SHORT;

    LinearLayout reusedPill;
    Activity reusedPillActivity;
    TextView reusedPillText;
    View[] reusedOriginalChildren;
    LinearLayout reusedOriginalHolder;
    int reusedOriginalWidth;
    int reusedOriginalHeight;
    int reusedOriginalParamWidth;
    int reusedOriginalParamHeight;
    boolean reusedOriginalClipChildren;
    boolean reusedOriginalClipToPadding;
    float reusedOriginalTranslationY;
    View.OnLayoutChangeListener reusedLayoutListener;

    boolean foregroundPreludeActive;
    Activity foregroundPreludeActivity;
    View foregroundHiddenPill;
    Activity foregroundHiddenPillActivity;
    int foregroundHiddenPillVisibility;
    float foregroundHiddenPillTranslationY;
    float foregroundHiddenPillCenterY;

    View layoutWaitView;
    Activity layoutWaitActivity;
    ViewTreeObserver.OnGlobalLayoutListener layoutWaitListener;
    Runnable layoutWaitTimeout;

    Activity resumedActivity;
    CharSequence pendingMessage;
    int pendingDuration;
    long pendingExpiresAt;
}
