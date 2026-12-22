package com.markoutte.textviewer;

import android.transition.ChangeBounds;
import android.transition.Fade;
import android.transition.Transition;
import android.transition.TransitionManager;
import android.transition.TransitionSet;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;

/** Shared expand/collapse transition for bottom action pills. */
final class PillAnimation {

    private PillAnimation() {
    }

    static void animate(View pill, boolean opening, Runnable onStart, Runnable onEnd) {
        if (pill == null || !(pill.getParent() instanceof ViewGroup)) {
            if (onStart != null) onStart.run();
            if (onEnd != null) onEnd.run();
            return;
        }
        PathInterpolator interpolator = opening
                ? new PathInterpolator(0.2f, 0.2f, 0f, 1f)
                : new PathInterpolator(0.3f, 0f, 0.1f, 1f);
        TransitionSet transition = new TransitionSet()
                .setOrdering(TransitionSet.ORDERING_TOGETHER)
                .setDuration(300L)
                .setInterpolator(interpolator);
        transition.addTransition(new Fade(Fade.OUT));
        transition.addTransition(new ChangeBounds());
        transition.addTransition(new Fade(Fade.IN));
        if (onStart != null || onEnd != null) {
            transition.addListener(new Transition.TransitionListener() {
                @Override
                public void onTransitionStart(Transition t) {
                    if (onStart != null) onStart.run();
                }

                @Override
                public void onTransitionEnd(Transition t) {
                    if (onEnd != null) onEnd.run();
                }

                @Override
                public void onTransitionCancel(Transition t) {
                }

                @Override
                public void onTransitionPause(Transition t) {
                }

                @Override
                public void onTransitionResume(Transition t) {
                }
            });
        }
        TransitionManager.beginDelayedTransition((ViewGroup) pill.getParent(), transition);
    }
}
