package com.markoutte.textviewer;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Collections;
import java.util.List;

/** Builds and displays the Markdown/PDF heading outline dialog. */
final class MarkdownHeadingsController {

    interface Host {
        boolean isDestroyed();
        boolean isLoading();
        boolean hasLoaded();
        boolean isPreviewActive();
        boolean isPdfDocument();
        boolean isMarkdownLike();
        boolean isCodeDocument();
        String codeText();
        int treeSitterLanguageId();
        int currentCodeLine();
        void jumpToCodeLine(int line);
        List<PdfTextExtractor.OutlineItem> pdfOutline();
        int currentPdfPage();
        ObservableWebView webView();
        void jumpToPage(int page);
        void jumpToMarkdownHeading(String id);
        void toast(int resourceId);
        int dp(int value);
        int color(int resourceId);
    }

    private final Activity activity;
    private final Host host;
    private int codeOutlineToken;

    MarkdownHeadingsController(Activity activity, Host host) {
        this.activity = activity;
        this.host = host;
    }

    void show() {
        if (!host.hasLoaded() || host.isLoading() || host.isDestroyed()) return;
        if (host.isCodeDocument()) {
            showCodeOutline();
            return;
        }
        if (!host.isPreviewActive() || host.webView() == null) {
            return;
        }
        if (host.isPdfDocument()) {
            List<PdfTextExtractor.OutlineItem> outline = host.pdfOutline();
            if (outline == null) outline = Collections.emptyList();
            if (outline.isEmpty()) {
                host.toast(R.string.markdown_no_headings);
                return;
            }
            List<HeadingNode> roots = HeadingTree.buildPdf(outline);
            HeadingNode current = HeadingTree.findCurrentPdfHeading(
                    roots, host.currentPdfPage());
            if (current != null) HeadingTree.markPath(roots, current);
            showTree(roots);
            return;
        }
        if (!host.isMarkdownLike()) return;
        String script = "(function(){"
                + "var hs=window.markdownGetHeadings?window.markdownGetHeadings():[];"
                + "var current='';"
                + "try{"
                + "var vh=window.innerHeight||document.documentElement.clientHeight||0;"
                + "var threshold=Math.min(120,Math.max(32,vh*0.18));"
                + "for(var i=0;i<hs.length;i++){"
                + "var el=document.getElementById(hs[i].id);"
                + "if(!el)continue;"
                + "var r=el.getBoundingClientRect();"
                + "if(r.width===0&&r.height===0)continue;"
                + "if(r.top<=threshold)current=hs[i].id;else break;"
                + "}"
                + "if(!current&&hs.length)current=hs[0].id;"
                + "}catch(e){}"
                + "return JSON.stringify({headings:hs,currentId:current});"
                + "})()";
        host.webView().evaluateJavascript(script, value -> {
            if (host.isDestroyed() || !host.isMarkdownLike() || !host.isPreviewActive()) {
                return;
            }
            List<String[]> headings = Collections.emptyList();
            String currentId = "";
            try {
                String decoded = DocumentSupport.decodeEvaluateString(value);
                JSONObject payload = new JSONObject(decoded == null ? "" : decoded);
                headings = HeadingTree.parseHeadingArray(payload.optJSONArray("headings"));
                currentId = payload.optString("currentId", "");
            } catch (Exception ignored) {
                headings = HeadingTree.parseMarkdownHeadings(value);
            }
            if (headings.isEmpty()) {
                host.toast(R.string.markdown_no_headings);
                return;
            }
            List<HeadingNode> roots = HeadingTree.build(headings);
            if (!HeadingTree.markPath(roots, currentId) && !roots.isEmpty()) {
                HeadingTree.markPath(roots, roots.get(0));
            }
            showTree(roots);
        });
    }

    private void showCodeOutline() {
        final String source = host.codeText();
        final int languageId = host.treeSitterLanguageId();
        if (source == null || source.isEmpty() || languageId < 0) {
            host.toast(R.string.source_no_symbols);
            return;
        }
        final int token = ++codeOutlineToken;
        AppExecutors.io().execute(() -> {
            final List<SourceOutline.Entry> entries = SourceOutline.parse(source, languageId);
            activity.runOnUiThread(() -> {
                if (token != codeOutlineToken || host.isDestroyed()
                        || !host.isCodeDocument()) {
                    return;
                }
                if (entries.isEmpty()) {
                    host.toast(R.string.source_no_symbols);
                    return;
                }
                List<HeadingNode> roots = HeadingTree.buildSource(entries);
                if (roots.isEmpty()) {
                    host.toast(R.string.source_no_symbols);
                    return;
                }
                HeadingNode current = HeadingTree.findCurrentSourceHeading(
                        roots, host.currentCodeLine());
                if (current != null) HeadingTree.markPath(roots, current);
                else HeadingTree.markPath(roots, roots.get(0));
                showTree(roots);
            });
        });
    }

    private void showTree(final List<HeadingNode> roots) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final int padding = host.dp(10);
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundResource(R.drawable.dialog_background);
        container.setPadding(padding, padding, padding, padding);

        ScrollView scroll = new ScrollView(activity) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int maxHeight = Math.max(host.dp(120),
                        (int) (WindowSize.height(activity) * 0.62f));
                int mode = View.MeasureSpec.getMode(heightMeasureSpec);
                if (mode != View.MeasureSpec.EXACTLY) {
                    heightMeasureSpec = View.MeasureSpec.makeMeasureSpec(
                            maxHeight, View.MeasureSpec.AT_MOST);
                }
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            }
        };
        scroll.setFillViewport(false);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        addRows(dialog, list, roots);
        for (HeadingNode root : roots) HeadingTree.updateVisibility(root, true);
        container.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(container);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.CENTER);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.25f);
        }
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();
        ButtonHints.install(dialog);
        if (window != null) {
            int width = Math.min(WindowSize.width(activity) - host.dp(32),
                    host.dp(520));
            window.setLayout(Math.max(host.dp(220), width),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.CENTER);
        }
        final View currentRow = HeadingTree.findCurrentRow(roots);
        if (currentRow != null) {
            scroll.postDelayed(() -> {
                if (!dialog.isShowing()) return;
                int top = Math.max(0, currentRow.getTop() - host.dp(24));
                scroll.smoothScrollTo(0, top);
            }, 80L);
        }
    }

    private void addRows(final Dialog dialog, LinearLayout list,
                         List<HeadingNode> nodes) {
        TypedValue ripple = new TypedValue();
        int rowRipple = 0;
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground,
                ripple, true) && ripple.resourceId != 0) {
            rowRipple = ripple.resourceId;
        }
        int toggleRipple = 0;
        if (activity.getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, ripple, true)
                && ripple.resourceId != 0) {
            toggleRipple = ripple.resourceId;
        }
        int primaryColor = host.color(R.color.text_primary);
        int accentColor = host.color(R.color.accent);
        int secondaryColor = host.color(R.color.text_secondary);
        int syntaxKeywordColor = host.color(R.color.syntax_keyword);
        int syntaxFunctionColor = host.color(R.color.syntax_function);
        for (final HeadingNode node : nodes) {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(host.dp(40));
            row.setClickable(true);
            row.setFocusable(true);
            row.setPadding(host.dp(2) + node.depth * host.dp(16), 0, host.dp(4), 0);
            if (node.current) {
                GradientDrawable highlight = new GradientDrawable();
                highlight.setColor(Color.argb(28, Color.red(accentColor),
                        Color.green(accentColor), Color.blue(accentColor)));
                highlight.setCornerRadius(host.dp(8));
                row.setBackground(new RippleDrawable(
                        ColorStateList.valueOf(Color.argb(48,
                                Color.red(accentColor), Color.green(accentColor),
                                Color.blue(accentColor))),
                        highlight, null));
            } else if (rowRipple != 0) {
                row.setBackgroundResource(rowRipple);
            }
            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (node.pdfPage > 0) host.jumpToPage(node.pdfPage);
                else if (node.sourceLine > 0) host.jumpToCodeLine(node.sourceLine);
                else host.jumpToMarkdownHeading(node.id);
            });

            if (!node.children.isEmpty()) {
                final ImageButton toggle = new ImageButton(activity);
                toggle.setImageResource(R.drawable.ic_chevron_down);
                toggle.setColorFilter(node.current ? accentColor : secondaryColor);
                toggle.setScaleType(ImageView.ScaleType.FIT_CENTER);
                toggle.setPadding(host.dp(5), host.dp(5), host.dp(5), host.dp(5));
                if (toggleRipple != 0) toggle.setBackgroundResource(toggleRipple);
                toggle.setRotation(node.expanded ? 0f : -90f);
                toggle.setContentDescription(node.text);
                toggle.setOnClickListener(v -> {
                    node.expanded = !node.expanded;
                    toggle.animate()
                            .rotation(node.expanded ? 0f : -90f)
                            .setDuration(120L)
                            .start();
                    for (HeadingNode child : node.children) {
                        HeadingTree.updateVisibility(child, node.expanded);
                    }
                });
                row.addView(toggle, new LinearLayout.LayoutParams(
                        host.dp(28), host.dp(32)));
            } else {
                row.addView(new View(activity), new LinearLayout.LayoutParams(
                        host.dp(28), host.dp(1)));
            }

            boolean sourceNode = node.sourceLine > 0;
            if (sourceNode) {
                ImageView icon = new ImageView(activity);
                icon.setImageResource(sourceIconRes(node.sourceKind));
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                        host.dp(18), host.dp(18));
                iconParams.leftMargin = host.dp(2);
                iconParams.rightMargin = host.dp(6);
                row.addView(icon, iconParams);
            }

            TextView text = new TextView(activity);
            if (sourceNode) {
                int elementColor = sourceKindColor(node.sourceKind, primaryColor,
                        syntaxKeywordColor, syntaxFunctionColor);
                SpannableStringBuilder label = new SpannableStringBuilder();
                String name = node.sourceName == null ? node.text : node.sourceName;
                label.append(name);
                label.setSpan(new ForegroundColorSpan(elementColor), 0, label.length(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if ("method".equals(node.sourceKind)) {
                    int start = label.length();
                    label.append("(")
                            .append(node.sourceParams == null ? "" : node.sourceParams)
                            .append(")");
                    label.setSpan(new ForegroundColorSpan(secondaryColor),
                            start, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                text.setText(label);
            } else {
                text.setText(node.text);
                text.setTextColor(node.current ? accentColor : primaryColor);
            }
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                    node.level <= 1 ? 15f : 14f);
            if (node.current || node.level <= 1) {
                text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            }
            text.setPadding(host.dp(4), host.dp(8), 0, host.dp(8));
            text.setMaxLines(2);
            text.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(text, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            node.rowView = row;
            list.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            if (!node.children.isEmpty()) addRows(dialog, list, node.children);
        }
    }
    private static int sourceIconRes(String kind) {
        if (kind == null) return R.drawable.ic_outline_class;
        switch (kind) {
            case "namespace":
                return R.drawable.ic_outline_namespace;
            case "method":
                return R.drawable.ic_outline_method;
            case "field":
                return R.drawable.ic_outline_field;
            case "impl":
                return R.drawable.ic_outline_impl;
            default:
                return R.drawable.ic_outline_class;
        }
    }

    private static int sourceKindColor(String kind, int primaryColor,
                                       int keywordColor, int functionColor) {
        if (kind == null) return primaryColor;
        switch (kind) {
            case "type":
            case "namespace":
            case "impl":
                return keywordColor;
            case "method":
                return functionColor;
            default:
                return primaryColor;
        }
    }

}
