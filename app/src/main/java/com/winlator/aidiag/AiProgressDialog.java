package com.winlator.aidiag;

import android.content.Context;
import android.view.View;
import android.widget.TextView;

import com.winlator.R;
import com.winlator.contentdialog.ContentDialog;

/** Non-cancelable progress window used while collecting evidence or waiting for the model. */
public class AiProgressDialog extends ContentDialog {
    public AiProgressDialog(Context context, String text) {
        super(context, R.layout.ai_progress_dialog);
        setTitle(R.string.ai_diag_title);
        setCancelable(false);
        View bottomBar = findViewById(R.id.LLBottomBar);
        if (bottomBar != null) bottomBar.setVisibility(View.GONE);
        TextView textView = findViewById(R.id.TVProgressText);
        if (textView != null) textView.setText(text);
    }
}
