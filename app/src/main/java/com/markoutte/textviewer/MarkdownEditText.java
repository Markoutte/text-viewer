package com.markoutte.textviewer;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.widget.EditText;

/** EditText that lets Markdown mode intercept Enter before inserting a newline. */
public class MarkdownEditText extends EditText {

    public interface OnEnterListener {
        boolean onEnterPressed();
    }

    private OnEnterListener enterListener;
    private boolean handledEnterDown;

    public MarkdownEditText(Context context) {
        super(context);
    }

    public MarkdownEditText(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public MarkdownEditText(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setOnEnterListener(OnEnterListener listener) {
        enterListener = listener;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isEnterKey(keyCode) && enterListener != null
                && enterListener.onEnterPressed()) {
            handledEnterDown = true;
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (isEnterKey(keyCode) && handledEnterDown) {
            handledEnterDown = false;
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        final InputConnection base = super.onCreateInputConnection(outAttrs);
        if (base == null) return null;
        return new InputConnectionWrapper(base, true) {
            private boolean handledDown;

            @Override
            public boolean sendKeyEvent(KeyEvent event) {
                if (event != null && isEnterKey(event.getKeyCode())
                        && enterListener != null) {
                    if (event.getAction() == KeyEvent.ACTION_DOWN) {
                        if (enterListener.onEnterPressed()) {
                            handledDown = true;
                            return true;
                        }
                    } else if (event.getAction() == KeyEvent.ACTION_UP
                            && handledDown) {
                        handledDown = false;
                        return true;
                    }
                }
                return super.sendKeyEvent(event);
            }

            @Override
            public boolean commitText(CharSequence text, int newCursorPosition) {
                if (enterListener != null && isSingleNewline(text)
                        && enterListener.onEnterPressed()) {
                    return true;
                }
                return super.commitText(text, newCursorPosition);
            }
        };
    }

    private static boolean isEnterKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    private static boolean isSingleNewline(CharSequence text) {
        if (text == null) return false;
        if (text.length() == 1) return text.charAt(0) == '\n';
        return text.length() == 2 && text.charAt(0) == '\r'
                && text.charAt(1) == '\n';
    }
}
