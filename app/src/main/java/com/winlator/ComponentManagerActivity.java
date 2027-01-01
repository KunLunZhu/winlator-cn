package com.winlator;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.SwitchCompat;
import androidx.appcompat.widget.Toolbar;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;

import com.winlator.compat.ComponentCatalog;
import com.winlator.compat.ComponentInstaller;
import com.winlator.compat.FexCompat;
import com.winlator.compat.WinComponents;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.DXWrappers;
import com.winlator.container.GraphicsDrivers;
import com.winlator.container.Shortcut;
import com.winlator.core.AppUtils;
import com.winlator.core.DefaultVersion;
import com.winlator.core.FileUtils;
import com.winlator.core.GeneralComponents;
import com.winlator.core.KeyValueSet;
import com.winlator.core.LocaleHelper;
import com.winlator.core.TarCompressorUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** UI for enabling component packages per game/container and installing verified offline packages. */
public class ComponentManagerActivity extends AppCompatActivity {
    public static final String EXTRA_CONTAINER_ID = "container_id";
    public static final String EXTRA_SHORTCUT_PATH = "shortcut_path";
    public static final String EXTRA_MISSING_DLLS = "missing_dlls";
    private static final int REQUEST_PACKAGE = 4201;
    private static final int REQUEST_RUNTIME = 4202;
    private static final String TAG = "ComponentManager";

    private Container container;
    private Shortcut shortcut;
    private String wincomponents;
    private String dbApplied;
    private LinearLayout llComponents;
    private TextView tvMissing;
    private final HashSet<String> recommended = new HashSet<>();
    private GeneralComponents.Type pendingRuntimeType;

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
            PopupMenu menu = AppUtils.createPopupMenu(this, v);
            menu.getMenu().add(0, 1, 0, R.string.component_install_choose_file);
            menu.getMenu().add(0, 2, 0, R.string.component_install_enter_path);
            menu.setOnMenuItemClickListener(item -> {
                if (item.getItemId() == 1) pickPackage();
                else promptPackagePath();
                return true;
            });
            AppUtils.showPopupMenu(menu, v);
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
        addRuntimeComponents();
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
            status.setTextColor(checked ? themeColor(R.attr.colorAccentText) : themeColor(R.attr.colorPrimaryText));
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

    private void addRuntimeComponents() {
        TextView header = new TextView(this);
        header.setText(R.string.component_runtime_title);
        header.setTextColor(themeColor(R.attr.colorSecondaryText));
        header.setTextSize(15);
        header.setTypeface(ResourcesCompat.getFont(this, R.font.noto_sans_sc_semibold));
        header.setPadding(0, dp(18), 0, dp(8));
        llComponents.addView(header);

        GeneralComponents.Type[] types = {
                GeneralComponents.Type.BOX64,
                GeneralComponents.Type.TURNIP,
                GeneralComponents.Type.DXVK,
                GeneralComponents.Type.WINED3D,
                GeneralComponents.Type.VKD3D,
                GeneralComponents.Type.FEX
        };
        for (GeneralComponents.Type type : types) llComponents.addView(buildRuntimeRow(type));

        TextView hint = new TextView(this);
        hint.setText(R.string.component_runtime_import_hint);
        hint.setTextColor(themeColor(R.attr.colorSecondaryText));
        hint.setTextSize(13);
        hint.setLineSpacing(0, 1.06f);
        hint.setPadding(0, dp(2), 0, dp(12));
        llComponents.addView(hint);
    }

    private View buildRuntimeRow(final GeneralComponents.Type type) {
        View row = LayoutInflater.from(this).inflate(R.layout.component_manager_runtime_item, llComponents, false);
        TextView title = row.findViewById(R.id.TVRuntimeTitle);
        TextView desc = row.findViewById(R.id.TVRuntimeDesc);
        final TextView currentView = row.findViewById(R.id.TVRuntimeCurrent);
        final Spinner spinner = row.findViewById(R.id.SRuntimeVersion);
        Button install = row.findViewById(R.id.BTRuntimeInstall);

        title.setText(runtimeTitle(type));
        desc.setText(runtimeDesc(type));

        String graphicsDriver = shortcut != null ? shortcut.getExtra("graphicsDriver", container.getGraphicsDriver()) : container.getGraphicsDriver();
        String graphicsConfig = shortcut != null ? shortcut.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig()) : container.getGraphicsDriverConfig();
        String dxwrapper = DXWrappers.parseIdentifier(shortcut != null ? shortcut.getExtra("dxwrapper", container.getDXWrapper()) : container.getDXWrapper());
        String dxConfig = shortcut != null ? shortcut.getExtra("dxwrapperConfig", container.getDXWrapperConfig()) : container.getDXWrapperConfig();
        String graphicsCompat = shortcut != null ? shortcut.getExtra("graphicsCompat", "") : "";
        String[] drivers = GraphicsDrivers.parseIdentifiers(graphicsDriver);

        final String current;
        final boolean active;
        final String configKey;
        final int configIndex;
        switch (type) {
            case BOX64:
                current = shortcut != null ? shortcut.getExtra("box64Version", container.getBox64Version()) : container.getBox64Version();
                active = true; configKey = null; configIndex = -1;
                break;
            case TURNIP:
                active = GraphicsDrivers.TURNIP.equals(drivers[0]);
                current = active ? getConfigValue(graphicsConfig, 0, "version", DefaultVersion.TURNIP) : "";
                configKey = "graphicsDriverConfig"; configIndex = 0;
                break;
            case DXVK:
                active = DXWrappers.DXVK.equals(dxwrapper);
                current = active ? getConfigValue(dxConfig, 0, "version", DefaultVersion.DXVK(drivers[0])) : "";
                configKey = "dxwrapperConfig"; configIndex = 0;
                break;
            case WINED3D:
                active = DXWrappers.WINED3D.equals(dxwrapper) || "gdi".equals(graphicsCompat);
                current = active ? getConfigValue(dxConfig, 0, "version", DefaultVersion.WINED3D) : "";
                configKey = "dxwrapperConfig"; configIndex = 0;
                break;
            case VKD3D:
                active = true;
                current = getConfigValue(dxConfig, 1, "version", DefaultVersion.VKD3D);
                configKey = "dxwrapperConfig"; configIndex = 1;
                break;
            case FEX:
                active = isArm64ecTarget();
                current = shortcut != null
                        ? shortcut.getExtra("fexVersion", container.getExtra("fexVersion", DefaultVersion.FEX))
                        : container.getExtra("fexVersion", DefaultVersion.FEX);
                configKey = null; configIndex = -1;
                break;
            default:
                return row;
        }
        currentView.setText(active ? getString(R.string.component_runtime_current, current)
                : getString(R.string.component_runtime_not_active));

        ArrayList<String> items = GeneralComponents.getBuiltinComponentNames(type);
        for (String installed : GeneralComponents.getInstalledComponentNames(type, this)) {
            if (!items.contains(installed)) items.add(installed);
        }
        if (!current.isEmpty() && !items.contains(current)) items.add(current);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items));
        if (!current.isEmpty()) AppUtils.setSpinnerSelectionFromValue(spinner, current);
        spinner.setEnabled(active);

        final String[] lastValue = {current};
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!active) return;
                String selected = String.valueOf(parent.getItemAtPosition(position));
                if (selected.equals(lastValue[0])) return;
                lastValue[0] = selected;
                applyRuntimeVersion(type, selected, configKey, configIndex);
                currentView.setText(getString(R.string.component_runtime_current, selected));
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        install.setOnClickListener(v -> {
            pendingRuntimeType = type;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQUEST_RUNTIME);
        });
        return row;
    }

    private String runtimeTitle(GeneralComponents.Type type) {
        switch (type) {
            case BOX64: return "Box64";
            case TURNIP: return "Turnip";
            case DXVK: return "DXVK";
            case WINED3D: return "WineD3D";
            case VKD3D: return "VKD3D";
            case FEX: return "FEX (ARM64EC)";
            default: return type.name();
        }
    }

    private int runtimeDesc(GeneralComponents.Type type) {
        switch (type) {
            case BOX64: return R.string.component_runtime_desc_box64;
            case TURNIP: return R.string.component_runtime_desc_turnip;
            case DXVK: return R.string.component_runtime_desc_dxvk;
            case WINED3D: return R.string.component_runtime_desc_wined3d;
            case VKD3D: return R.string.component_runtime_desc_vkd3d;
            case FEX: return R.string.component_runtime_desc_fex;
            default: return R.string.component_runtime_title;
        }
    }

    private void applyRuntimeVersion(GeneralComponents.Type type, String version, String configKey, int configIndex) {
        if (type == GeneralComponents.Type.BOX64) {
            if (shortcut != null) {
                shortcut.putExtra("box64Version", version);
                shortcut.saveData();
            }
            else {
                container.setBox64Version(version);
                container.saveData();
            }
            return;
        }
        if (type == GeneralComponents.Type.FEX) {
            if (shortcut != null) {
                shortcut.putExtra("fexVersion", version);
                shortcut.saveData();
            }
            else {
                container.putExtra("fexVersion", version);
                container.saveData();
            }
            return;
        }
        if ("graphicsDriverConfig".equals(configKey)) {
            String oldConfig = shortcut != null ? shortcut.getExtra("graphicsDriverConfig", container.getGraphicsDriverConfig())
                    : container.getGraphicsDriverConfig();
            String newConfig = setConfigValue(oldConfig, configIndex, "version", version);
            if (shortcut != null) {
                shortcut.putExtra("graphicsDriverConfig", newConfig);
                shortcut.saveData();
            }
            else {
                container.setGraphicsDriverConfig(newConfig);
                container.saveData();
            }
        }
        else if ("dxwrapperConfig".equals(configKey)) {
            String oldConfig = shortcut != null ? shortcut.getExtra("dxwrapperConfig", container.getDXWrapperConfig())
                    : container.getDXWrapperConfig();
            String newConfig = setConfigValue(oldConfig, configIndex, "version", version);
            if (shortcut != null) {
                shortcut.putExtra("dxwrapperConfig", newConfig);
                shortcut.saveData();
            }
            else {
                container.setDXWrapperConfig(newConfig);
                container.saveData();
            }
        }
    }

    private static String getConfigValue(String config, int index, String key, String fallback) {
        String[] parts = (config == null ? "" : config).split("\\|", -1);
        String part = parts.length > index ? parts[index] : "";
        return new KeyValueSet(part).get(key, fallback);
    }

    private boolean isArm64ecTarget() {
        String wineVersion = shortcut != null
                ? shortcut.getExtra("wineVersion", container.getWineVersion())
                : container.getWineVersion();
        return FexCompat.isArm64ec(wineVersion);
    }

    private static String setConfigValue(String config, int index, String key, String value) {
        String[] parts = (config == null ? "" : config).split("\\|", -1);
        String first = parts.length > 0 ? parts[0] : "";
        String second = parts.length > 1 ? parts[1] : "";
        KeyValueSet set = new KeyValueSet(index == 0 ? first : second);
        set.put(key, value);
        return (index == 0 ? set.toString() : first)+"|"+(index == 0 ? second : set.toString());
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
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        if (requestCode == REQUEST_RUNTIME && pendingRuntimeType != null) {
            installRuntimeFile(uri, pendingRuntimeType);
            return;
        }
        if (requestCode != REQUEST_PACKAGE) return;
        final File temp = FileUtils.copyUriToTempFile(this, uri, "component");
        if (temp == null) {
            AppUtils.showToast(this, R.string.component_install_extract_failed);
            return;
        }
        installPackageAsync(temp);
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        }
        catch (Exception ignored) {}
        String path = uri.getPath();
        return path != null ? new File(path).getName() : null;
    }

    private static boolean isZstdFile(File file) {
        try (FileInputStream input = new FileInputStream(file)) {
            int b0 = input.read(), b1 = input.read(), b2 = input.read(), b3 = input.read();
            return b0 == 0x28 && b1 == 0xB5 && b2 == 0x2F && b3 == 0xFD;
        }
        catch (Exception e) {
            return false;
        }
    }

    private void installRuntimeFile(final Uri uri, final GeneralComponents.Type type) {
        final String displayName = queryDisplayName(uri);
        new Thread(() -> {
            String error = null;
            String installedName = null;
            try {
                String expected = type.name().toLowerCase(Locale.ROOT);
                String name = displayName == null ? "" : displayName.toLowerCase(Locale.ROOT);
                Matcher matcher = Pattern.compile("^(box64|turnip|dxvk|vkd3d|wined3d|fex)-([A-Za-z0-9._+\\-]+)\\.tzst$").matcher(name);
                if (!matcher.matches() || !matcher.group(1).equals(expected)) {
                    error = getString(R.string.component_runtime_bad_file);
                }
                else {
                    String version = matcher.group(2);
                    File temp = FileUtils.copyUriToTempFile(this, uri, "runtime");
                    if (temp == null) error = getString(R.string.component_install_extract_failed);
                    else {
                        if (!isZstdFile(temp)) {
                            error = getString(R.string.component_install_extract_failed);
                            temp.delete();
                        }
                        else {
                            File dir = GeneralComponents.getComponentDir(type, this);
                            File dest = new File(dir, expected+"-"+version+".tzst");
                            if (dest.isFile()) dest.delete();
                            if (!FileUtils.copy(temp, dest)) error = getString(R.string.component_install_extract_failed);
                            else installedName = expected+"-"+version+".tzst";
                            temp.delete();
                        }
                    }
                }
            }
            catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final String finalError = error;
            final String finalInstalled = installedName;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (isFinishing()) return;
                if (finalError != null) {
                    AppUtils.showToast(this, getString(R.string.component_runtime_install_failed, finalError));
                }
                else {
                    AppUtils.showToast(this, getString(R.string.component_runtime_install_ok, finalInstalled));
                    rebuild();
                }
            });
        }, "runtime-install").start();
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
