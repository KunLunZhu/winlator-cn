package com.winlator.contentdialog;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.view.Menu;
import android.view.SubMenu;
import android.view.View;
import android.view.ViewGroup;
import android.view.LayoutInflater;
import android.widget.ArrayAdapter;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.Spinner;
import android.widget.SpinnerAdapter;
import android.widget.AdapterView;

import com.winlator.ContainerDetailFragment;
import com.winlator.MainActivity;
import com.winlator.R;
import com.winlator.ShortcutsFragment;
import com.winlator.box64.Box64Preset;
import com.winlator.box64.Box64PresetManager;
import com.winlator.compat.CompatLibrary;
import com.winlator.compat.EngineDetector;
import com.winlator.compat.ProfileTarget;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.Drive;
import com.winlator.container.DXWrappers;
import com.winlator.container.GraphicsDrivers;
import com.winlator.container.Shortcut;
import com.winlator.core.AppUtils;
import com.winlator.container.DXWrapperPicker;
import com.winlator.core.DefaultVersion;
import com.winlator.core.EnvVars;
import com.winlator.core.GeneralComponents;
import com.winlator.container.GraphicsDriverPicker;
import com.winlator.core.FileUtils;
import com.winlator.core.ImageUtils;
import com.winlator.core.StringUtils;
import com.winlator.core.WineInfo;
import com.winlator.core.WineInstaller;
import com.winlator.core.WineUtils;
import com.winlator.fex.FEXPreset;
import com.winlator.fex.FEXPresetManager;
import com.winlator.win32.WinVersions;
import com.winlator.inputcontrols.ControlsProfile;
import com.winlator.inputcontrols.InputControlsManager;
import com.winlator.widget.CPUListView;
import com.winlator.widget.EnvVarsView;
import com.winlator.win32.MSLink;
import com.winlator.win32.PEParser;
import com.winlator.winhandler.GamepadHandler;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.Executors;

public class ShortcutSettingsDialog extends ContentDialog {
    private final ShortcutsFragment fragment;
    private final Context context;
    private final Runnable onSaved;
    private final Shortcut shortcut;
    private InputControlsManager inputControlsManager;
    private Bitmap customIcon;
    private boolean clearIcon;

    public ShortcutSettingsDialog(ShortcutsFragment fragment, Shortcut shortcut) {
        this(fragment.getContext(), shortcut, fragment, null);
    }

    public ShortcutSettingsDialog(Context context, Shortcut shortcut, Runnable onSaved) {
        this(context, shortcut, null, onSaved);
    }

    private ShortcutSettingsDialog(Context context, Shortcut shortcut, ShortcutsFragment fragment, Runnable onSaved) {
        super(context, R.layout.shortcut_settings_dialog);
        this.context = context;
        this.fragment = fragment;
        this.onSaved = onSaved;
        this.shortcut = shortcut;
        setTitle(shortcut.name);
        setIcon(R.drawable.icon_settings);

        createContentView();
    }

    private void createContentView() {
        final Context context = this.context;
        inputControlsManager = new InputControlsManager(context);
        LinearLayout llContent = findViewById(R.id.LLContent);
        llContent.getLayoutParams().width = AppUtils.getPreferredDialogWidth(context);

        final EditText etName = findViewById(R.id.ETName);
        etName.setText(shortcut.name);

        final ImageView ivIconPreview = findViewById(R.id.IVIconPreview);
        final View btClearIcon = findViewById(R.id.BTClearIcon);
        final boolean iconSupported = !shortcut.iconName.isEmpty();
        final boolean appliedCustomIcon = hasCustomIcon();
        final Runnable refreshIconPreview = () -> {
            Bitmap bitmap = customIcon;
            if (bitmap == null) bitmap = clearIcon ? getOriginalIcon() : shortcut.icon;
            if (bitmap != null) ivIconPreview.setImageBitmap(bitmap);
            else ivIconPreview.setImageResource(R.drawable.container_file_link);
            btClearIcon.setVisibility(iconSupported && (customIcon != null || (appliedCustomIcon && !clearIcon)) ? View.VISIBLE : View.GONE);
        };
        refreshIconPreview.run();

        findViewById(R.id.BTSetIcon).setOnClickListener((v) -> {
            if (!iconSupported) {
                AppUtils.showToast(context, R.string.custom_icon_not_supported);
                return;
            }
            MainActivity activity = context instanceof MainActivity ? (MainActivity)context : null;
            if (activity == null) return;
            activity.setOpenFileCallback((uri) -> {
                Bitmap bitmap = ImageUtils.getBitmapFromUri(context, uri, 256);
                if (bitmap == null) {
                    AppUtils.showToast(context, R.string.unable_to_load_image);
                    return;
                }
                customIcon = bitmap;
                clearIcon = false;
                refreshIconPreview.run();
            });
            Intent intent = new Intent(Intent.ACTION_PICK);
            intent.setType("image/*");
            activity.startActivityForResult(intent, MainActivity.OPEN_FILE_REQUEST_CODE);
        });
        if (!iconSupported) findViewById(R.id.BTSetIcon).setAlpha(0.4f);

        btClearIcon.setOnClickListener((v) -> {
            customIcon = null;
            clearIcon = true;
            refreshIconPreview.run();
        });

        final EditText etExecArgs = findViewById(R.id.ETExecArgs);
        etExecArgs.setText(shortcut.getExtra("execArgs"));

        ContainerDetailFragment.loadScreenSizeSpinner(getContentView(), shortcut.getExtra("screenSize", shortcut.container.getScreenSize()));
        ContainerDetailFragment.loadScreenOrientationSpinner(getContentView(), shortcut.getExtra("screenOrientation", shortcut.container.getScreenOrientation()));
        final CompoundButton cbSwapResolution = findViewById(R.id.CBSwapResolution);
        String swapResExtra = shortcut.getExtra("swapResolution");
        cbSwapResolution.setChecked(!swapResExtra.isEmpty() ? swapResExtra.equals("true") : shortcut.container.isSwapResolution());

        final String oldGraphicsDriverConfig = shortcut.getExtra("graphicsDriverConfig", shortcut.container.getGraphicsDriverConfig());
        String selectedGraphicsDriver = shortcut.getExtra("graphicsDriver", shortcut.container.getGraphicsDriver());
        GraphicsDriverPicker graphicsDriverPicker = new GraphicsDriverPicker(findViewById(R.id.LLGraphicsDriver), selectedGraphicsDriver, oldGraphicsDriverConfig);

        String oldDXWrapperConfig = shortcut.getExtra("dxwrapperConfig", shortcut.container.getDXWrapperConfig());
        String selectedDXWrapper = shortcut.getExtra("dxwrapper", shortcut.container.getDXWrapper());
        DXWrapperPicker dxwrapperPicker = new DXWrapperPicker(findViewById(R.id.LLDXWrapper), graphicsDriverPicker, selectedDXWrapper, oldDXWrapperConfig);

        findViewById(R.id.BTHelpDXWrapper).setOnClickListener((v) -> AppUtils.showHelpBox(context, v, R.string.dxwrapper_help_content));

        final Spinner sAudioDriver = findViewById(R.id.SAudioDriver);
        AppUtils.setSpinnerSelectionFromIdentifier(sAudioDriver, shortcut.getExtra("audioDriver", shortcut.container.getAudioDriver()));

        final View vAudioDriverConfig = findViewById(R.id.BTAudioDriverConfig);
        vAudioDriverConfig.setTag(shortcut.getExtra("audioDriverConfig", shortcut.container.getAudioDriverConfig()));
        vAudioDriverConfig.setOnClickListener((v) -> (new AudioDriverConfigDialog(v)).show());

        final CompoundButton cbForceFullscreen = findViewById(R.id.CBForceFullscreen);
        cbForceFullscreen.setChecked(shortcut.getExtra("forceFullscreen", "0").equals("1"));

        final CompoundButton cbToggleFullscreen = findViewById(R.id.CBToggleFullscreen);
        cbToggleFullscreen.setChecked(shortcut.getExtra("toggleFullscreen", "0").equals("1"));

        final CompoundButton cbAutoFallback = findViewById(R.id.CBAutoFallback);
        cbAutoFallback.setChecked(!shortcut.getExtra("autoFallback", "1").equals("0"));

        final CompoundButton cbAutoProfile = findViewById(R.id.CBAutoProfile);
        cbAutoProfile.setChecked(!shortcut.getExtra("autoCapture", "1").equals("0"));

        final Spinner sBox64Version = findViewById(R.id.SBox64Version);
        String box64Version = shortcut.getExtra("box64Version", shortcut.container.getBox64Version());
        GeneralComponents.initViews(GeneralComponents.Type.BOX64, findViewById(R.id.Box64Toolbox), sBox64Version, box64Version, DefaultVersion.BOX64);

        final Spinner sBox64Preset = findViewById(R.id.SBox64Preset);
        Box64PresetManager.loadSpinner(sBox64Preset, shortcut.getExtra("box64Preset", shortcut.container.getBox64Preset()));

        final Spinner sFexPreset = findViewById(R.id.SFexPreset);
        ArrayList<FEXPreset> fexPresets = FEXPresetManager.getPresets(context);
        sFexPreset.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, fexPresets));
        String selectedFexPreset = FEXPresetManager.getPreset(context,
                shortcut.getExtra("fexPreset", shortcut.container.getExtra("fexPreset", FEXPreset.DEFAULT))).id;
        for (int i = 0; i < fexPresets.size(); i++) {
            if (fexPresets.get(i).id.equals(selectedFexPreset)) {
                sFexPreset.setSelection(i, false);
                break;
            }
        }

        final CompoundButton cbCopyDrives = findViewById(R.id.CBCopyDrives);
        cbCopyDrives.setChecked("1".equals(shortcut.getExtra("copyDrives",
                shortcut.container.getExtra("copyDrives", "0"))));

        final Spinner sGraphicsCompat = findViewById(R.id.SGraphicsCompat);
        String graphicsCompatExtra = shortcut.getExtra("graphicsCompat", "");
        int graphicsCompatPos = 0;
        if (graphicsCompatExtra.equals("gdi")) graphicsCompatPos = 1;
        else if (graphicsCompatExtra.equals(DXWrappers.CNC_DDRAW)) graphicsCompatPos = 2;
        else if (graphicsCompatExtra.equals(DXWrappers.D7VK)) graphicsCompatPos = 3;
        else if (graphicsCompatExtra.equals("dgvoodoo")) graphicsCompatPos = 4;
        sGraphicsCompat.setSelection(graphicsCompatPos, false);

        final Spinner sPerfPreset = findViewById(R.id.SPerfPreset);
        final CompoundButton cbBox64Dynacache = findViewById(R.id.CBBOX64Dynacache);
        cbBox64Dynacache.setChecked(shortcut.getExtra("box64Dynacache", "0").equals("1"));
        String perfPresetExtra = shortcut.getExtra("perfPreset", "");
        int perfPresetPos = 0;
        if (perfPresetExtra.equals("performance")) perfPresetPos = 1;
        else if (perfPresetExtra.equals("balanced")) perfPresetPos = 2;
        else if (perfPresetExtra.equals("stability")) perfPresetPos = 3;
        else if (perfPresetExtra.equals("battery")) perfPresetPos = 4;
        sPerfPreset.setSelection(perfPresetPos, false);
        sPerfPreset.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position <= 0) return;
                String presetId;
                boolean dynacache;
                switch (position) {
                    case 1: presetId = Box64Preset.PERFORMANCE; dynacache = true; break;
                    case 2: presetId = Box64Preset.INTERMEDIATE; dynacache = true; break;
                    case 3: presetId = Box64Preset.STABILITY; dynacache = false; break;
                    case 4: presetId = Box64Preset.CONSERVATIVE; dynacache = false; break;
                    default: return;
                }
                selectBox64Preset(sBox64Preset, presetId);
                cbBox64Dynacache.setChecked(dynacache);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });

        final CPUListView cpuListGame = findViewById(R.id.CPUListViewGame);
        final CPUListView cpuListGameWow64 = findViewById(R.id.CPUListViewGameWow64);
        String gameCpuList = shortcut.getExtra("cpuList", "");
        cpuListGame.setCheckedCPUList(!gameCpuList.isEmpty() ? gameCpuList : shortcut.container.getCPUList(true));
        String gameCpuListWow64 = shortcut.getExtra("cpuListWoW64", "");
        cpuListGameWow64.setCheckedCPUList(!gameCpuListWow64.isEmpty() ? gameCpuListWow64 : shortcut.container.getCPUListWoW64(true));

        findViewById(R.id.BTExportCompat).setOnClickListener((v) -> {
            final Context exportContext = this.context;
            final Container exportContainer = shortcut.container;
            final Shortcut exportShortcut = shortcut;
            final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
            Executors.newSingleThreadExecutor().execute(() -> {
                final EngineDetector.Info engine = EngineDetector.detect(exportContainer, exportShortcut.path);
                handler.post(() -> CompatLibrary.exportAndShare(exportContext, exportContainer,
                        ProfileTarget.forShortcut(exportShortcut), engine));
            });
        });

        findViewById(R.id.BTImportCompat).setOnClickListener((v) -> {
            MainActivity activity = context instanceof MainActivity ? (MainActivity)context : null;
            if (activity == null) return;
            activity.setOpenFileCallback((uri) -> {
                final Context importContext = context;
                final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
                Executors.newSingleThreadExecutor().execute(() -> {
                    CompatLibrary.ImportResult result = CompatLibrary.importFromUri(importContext, uri);
                    handler.post(() -> {
                        if (result.error != null) {
                            AppUtils.showToast(importContext, result.error);
                            return;
                        }
                        StringBuilder titles = new StringBuilder();
                        for (int i = 0; i < result.titles.size() && i < 3; i++) {
                            if (titles.length() > 0) titles.append(", ");
                            titles.append(result.titles.get(i));
                        }
                        if (result.titles.size() > 3) titles.append("…");
                        String message = importContext.getString(R.string.compat_import_success, result.total(), titles.toString());
                        if (result.droppedSettings > 0) {
                            message += "\n"+importContext.getString(R.string.compat_import_overrides_dropped, result.droppedSettings);
                        }
                        AppUtils.showToast(importContext, message);
                    });
                });
            });
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            activity.startActivityForResult(intent, MainActivity.OPEN_FILE_REQUEST_CODE);
        });

        findViewById(R.id.BTManageCompat).setOnClickListener((v) -> {
            ArrayList<CompatLibrary.Profile> profiles = CompatLibrary.loadUserProfiles(context);
            if (profiles.isEmpty()) {
                AppUtils.showToast(context, R.string.compat_manage_empty);
                return;
            }
            String[] items = new String[profiles.size()];
            for (int i = 0; i < profiles.size(); i++) {
                items[i] = profiles.get(i).title+" · "+profiles.get(i).id;
            }
            ContentDialog.showSelectionList(context, R.string.compat_manage_title, items, false, (positions) -> {
                if (positions.isEmpty()) return;
                CompatLibrary.Profile profile = profiles.get(positions.get(0));
                ContentDialog dialog = new ContentDialog(context);
                dialog.setMessage(context.getString(R.string.compat_delete_confirm, profile.title));
                dialog.setOnConfirmCallback(() -> {
                    if (CompatLibrary.removeUserProfile(context, profile.id)) {
                        AppUtils.showToast(context, R.string.compat_delete_done);
                    }
                });
                dialog.show();
            });
        });

        final Spinner sControlsProfile = findViewById(R.id.SControlsProfile);
        loadControlsProfileSpinner(sControlsProfile, shortcut.getExtra("controlsProfile", shortcut.container.getExtra("controlsProfile", "0")));

        final Spinner sWinVersion = findViewById(R.id.SWinVersion);
        WinVersions.WinVersion[] winVersions = WinVersions.getWinVersions();
        ArrayList<String> winVersionItems = new ArrayList<>();
        winVersionItems.add(context.getString(R.string.follow_container));
        int selectedWinVersion = 0;
        String winVersionExtra = shortcut.getExtra("winVersion", "");
        for (int i = 0; i < winVersions.length; i++) {
            winVersionItems.add(winVersions[i].description);
            if (winVersions[i].version.equals(winVersionExtra)) selectedWinVersion = i + 1;
        }
        sWinVersion.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, winVersionItems));
        sWinVersion.setSelection(selectedWinVersion, false);

        final Spinner sWineVersion = findViewById(R.id.SWineVersion);
        ArrayList<WineInfo> wineInfos = WineInstaller.getInstalledWineInfos(context);
        ArrayList<String> wineVersionItems = new ArrayList<>();
        wineVersionItems.add(context.getString(R.string.follow_container));
        int selectedWineVersion = 0;
        String wineVersionExtra = shortcut.getExtra("wineVersion", "");
        for (int i = 0; i < wineInfos.size(); i++) {
            wineVersionItems.add(wineInfos.get(i).toString());
            if (wineInfos.get(i).identifier().equals(wineVersionExtra)) selectedWineVersion = i + 1;
        }
        sWineVersion.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, wineVersionItems));
        sWineVersion.setSelection(selectedWineVersion, false);

        final EditText etWorkingDir = findViewById(R.id.ETWorkingDir);
        etWorkingDir.setText(shortcut.getExtra("workDir", ""));
        final EditText etLocale = findViewById(R.id.ETLocale);
        etLocale.setText(shortcut.getExtra("lcAll", ""));
        final EditText etTimezone = findViewById(R.id.ETTimezone);
        etTimezone.setText(shortcut.getExtra("tz", ""));
        final Spinner sKiriKiri = findViewById(R.id.SKiriKiri);
        String kiriKiriMode = shortcut.getExtra("kirikiri", "");
        sKiriKiri.setSelection(kiriKiriMode.equals("1") ? 1 : (kiriKiriMode.equals("0") ? 2 : 0), false);
        final CompoundButton cbSeresCf = findViewById(R.id.CBSeresCf);
        cbSeresCf.setChecked(!shortcut.getExtra("seresCf", "1").equals("0"));

        final Spinner sDInputMapperType = findViewById(R.id.SDInputMapperType);
        String dinputMapperTypeExtra = shortcut.getExtra("dinputMapperType");
        if (dinputMapperTypeExtra.isEmpty()) dinputMapperTypeExtra = shortcut.container.getExtra("dinputMapperType", String.valueOf(GamepadHandler.DINPUT_MAPPER_TYPE_STANDARD));
        sDInputMapperType.setSelection(Byte.parseByte(dinputMapperTypeExtra));

        ContainerDetailFragment.createWinComponentsTab(getContentView(),
                com.winlator.container.Container.normalizeWinComponents(
                        shortcut.getExtra("wincomponents", shortcut.container.getWinComponents())));
        final EnvVarsView envVarsView = createEnvVarsTab();

        final LinearLayout shortcutDrivesParent = findViewById(R.id.LLShortcutDrives);
        final View shortcutDrivesEmpty = findViewById(R.id.TVShortcutDrivesEmpty);
        final ContainerManager shortcutContainerManager = new ContainerManager(context);
        createShortcutDrivesEditor(shortcutDrivesParent, shortcutDrivesEmpty, shortcutContainerManager);

        AppUtils.setupTabLayout(getContentView(), R.id.TabLayout, R.id.LLTabWinComponents, R.id.LLTabEnvVars, R.id.LLTabAdvanced);

        findViewById(R.id.BTNameMenu).setOnClickListener((v) -> {
            File peFile = null;
            MSLink.LinkInfo linkInfo = MSLink.extractLinkInfo(shortcut.getLinkFile());
            if (linkInfo != null) peFile = new File(WineUtils.dosToUnixPath(linkInfo.targetPath, shortcut.container));
            if (peFile == null) return;

            PEParser.FileVersionInfo fileVersionInfo = PEParser.getFileVersionInfo(peFile);
            if (fileVersionInfo != null && !fileVersionInfo.FileDescription.isEmpty() &&
                                           !fileVersionInfo.OriginalFilename.isEmpty()) {
                PopupMenu popupMenu = AppUtils.createPopupMenu(context, v);
                Menu menu = popupMenu.getMenu();
                menu.add(fileVersionInfo.FileDescription);
                menu.add(FileUtils.getBasename(fileVersionInfo.OriginalFilename));
                popupMenu.setOnMenuItemClickListener((menuItem) -> {
                    etName.setText(String.valueOf(menuItem.getTitle()));
                    return true;
                });
                AppUtils.showPopupMenu(popupMenu, v);
            }
        });

        findViewById(R.id.BTExtraArgsMenu).setOnClickListener((v) -> {
            PopupMenu popupMenu = AppUtils.createPopupMenu(context, v);
            popupMenu.inflate(R.menu.extra_args_popup_menu);
            popupMenu.setOnMenuItemClickListener((menuItem) -> {
            String value = String.valueOf(menuItem.getTitle());
            String execArgs = etExecArgs.getText().toString();
                if (!execArgs.contains(value)) etExecArgs.setText(!execArgs.isEmpty() ? execArgs+" "+value : value);
                return true;
            });
            AppUtils.showPopupMenu(popupMenu, v);
        });

        setOnConfirmCallback(() -> {
            String name = etName.getText().toString().trim();
            String graphicsDriver = graphicsDriverPicker.getGraphicsDriver();
            String dxwrapper = dxwrapperPicker.getDXWrapper();
            String dxwrapperConfig = dxwrapperPicker.getDXWrapperConfig();
            String graphicsDriverConfig = graphicsDriverPicker.getGraphicsDriverConfig();
            String audioDriverConfig = vAudioDriverConfig.getTag().toString();
            String audioDriver = StringUtils.parseIdentifier(sAudioDriver.getSelectedItem());
            String screenSize = ContainerDetailFragment.getScreenSize(getContentView());

            String execArgs = etExecArgs.getText().toString();
            shortcut.putExtra("execArgs", !execArgs.isEmpty() ? execArgs : null);
            shortcut.putExtra("screenSize", !screenSize.equals(shortcut.container.getScreenSize()) ? screenSize : null);
            String screenOrientation = ContainerDetailFragment.getScreenOrientation(getContentView());
            shortcut.putExtra("screenOrientation", !screenOrientation.equals(shortcut.container.getScreenOrientation()) ? screenOrientation : null);
            shortcut.putExtra("swapResolution", cbSwapResolution.isChecked() != shortcut.container.isSwapResolution() ? String.valueOf(cbSwapResolution.isChecked()) : null);
            shortcut.putExtra("graphicsDriver", !graphicsDriver.equals(shortcut.container.getGraphicsDriver()) ? graphicsDriver : null);
            shortcut.putExtra("dxwrapper", !dxwrapper.equals(shortcut.container.getDXWrapper()) ? dxwrapper : null);
            shortcut.putExtra("dxwrapperConfig", !dxwrapperConfig.equals(shortcut.container.getDXWrapperConfig()) ? dxwrapperConfig : null);
            shortcut.putExtra("graphicsDriverConfig", !graphicsDriverConfig.equals(shortcut.container.getGraphicsDriverConfig()) ? graphicsDriverConfig : null);
            shortcut.putExtra("audioDriver", !audioDriver.equals(shortcut.container.getAudioDriver())? audioDriver : null);
            shortcut.putExtra("audioDriverConfig", !audioDriverConfig.equals(shortcut.container.getAudioDriverConfig()) ? audioDriverConfig : null);
            shortcut.putExtra("forceFullscreen", cbForceFullscreen.isChecked() ? "1" : null);
            shortcut.putExtra("toggleFullscreen", cbToggleFullscreen.isChecked() ? "1" : null);
            shortcut.putExtra("autoFallback", cbAutoFallback.isChecked() ? null : "0");
            shortcut.putExtra("autoCapture", cbAutoProfile.isChecked() ? null : "0");

            String wincomponents = ContainerDetailFragment.getWinComponents(getContentView());
            shortcut.putExtra("wincomponents", !wincomponents.equals(shortcut.container.getWinComponents()) ? wincomponents : null);

            String envVars = envVarsView.getEnvVars();
            shortcut.putExtra("envVars", !envVars.isEmpty() ? envVars : null);

            String box64VersionSelected = StringUtils.parseIdentifier(sBox64Version.getSelectedItem());
            shortcut.putExtra("box64Version", !box64VersionSelected.equals(shortcut.container.getBox64Version()) ? box64VersionSelected : null);

            String box64Preset = Box64PresetManager.getSpinnerSelectedId(sBox64Preset);
            shortcut.putExtra("box64Preset", !box64Preset.equals(shortcut.container.getBox64Preset()) ? box64Preset : null);

            int winVersionPos = sWinVersion.getSelectedItemPosition();
            shortcut.putExtra("winVersion", winVersionPos > 0 ? winVersions[winVersionPos-1].version : null);
            int wineVersionPos = sWineVersion.getSelectedItemPosition();
            shortcut.putExtra("wineVersion", wineVersionPos > 0 && wineVersionPos <= wineInfos.size()
                    ? wineInfos.get(wineVersionPos-1).identifier() : null);
            shortcut.putExtra("workDir", nonEmpty(etWorkingDir.getText().toString().trim()));
            shortcut.putExtra("lcAll", nonEmpty(etLocale.getText().toString().trim()));
            shortcut.putExtra("tz", nonEmpty(etTimezone.getText().toString().trim()));
            int kiriKiriPos = sKiriKiri.getSelectedItemPosition();
            shortcut.putExtra("kirikiri", kiriKiriPos == 1 ? "1" : (kiriKiriPos == 2 ? "0" : null));
            shortcut.putExtra("seresCf", cbSeresCf.isChecked() ? null : "0");
            String shortcutDrives = getShortcutDrives(shortcutDrivesParent);
            shortcut.putExtra("drives", !shortcutDrives.isEmpty() &&
                    !shortcutDrives.equals(shortcut.container.getDrives()) ? shortcutDrives : null);

            ArrayList<ControlsProfile> profiles = inputControlsManager.getProfiles(true);
            int controlsProfile = sControlsProfile.getSelectedItemPosition() > 0 ? profiles.get(sControlsProfile.getSelectedItemPosition()-1).id : 0;
            // 始终显式写入（含 None 时的 "0"），以区分"显式禁用"与"从未配置(继承容器)"；启动时 getProfile(0) 返回 null 即不加载任何虚拟按键配置
            shortcut.putExtra("controlsProfile", String.valueOf(controlsProfile));

            int dinputMapperType = sDInputMapperType.getSelectedItemPosition();
            String containerDInputMapperType = shortcut.container.getExtra("dinputMapperType", String.valueOf(GamepadHandler.DINPUT_MAPPER_TYPE_STANDARD));
            shortcut.putExtra("dinputMapperType", dinputMapperType != Byte.parseByte(containerDInputMapperType) ? String.valueOf(dinputMapperType) : null);

            int graphicsCompatPosition = sGraphicsCompat.getSelectedItemPosition();
            String graphicsCompat = graphicsCompatPosition == 1 ? "gdi" :
                    graphicsCompatPosition == 2 ? DXWrappers.CNC_DDRAW :
                    graphicsCompatPosition == 3 ? DXWrappers.D7VK :
                    graphicsCompatPosition == 4 ? "dgvoodoo" : null;
            shortcut.putExtra("graphicsCompat", graphicsCompat);
            shortcut.putExtra("box64Dynacache", cbBox64Dynacache.isChecked() ? "1" : null);

            String fexPreset = ((FEXPreset)sFexPreset.getSelectedItem()).id;
            String containerFexPreset = shortcut.container.getExtra("fexPreset", FEXPreset.DEFAULT);
            shortcut.putExtra("fexPreset", fexPreset.equals(containerFexPreset) ? null : fexPreset);
            boolean containerCopyDrives = "1".equals(shortcut.container.getExtra("copyDrives", "0"));
            shortcut.putExtra("copyDrives", cbCopyDrives.isChecked() == containerCopyDrives ? null
                    : (cbCopyDrives.isChecked() ? "1" : "0"));

            String savedCpuList = cpuListGame.getCheckedCPUListAsString();
            String containerCpuList = shortcut.container.getCPUList(true);
            shortcut.putExtra("cpuList", !savedCpuList.isEmpty() && !savedCpuList.equals(containerCpuList) ? savedCpuList : null);
            String savedCpuListWow64 = cpuListGameWow64.getCheckedCPUListAsString();
            String containerCpuListWow64 = shortcut.container.getCPUListWoW64(true);
            shortcut.putExtra("cpuListWoW64", !savedCpuListWow64.isEmpty() && !savedCpuListWow64.equals(containerCpuListWow64) ? savedCpuListWow64 : null);

            String selectedBox64Preset = Box64PresetManager.getSpinnerSelectedId(sBox64Preset);
            int perfPosition = sPerfPreset.getSelectedItemPosition();
            String perfPreset = null;
            if (perfPosition == 1 && selectedBox64Preset.equals(Box64Preset.PERFORMANCE) && cbBox64Dynacache.isChecked()) perfPreset = "performance";
            else if (perfPosition == 2 && selectedBox64Preset.equals(Box64Preset.INTERMEDIATE) && cbBox64Dynacache.isChecked()) perfPreset = "balanced";
            else if (perfPosition == 3 && selectedBox64Preset.equals(Box64Preset.STABILITY) && !cbBox64Dynacache.isChecked()) perfPreset = "stability";
            else if (perfPosition == 4 && selectedBox64Preset.equals(Box64Preset.CONSERVATIVE) && !cbBox64Dynacache.isChecked()) perfPreset = "battery";
            shortcut.putExtra("perfPreset", perfPreset);

            shortcut.saveData();
            boolean iconChanged = (customIcon != null || clearIcon) && applyCustomIcon();
            if (!shortcut.name.equals(name) && !name.isEmpty()) renameShortcut(name);
            else if (iconChanged) notifyChanged();

            boolean requireRestart = graphicsDriver.equals(GraphicsDrivers.VORTEK) && VortekConfigDialog.isRequireRestart(oldGraphicsDriverConfig, graphicsDriverConfig);
            if (requireRestart) ContentDialog.confirm(context, R.string.the_settings_have_been_changed_do_you_want_to_restart_the_app, () -> AppUtils.restartApplication(context));
        });
    }

    private ArrayList<File> getIconTargetFiles() {
        ArrayList<File> targetFiles = new ArrayList<>();

        File hicolorDir = new File(shortcut.container.getRootDir(), ".local/share/icons/hicolor");
        File[] sizeDirs = hicolorDir.listFiles();
        if (sizeDirs != null) {
            for (File sizeDir : sizeDirs) {
                if (!sizeDir.isDirectory()) continue;
                File file = new File(new File(sizeDir, "apps"), shortcut.iconName+".png");
                if (file.isFile() && !targetFiles.contains(file)) targetFiles.add(file);
            }
        }

        if (shortcut.iconFile != null && shortcut.iconFile.isFile() && !targetFiles.contains(shortcut.iconFile)) {
            targetFiles.add(shortcut.iconFile);
        }

        return targetFiles;
    }

    private static File getBackupFile(File file) {
        return new File(file.getParentFile(), file.getName()+".orig");
    }

    private boolean hasCustomIcon() {
        for (File file : getIconTargetFiles()) {
            File backupFile = getBackupFile(file);
            if (backupFile.isFile() && backupFile.length() > 0) return true;
        }
        return false;
    }

    private Bitmap getOriginalIcon() {
        Bitmap bitmap = null;
        int maxSize = 0;

        for (File file : getIconTargetFiles()) {
            File backupFile = getBackupFile(file);
            if (!backupFile.isFile() || backupFile.length() == 0) continue;

            int size = getImageSize(backupFile);
            if (size > maxSize) {
                Bitmap decoded = BitmapFactory.decodeFile(backupFile.getPath());
                if (decoded != null) {
                    bitmap = decoded;
                    maxSize = size;
                }
            }
        }

        return bitmap;
    }

    private boolean applyCustomIcon() {
        final Context context = this.context;

        if (shortcut.iconName.isEmpty()) {
            AppUtils.showToast(context, R.string.custom_icon_not_supported);
            return false;
        }

        ArrayList<File> targetFiles = getIconTargetFiles();
        if (targetFiles.isEmpty()) targetFiles.add(new File(shortcut.container.getIconsDir(256), shortcut.iconName+".png"));

        for (File file : targetFiles) {
            File backupFile = getBackupFile(file);

            if (clearIcon) {
                if (backupFile.isFile()) {
                    if (backupFile.length() > 0) FileUtils.copy(backupFile, file);
                    else file.delete();
                    backupFile.delete();
                }
                continue;
            }

            if (!backupFile.isFile()) {
                try {
                    if (file.isFile()) FileUtils.copy(file, backupFile);
                    else backupFile.createNewFile();
                }
                catch (IOException e) {}
            }

            int size = getImageSize(file);
            if (size <= 0) size = Math.max(customIcon.getWidth(), customIcon.getHeight());
            if (size <= 0) size = 256;

            Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            float scale = Math.min((float)size / customIcon.getWidth(), (float)size / customIcon.getHeight());
            float width = customIcon.getWidth() * scale;
            float height = customIcon.getHeight() * scale;
            float left = (size - width) * 0.5f;
            float top = (size - height) * 0.5f;
            canvas.drawBitmap(customIcon, null, new RectF(left, top, left + width, top + height), paint);

            File parent = file.getParentFile();
            if (parent != null && !parent.isDirectory()) parent.mkdirs();

            try (FileOutputStream fos = new FileOutputStream(file)) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
            }
            catch (IOException e) {
                AppUtils.showToast(context, R.string.unable_to_load_image);
            }
            bitmap.recycle();
        }

        return true;
    }

    private static int getImageSize(File file) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getPath(), options);
        return Math.max(options.outWidth, options.outHeight);
    }

    private void renameShortcut(String newName) {
        newName = StringUtils.clearReservedChars(newName);
        File parent = shortcut.file.getParentFile();
        File newFile = new File(parent, newName+".desktop");
        if (!newFile.isFile()) shortcut.file.renameTo(newFile);

        File linkFile = new File(parent, shortcut.name+".lnk");
        if (linkFile.isFile()) {
            newFile = new File(parent, newName+".lnk");
            if (!newFile.isFile()) linkFile.renameTo(newFile);
        }
        notifyChanged();
    }

    private EnvVarsView createEnvVarsTab() {
        final View view = getContentView();
        final Context context = view.getContext();
        final EnvVarsView envVarsView = view.findViewById(R.id.EnvVarsView);
        envVarsView.setEnvVars(new EnvVars(shortcut.getExtra("envVars")));
        view.findViewById(R.id.BTAddEnvVar).setOnClickListener((v) -> (new AddEnvVarDialog(context, envVarsView)).show());
        return envVarsView;
    }

    private void createShortcutDrivesEditor(final LinearLayout parent, final View emptyTextView,
                                            final ContainerManager containerManager) {
        final Context context = this.context;
        final LayoutInflater inflater = LayoutInflater.from(context);
        final String[] driveLetters = new String[Container.MAX_DRIVE_LETTERS];
        for (int i = 0; i < driveLetters.length; i++) driveLetters[i] = ((char)(i + 68))+":";

        final String drives = shortcut.getExtra("drives", shortcut.container.getDrives());
        for (Drive drive : Container.drivesIterator(drives)) {
            addShortcutDriveRow(parent, emptyTextView, inflater, driveLetters, drive, containerManager);
        }
        if (drives.isEmpty()) emptyTextView.setVisibility(View.VISIBLE);

        findViewById(R.id.BTAddShortcutDrive).setOnClickListener((v) -> {
            if (parent.getChildCount() >= Container.MAX_DRIVE_LETTERS) return;
            String nextLetter = String.valueOf(driveLetters[parent.getChildCount()].charAt(0));
            addShortcutDriveRow(parent, emptyTextView, inflater, driveLetters,
                    new Drive(nextLetter, ""), containerManager);
        });
    }

    private void addShortcutDriveRow(final LinearLayout parent, final View emptyTextView,
                                     LayoutInflater inflater, String[] driveLetters,
                                     Drive drive, final ContainerManager containerManager) {
        final Context context = this.context;
        final View itemView = inflater.inflate(R.layout.drive_list_item, parent, false);
        Spinner spinner = itemView.findViewById(R.id.Spinner);
        spinner.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, driveLetters));
        AppUtils.setSpinnerSelectionFromValue(spinner, drive.letter+":");
        final EditText editText = itemView.findViewById(R.id.EditText);
        editText.setText(drive.path);
        itemView.findViewById(R.id.BTSearch).setOnClickListener((v) ->
                showShortcutDriveSearchPopup(v, editText, containerManager));
        itemView.findViewById(R.id.BTRemove).setOnClickListener((v) -> {
            parent.removeView(itemView);
            if (parent.getChildCount() == 0) emptyTextView.setVisibility(View.VISIBLE);
        });
        parent.addView(itemView);
        emptyTextView.setVisibility(View.GONE);
    }

    private String getShortcutDrives(LinearLayout parent) {
        String drives = "";
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            Spinner spinner = child.findViewById(R.id.Spinner);
            EditText editText = child.findViewById(R.id.EditText);
            String path = editText.getText().toString().replace(":", "").trim();
            if (!path.isEmpty()) drives += spinner.getSelectedItem()+path;
        }
        return drives;
    }

    private void showShortcutDriveSearchPopup(View anchorView, final EditText editText,
                                              final ContainerManager containerManager) {
        final Context context = this.context;
        PopupMenu popupMenu = AppUtils.createPopupMenu(context, anchorView);
        popupMenu.inflate(R.menu.drive_search_popup_menu);
        SubMenu subMenu = popupMenu.getMenu().findItem(R.id.menu_item_locations).getSubMenu();
        ArrayList<Container> containers = containerManager.getContainers();
        for (Container container : containers) {
            subMenu.add(0, 0, container.id, container.getName()+" ("+context.getString(R.string.drive_c)+")");
        }
        popupMenu.setOnMenuItemClickListener((menuItem) -> {
            switch (menuItem.getItemId()) {
                case R.id.menu_item_open_directory: {
                    MainActivity activity = context instanceof MainActivity ? (MainActivity)context : null;
                    if (activity == null) return true;
                    activity.setOpenDirectoryCallback((uri) -> {
                        String path = FileUtils.getFilePathFromUri(uri);
                        if (path != null) editText.setText(path);
                    });
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                    intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                            Uri.fromFile(Environment.getExternalStorageDirectory()));
                    activity.startActivityForResult(intent, MainActivity.OPEN_DIRECTORY_REQUEST_CODE);
                    break;
                }
                case R.id.menu_item_downloads:
                    editText.setText(AppUtils.DIRECTORY_DOWNLOADS);
                    break;
                case R.id.menu_item_internal_storage:
                    editText.setText(AppUtils.getInternalStorage());
                    break;
                default: {
                    Container container = containerManager.getContainerById(menuItem.getOrder());
                    if (container != null) {
                        editText.setText(container.getRootDir()+"/.wine/drive_c");
                    }
                    break;
                }
            }
            return true;
        });
        AppUtils.showPopupMenu(popupMenu, anchorView);
    }

    private void loadControlsProfileSpinner(Spinner spinner, String selectedValue) {
        final Context context = this.context;
        final ArrayList<ControlsProfile> profiles = inputControlsManager.getProfiles(true);
        ArrayList<String> values = new ArrayList<>();
        values.add(context.getString(R.string.none));

        int selectedPosition = 0;
        int selectedId = Integer.parseInt(selectedValue);
        for (int i = 0; i < profiles.size(); i++) {
            ControlsProfile profile = profiles.get(i);
            if (profile.id == selectedId) selectedPosition = i + 1;
            values.add(profile.getName());
        }

        spinner.setAdapter(new ArrayAdapter<>(context, android.R.layout.simple_spinner_dropdown_item, values));
        spinner.setSelection(selectedPosition, false);
    }

    private static String nonEmpty(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private void notifyChanged() {
        if (fragment != null) fragment.refreshContent();
        else if (onSaved != null) onSaved.run();
    }

    private static void selectBox64Preset(Spinner spinner, String presetId) {
        SpinnerAdapter adapter = spinner.getAdapter();
        if (adapter == null) return;
        for (int i = 0; i < adapter.getCount(); i++) {
            Object item = adapter.getItem(i);
            if (item instanceof Box64Preset && ((Box64Preset)item).id.equals(presetId)) {
                spinner.setSelection(i);
                return;
            }
        }
    }
}
