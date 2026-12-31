package com.winlator.aidiag;

import android.content.Context;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MenuItem;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.winlator.R;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.LocaleHelper;

public class AiSettingsActivity extends AppCompatActivity {
    private EditText etBaseUrl;
    private EditText etModel;
    private EditText etApiKey;
    private TextView tvKeyState;
    private TextView tvStatus;
    private TextView tvSnapshot;
    private Button btSave;
    private Button btTest;
    private Button btClearKey;
    private Button btRollback;
    private boolean working;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.setSystemLocale(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppUtils.setActivityTheme(this);
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.activity_ai_settings);
        setSupportActionBar(findViewById(R.id.Toolbar));
        setTitle(R.string.ai_settings_title);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setHomeAsUpIndicator(AppUtils.getTintedDrawable(this, R.drawable.icon_action_bar_back, R.attr.colorAccent));
        }

        etBaseUrl = findViewById(R.id.ETBaseUrl);
        etModel = findViewById(R.id.ETModel);
        etApiKey = findViewById(R.id.ETApiKey);
        tvKeyState = findViewById(R.id.TVKeyState);
        tvStatus = findViewById(R.id.TVStatus);
        tvSnapshot = findViewById(R.id.TVSnapshot);
        btSave = findViewById(R.id.BTSave);
        btTest = findViewById(R.id.BTSaveTest);
        btClearKey = findViewById(R.id.BTClearKey);
        btRollback = findViewById(R.id.BTRollback);

        etBaseUrl.setText(AiPrefs.getBaseUrl(this));
        etModel.setText(AiPrefs.getModel(this));
        etApiKey.setText("");

        btSave.setOnClickListener(v -> saveConfig());
        btTest.setOnClickListener(v -> testConfig());
        btClearKey.setOnClickListener(v -> {
            ContentDialog.confirm(this, R.string.ai_settings_clear_key_confirm, () -> {
                AiKeys.clear(this);
                etApiKey.setText("");
                refreshKeyState();
                AppUtils.showToast(this, R.string.ai_settings_key_cleared);
            });
        });
        btRollback.setOnClickListener(v -> confirmRollback());
        refreshKeyState();
        refreshSnapshot();
        if (AiPrefs.isInsecureNonLocal(AiPrefs.getBaseUrl(this))) {
            tvStatus.setText(R.string.ai_settings_http_warning);
            tvStatus.setTextColor(AppUtils.getThemeColor(this, R.attr.colorOrange));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshKeyState();
        refreshSnapshot();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void refreshKeyState() {
        boolean hasKey = AiKeys.hasKey(this);
        boolean usable = AiPrefs.hasUsableKey(this);
        if (!hasKey) tvKeyState.setText(R.string.ai_settings_key_not_saved);
        else if (usable) tvKeyState.setText(R.string.ai_settings_key_saved);
        else tvKeyState.setText(R.string.ai_diag_key_unavailable);
        etApiKey.setHint(hasKey ? getString(R.string.ai_settings_key_saved) : "");
        btClearKey.setEnabled(hasKey);
    }

    private void refreshSnapshot() {
        AiSnapshotStore.Snapshot snapshot = AiSnapshotStore.loadLatest(this);
        if (snapshot == null) {
            tvSnapshot.setText("");
            btRollback.setEnabled(false);
        }
        else {
            tvSnapshot.setText(getString(R.string.ai_settings_last_snapshot,
                    AiSnapshotStore.describe(this, snapshot)));
            btRollback.setEnabled(true);
        }
    }

    private void setWorking(boolean value) {
        working = value;
        btSave.setEnabled(!value);
        btTest.setEnabled(!value);
        btClearKey.setEnabled(!value && AiKeys.hasKey(this));
        btRollback.setEnabled(!value && AiSnapshotStore.loadLatest(this) != null);
    }

    private boolean saveConfig() {
        String baseUrl = AiPrefs.normalizeBaseUrl(etBaseUrl.getText().toString());
        String model = etModel.getText().toString().trim();
        String key = etApiKey.getText().toString().trim();
        if (!AiPrefs.isValidBaseUrl(baseUrl)) {
            showStatus(getString(R.string.ai_settings_invalid_url), true);
            return false;
        }
        if (model.isEmpty() || (key.isEmpty() && !AiKeys.hasKey(this))) {
            showStatus(getString(R.string.ai_settings_need_fields), true);
            return false;
        }
        if (!key.isEmpty()) {
            try {
                AiKeys.store(this, key);
            }
            catch (Exception e) {
                showStatus(getString(R.string.ai_settings_key_store_failed,
                        e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), true);
                return false;
            }
        }
        AiPrefs.saveBaseUrlAndModel(this, baseUrl, model);
        etBaseUrl.setText(baseUrl);
        etApiKey.setText("");
        refreshKeyState();
        String status = getString(R.string.ai_settings_saved);
        if (AiPrefs.isInsecureNonLocal(baseUrl)) status += "\n"+getString(R.string.ai_settings_http_warning);
        showStatus(status, AiPrefs.isInsecureNonLocal(baseUrl));
        return true;
    }

    private void showStatus(String text, boolean warning) {
        tvStatus.setText(text);
        tvStatus.setTextColor(AppUtils.getThemeColor(this, warning ? R.attr.colorOrange : R.attr.colorGreen));
    }

    private void testConfig() {
        if (working) return;
        if (!saveConfig()) return;
        final String baseUrl = AiPrefs.getBaseUrl(this);
        final String model = AiPrefs.getModel(this);
        final String apiKey;
        try {
            apiKey = AiPrefs.loadApiKey(this);
        }
        catch (Exception e) {
            showStatus(getString(R.string.ai_diag_key_unavailable), true);
            return;
        }
        if (apiKey == null || apiKey.isEmpty()) {
            showStatus(getString(R.string.ai_settings_need_fields), true);
            return;
        }
        setWorking(true);
        tvStatus.setTextColor(AppUtils.getThemeColor(this, R.attr.colorSecondaryText));
        tvStatus.setText(R.string.ai_settings_testing);
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String error = null;
            try {
                AiHttpClient.testImageInput(baseUrl, apiKey, model);
            }
            catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final String finalError = error;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                setWorking(false);
                if (finalError == null) {
                    showStatus(getString(R.string.ai_settings_test_ok), false);
                }
                else {
                    showStatus(getString(R.string.ai_settings_test_failed, finalError), true);
                }
            });
        }, "ai-test").start();
    }

    private void confirmRollback() {
        final AiSnapshotStore.Snapshot snapshot = AiSnapshotStore.loadLatest(this);
        if (snapshot == null) {
            AppUtils.showToast(this, R.string.ai_settings_rollback_none);
            return;
        }
        ContentDialog dialog = new ContentDialog(this);
        dialog.setTitle(R.string.ai_settings_title);
        dialog.setMessage(getString(R.string.ai_settings_rollback_confirm, snapshot.containerName));
        ((Button)dialog.findViewById(R.id.BTConfirm)).setText(R.string.ai_settings_rollback);
        dialog.setOnConfirmCallback(() -> performRollback(snapshot));
        dialog.show();
    }

    private void performRollback(final AiSnapshotStore.Snapshot snapshot) {
        setWorking(true);
        tvStatus.setTextColor(AppUtils.getThemeColor(this, R.attr.colorSecondaryText));
        tvStatus.setText(R.string.ai_settings_rollback);
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String error = null;
            try {
                AiSnapshotStore.restore(getApplicationContext(), snapshot);
                AiSession session = AiSessionStore.load(getApplicationContext());
                if (session != null && session.containerId == snapshot.containerId) {
                    AiSessionStore.clear(getApplicationContext());
                }
                AiSnapshotStore.clearLatest(getApplicationContext());
            }
            catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final String finalError = error;
            main.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                setWorking(false);
                refreshSnapshot();
                if (finalError == null) {
                    showStatus(getString(R.string.ai_settings_rollback_done), false);
                    AppUtils.showToast(this, R.string.ai_settings_rollback_done);
                }
                else {
                    showStatus(getString(R.string.ai_settings_rollback_failed, finalError), true);
                }
            });
        }, "ai-rollback").start();
    }
}
