package com.winlator.aidiag;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.TextView;

import com.winlator.R;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;

import java.io.File;

public abstract class AiDialogs {
    public static ContentDialog result(Activity activity, String title, String resultText, String note,
                                       String confirmText, String cancelText, Runnable onConfirm, Runnable onCancel,
                                       AiEvidence evidence, boolean cancelable) {
        final ContentDialog dialog = new ContentDialog(activity, R.layout.ai_result_dialog);
        dialog.setTitle(title);
        View root = dialog.getContentView();
        ViewGroup.LayoutParams rootParams = root.getLayoutParams();
        ScrollView scroll = dialog.findViewById(R.id.AiResultScroll);
        if (scroll != null && resultText != null && needsScrollableHeight(resultText)) {
            ViewGroup.LayoutParams scrollParams = scroll.getLayoutParams();
            if (scrollParams != null) {
                scrollParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
                scroll.setLayoutParams(scrollParams);
            }
            if (rootParams != null) {
                rootParams.height = ViewGroup.LayoutParams.MATCH_PARENT;
                root.setLayoutParams(rootParams);
            }
        }
        TextView tvResult = dialog.findViewById(R.id.TVResult);
        tvResult.setText(resultText == null ? "" : resultText);
        TextView tvNote = dialog.findViewById(R.id.TVNote);
        if (note == null || note.trim().isEmpty()) tvNote.setVisibility(View.GONE);
        else tvNote.setText(note);

        Button confirm = dialog.findViewById(R.id.BTConfirm);
        if (confirmText == null) confirm.setVisibility(View.GONE);
        else confirm.setText(confirmText);
        Button cancel = dialog.findViewById(R.id.BTCancel);
        if (cancelText == null) cancel.setVisibility(View.GONE);
        else cancel.setText(cancelText);

        Button export = dialog.findViewById(R.id.BTAiResultExport);
        if (evidence == null) export.setVisibility(View.GONE);
        else export.setOnClickListener(v -> exportAndShare(activity, evidence));

        dialog.setCancelable(cancelable);
        if (onConfirm != null) dialog.setOnConfirmCallback(onConfirm);
        if (onCancel != null) dialog.setOnCancelCallback(onCancel);
        dialog.show();
        return dialog;
    }

    private static boolean needsScrollableHeight(String text) {
        int lines = 1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') lines++;
        }
        return text.length() > 350 || lines > 6;
    }

    public static ContentDialog finalDialog(Activity activity, String title, String message, String note, AiEvidence evidence) {
        return result(activity, title, message, note,
                activity.getString(R.string.ai_diag_understood), null, null, null, evidence, true);
    }

    public static void exportAndShare(final Activity activity, final AiEvidence evidence) {
        if (activity == null || evidence == null) return;
        final Handler handler = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                final File zip = evidence.exportPack(activity.getApplicationContext());
                handler.post(() -> {
                    if (activity.isFinishing()) return;
                    AppUtils.showToast(activity, activity.getString(R.string.ai_diag_export_done, zip.getAbsolutePath()));
                    AiEvidence.share(activity, zip);
                });
            }
            catch (Exception e) {
                final String message = e.getMessage() == null ? "unknown error" : e.getMessage();
                handler.post(() -> {
                    if (activity.isFinishing()) return;
                    AppUtils.showToast(activity, activity.getString(R.string.ai_diag_export_failed, message));
                });
            }
        }, "ai-export").start();
    }
}
