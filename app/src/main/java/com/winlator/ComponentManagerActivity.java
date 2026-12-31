package com.winlator;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.SwitchCompat;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;

import com.winlator.compat.ComponentCatalog;
import com.winlator.compat.ComponentInstaller;
import com.winlator.compat.WinComponents;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.Shortcut;
import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.core.KeyValueSet;
import com.winlator.core.LocaleHelper;
import com.winlator.core.TarCompressorUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;

/** UI for enabling component packages per game/container and installing verified offline packages. */
public class ComponentManagerActivity extends AppCompatActivity {
    public static final String EXTRA_CONTAINER_ID = "container_id";
    public static final String EXTRA_SHORTCUT_PATH = "shortcut_path";
    public static final String EXTRA_MISSING_DLLS = "missing_dlls";
    private static final int REQUEST_PACKAGE = 4201;
    private static final String TAG = "ComponentManager";

    private Container container;
    private Shortcut shortcut;
    private String wincomponents;
    private String dbApplied;
    private LinearLayout llComponents;
    private TextView tvMissing;
    private final HashSet<String> recommended = new HashSet<>();

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.setSystemLocale(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        AppUtils.setActivityTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_component_manager);
        Toolbar toolbar = findViewById(R.id.Toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        int containerId = getIntent().getIntExtra(EXTRA_CONTAINER_ID, 0);
        container = new ContainerManager(this).getContainerById(containerId);
        if (container == null) {
            AppUtils.showToast(this, R.string.external_launch_container_not_found);
            finish();
            return;
        }
        String shortcutPath = getIntent().getStringExtra(EXTRA_SHORTCUT_PATH);
        if (shortcutPath != null && !shortcutPath.isEmpty()) {
            File file = new File(shortcutPath);
            if (file.isFile()) shortcut = new Shortcut(container, file);
        }
        if (shortcut != null) {
            wincomponents = Container.normalizeWinComponents(
                    shortcut.getExtra("wincomponents", container.getWinComponents()));
        }
        else {
            wincomponents = Container.normalizeWinComponents(container.getWinComponents());
        }
        dbApplied = container.getExtra("wincomponents", Container.FALLBACK_WINCOMPONENTS);

        TextView tvSummary = findViewById(R.id.TVSummary);
        tvSummary.setText(getString(shortcut != null
                ? R.string.component_manager_summary
                : R.string.component_manager_container_summary));
        String target = container.getName()+(shortcut != null ? " · "+shortcut.name : "");
        ((TextView)findViewById(R.id.TVTarget)).setText(getString(R.string.component_manager_target, target));

        tvMissing = findViewById(R.id.TVMissing);
        llComponents = findViewById(R.id.LLComponents);
        String[] missing = getIntent().getStringArrayExtra(EXTRA_MISSING_DLLS);
        if (missing != null && missing.length > 0) {
            StringBuilder text = new StringBuilder();
            for (String dll : missing) {
                String component = WinComponents.componentForDll(dll);
                if (!component.isEmpty()) recommended.add(component);
                if (text.length() > 0) text.append(", ");
                text.append(dll);
                String recommendation = ComponentCatalog.recommendationForDll(this, dll);
                if (!recommendation.isEmpty()) text.append(" → ").append(recommendation);
            }
            tvMissing.setText(getString(R.string.component_missing_hint, text.toString()));
            tvMissing.setVisibility(View.VISIBLE);
        }

        findViewById(R.id.BTInstallOffline).setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, v);
            menu.getMenu().add(0, 1, 0, R.string.component_install_choose_file);
            menu.getMenu().add(0, 2, 0, R.string.component_install_enter_path);
            menu.setOnMenuItemClickListener(item -> {
                if (item.getItemId() == 1) pickPackage();
                else promptPackagePath();
                return true;
            });
            menu.show();
        });
        rebuild();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void rebuild() {
        llComponents.removeAllViews();
        ArrayList<ComponentCatalog.Item> items = ComponentCatalog.getItems(this);
        String lastCategory = "";

        for (ComponentCatalog.Item item : items) {
            if (!item.category.equals(lastCategory)) {
                lastCategory = item.category;
                TextView header = new TextView(this);
                header.setText(ComponentCatalog.categoryTitle(this, item.category));
                header.setTextColor(themeColor(R.attr.colorSecondaryText));
                header.setTextSize(15);
                header.setTypeface(ResourcesCompat.getFont(this, R.font.noto_sans_sc_semibold));
                header.setPadding(0, dp(18), 0, dp(8));
                llComponents.addView(header);
            }
            llComponents.addView(buildRow(item));
        }
    }

    private View buildRow(ComponentCatalog.Item item) {
        LayoutInflater inflater = LayoutInflater.from(this);
        View row = inflater.inflate(R.layout.component_manager_item, llComponents, false);
        TextView title = row.findViewById(R.id.TVComponentTitle);
        title.setText(item.getTitle(this));

        SwitchCompat toggle = row.findViewById(R.id.SComponentEnabled);
        boolean enabled = ComponentInstaller.isEnabled(wincomponents, item.id);
        toggle.setChecked(enabled);
        toggle.setContentDescription(item.getTitle(this));

        TextView description = row.findViewById(R.id.TVComponentDesc);
        String desc = item.getDescription(this);
        WinComponents.Source source = WinComponents.getSource(this, item.id);
        if (source == null) {
            desc = desc.isEmpty() ? getString(R.string.component_no_archive)
                    : desc+"\n"+getString(R.string.component_no_archive);
        }
        description.setText(desc);

        final boolean isRecommended = recommended.contains(item.id);

        TextView status = row.findViewById(R.id.TVComponentStatus);
        Runnable refreshStatus = () -> {
            boolean checked = toggle.isChecked();
            boolean applied = new KeyValueSet(dbApplied).get(item.id, "0").equals("1");
            String state = getString(checked ? R.string.component_state_enabled : R.string.component_state_disabled);
            if (checked != applied) state += " · "+getString(R.string.component_state_pending);
            else if (checked) state += " · "+getString(R.string.component_state_applied);
            if (isRecommended) state = getString(R.string.component_recommended_short)+" · "+state;
            status.setText(state);
            status.setBackgroundResource(checked ? R.drawable.component_status_pill_on : R.drawable.component_status_pill_off);
            status.setTextColor(checked ? Color.WHITE : themeColor(R.attr.colorPrimaryText));
        };
        refreshStatus.run();

        toggle.setOnCheckedChangeListener((buttonView, isChecked) -> {
            wincomponents = ComponentInstaller.setEnabled(wincomponents, item.id, isChecked);
            if (shortcut != null) {
                shortcut.putExtra("wincomponents", wincomponents);
                shortcut.saveData();
            }
            else {
                container.setWinComponents(wincomponents);
                container.saveData();
            }
            refreshStatus.run();
        });

        AppCompatButton verify = row.findViewById(R.id.BTComponentVerify);
        if (source != null) {
            verify.setOnClickListener(v -> AppUtils.showToast(this,
                    ComponentInstaller.verify(this, item.id) ? R.string.component_verify_ok : R.string.component_verify_failed));
        }
        else {
            verify.setVisibility(View.GONE);
        }
        return row;
    }

    private int themeColor(int attr) {
        TypedValue value = new TypedValue();
        if (getTheme().resolveAttribute(attr, value, true)) {
            if (value.resourceId != 0) return ContextCompat.getColor(this, value.resourceId);
            return value.data;
        }
        return Color.GRAY;
    }

    private void pickPackage() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_PACKAGE);
    }

    private void promptPackagePath() {
        ContentDialog.prompt(this, R.string.component_install_path_title, "", path -> {
            if (path == null || path.trim().isEmpty()) return;
            File file = new File(path.trim());
            Log.i(TAG, "offline package path="+file.getAbsolutePath()+" exists="+file.isFile());
            if (!file.isFile()) {
                AppUtils.showToast(this, getString(R.string.component_install_failed,
                        getString(R.string.component_install_no_file)));
                return;
            }
            installPackageAsync(file);
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_PACKAGE || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        final File temp = FileUtils.copyUriToTempFile(this, uri, "component");
        if (temp == null) {
            AppUtils.showToast(this, R.string.component_install_extract_failed);
            return;
        }
        installPackageAsync(temp);
    }

    private void installPackageAsync(final File packageFile) {
        final Handler handler = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String error = installOfflinePackage(packageFile);
            if (error != null) Log.w(TAG, "offline package rejected: "+error);
            else Log.i(TAG, "offline package installed from "+packageFile.getAbsolutePath());
            handler.post(() -> {
                if (isFinishing()) return;
                if (error == null) {
                    AppUtils.showToast(this, R.string.component_install_ok);
                    rebuild();
                }
                else {
                    AppUtils.showToast(this, getString(R.string.component_install_failed, error));
                }
            });
        }, "component-install").start();
    }

    private String installOfflinePackage(File archive) {
        File tempDir = new File(getCacheDir(), "offline-component");
        FileUtils.delete(tempDir);
        if (!tempDir.mkdirs()) return getString(R.string.component_install_extract_failed);
        if (!TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, archive, tempDir)) {
            return getString(R.string.component_install_extract_failed);
        }
        File manifestFile = new File(tempDir, "manifest.json");
        if (!manifestFile.isFile()) {
            File[] files = tempDir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isFile() && file.getName().endsWith("manifest.json")) {
                        manifestFile = file;
                        break;
                    }
                }
            }
        }
        if (!manifestFile.isFile()) return getString(R.string.component_install_no_manifest);

        try {
            JSONObject manifest = new JSONObject(FileUtils.readString(manifestFile));
            String id = manifest.optString("id", "").trim();
            if (!id.matches("^[A-Za-z0-9_]{1,64}$")) return getString(R.string.component_install_bad_id);
            JSONArray files = manifest.optJSONArray("files");
            if (files == null || files.length() == 0) return getString(R.string.component_install_missing_hash);
            JSONArray paths = new JSONArray();
            for (int i = 0; i < files.length(); i++) {
                JSONObject entry = files.optJSONObject(i);
                if (entry == null) return getString(R.string.component_install_missing_hash);
                String path = entry.optString("path", "");
                String expected = entry.optString("sha256", "");
                if (path.isEmpty() || path.contains("..") || expected.length() != 64) {
                    return getString(R.string.component_install_missing_hash);
                }
                File target = new File(tempDir, path);
                String actual = WinComponents.sha256(target);
                if (!actual.equalsIgnoreCase(expected)) {
                    return getString(R.string.component_install_hash_mismatch, path);
                }
                paths.put(path);
            }

            File componentDir = WinComponents.getComponentDir(this);
            File destination = new File(componentDir, id+".tzst");
            if (!FileUtils.copy(archive, destination)) return getString(R.string.component_install_extract_failed);

            File metaFile = new File(componentDir, "wincomponents.json");
            JSONObject metadata = metaFile.isFile() ? new JSONObject(FileUtils.readString(metaFile)) : new JSONObject();
            JSONObject entry = new JSONObject();
            entry.put("title", manifest.optString("title", manifest.optString("name", id)));
            entry.put("version", manifest.optString("version", ""));
            entry.put("description", manifest.optString("description", ""));
            entry.put("destination", manifest.optString("destination", WinComponents.DEFAULT_DESTINATION));
            entry.put("restoreBuiltinDlls", manifest.optBoolean("restoreBuiltinDlls", false));
            entry.put("dlnames", manifest.optJSONArray("dlnames") != null ? manifest.optJSONArray("dlnames") : new JSONArray());
            entry.put("files", paths);
            if (manifest.optJSONArray("directories") != null) entry.put("directories", manifest.optJSONArray("directories"));
            entry.put("sha256", WinComponents.sha256(archive));
            metadata.put(id, entry);
            FileUtils.writeString(metaFile, metadata.toString(2));
            return null;
        }
        catch (Exception e) {
            return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
        finally {
            FileUtils.delete(tempDir);
        }
    }

    private int dp(int value) {
        return (int)(value * getResources().getDisplayMetrics().density);
    }
}
