package com.winlator.aidiag;

import android.net.Uri;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.contentdialog.ContentDialog;

public class AiDiagnosisDialog extends ContentDialog {
    private final XServerDisplayActivity activity;
    private TextView tvStatus;
    private TextView tvRules;
    private ImageView ivScreenshot;
    private Button btConfirm;
    private Button btExport;
    private AiEvidence evidence;

    public AiDiagnosisDialog(final XServerDisplayActivity activity) {
        super(activity, R.layout.ai_diagnosis_dialog);
        this.activity = activity;
        setTitle(R.string.ai_diag_title);
        setIcon(R.drawable.icon_help);
        setCancelable(true);

        tvStatus = findViewById(R.id.TVStatus);
        tvRules = findViewById(R.id.TVRules);
        ivScreenshot = findViewById(R.id.IVScreenshot);
        btConfirm = findViewById(R.id.BTConfirm);
        btExport = findViewById(R.id.BTAiExport);
        Button btSettings = findViewById(R.id.BTAiSettings);
        Button btCancel = findViewById(R.id.BTCancel);

        btConfirm.setText(R.string.ai_diag_ai_button);
        btConfirm.setEnabled(false);
        btCancel.setText(R.string.ai_diag_close);
        btExport.setEnabled(false);
        ((TextView)findViewById(R.id.TVHint)).setText(R.string.ai_diag_privacy_hint);

        btConfirm.setOnClickListener(v -> onAiClicked());
        btExport.setOnClickListener(v -> {
            if (evidence != null) AiDialogs.exportAndShare(activity, evidence);
        });
        btSettings.setOnClickListener(v -> {
            activity.startActivity(new android.content.Intent(activity, AiSettingsActivity.class));
        });

        collect();
    }

    private void collect() {
        tvStatus.setText(R.string.ai_diag_collecting);
        tvRules.setVisibility(View.GONE);
        AiEvidenceCollector.collect(activity, evidence -> {
            if (activity.isFinishing()) return;
            this.evidence = evidence;
            if (evidence == null) {
                tvStatus.setText(R.string.ai_diag_collect_failed_simple);
                return;
            }
            tvStatus.setText(evidence.toUiSummary(activity));
            String rules = evidence.rulesText(activity);
            if (!rules.isEmpty()) {
                tvRules.setText(rules);
                tvRules.setVisibility(View.VISIBLE);
            }
            else tvRules.setVisibility(View.GONE);
            if (evidence.screenshot != null) {
                ivScreenshot.setImageBitmap(evidence.screenshot);
                ivScreenshot.setVisibility(View.VISIBLE);
            }
            else ivScreenshot.setVisibility(View.GONE);
            btConfirm.setEnabled(true);
            btExport.setEnabled(true);
        });
    }

    private void onAiClicked() {
        if (evidence == null) return;
        if (!AiPrefs.hasUsableKey(activity)) {
            showNeedKeyDialog(AiKeys.hasKey(activity) ? R.string.ai_diag_key_unavailable : R.string.ai_diag_no_key);
            return;
        }
        String baseUrl = AiPrefs.getBaseUrl(activity);
        String host;
        try {
            host = Uri.parse(baseUrl).getHost();
        }
        catch (Exception e) {
            host = null;
        }
        if (host == null || host.isEmpty()) host = baseUrl;
        final String shownHost = host;
        final String model = AiPrefs.getModel(activity);

        final ContentDialog consent = new ContentDialog(activity);
        consent.setTitle(R.string.ai_diag_consent_title);
        consent.setMessage(activity.getString(R.string.ai_diag_consent_message,
                shownHost, model, AiPrefs.MAX_ACTIONS));
        ((Button)consent.findViewById(R.id.BTConfirm)).setText(R.string.ai_diag_consent_confirm);
        ((Button)consent.findViewById(R.id.BTCancel)).setText(R.string.ai_diag_cancel);
        consent.setOnConfirmCallback(() -> {
            dismiss();
            AiDiagnosisCoordinator.startManual(activity, evidence);
        });
        consent.show();
    }

    private void showNeedKeyDialog(int messageRes) {
        final ContentDialog dialog = new ContentDialog(activity);
        dialog.setTitle(R.string.ai_diag_settings);
        dialog.setMessage(messageRes);
        ((Button)dialog.findViewById(R.id.BTConfirm)).setText(R.string.ai_diag_go_settings);
        ((Button)dialog.findViewById(R.id.BTCancel)).setText(R.string.ai_diag_cancel);
        dialog.setOnConfirmCallback(() -> activity.startActivity(
                new android.content.Intent(activity, AiSettingsActivity.class)));
        dialog.show();
    }
}
