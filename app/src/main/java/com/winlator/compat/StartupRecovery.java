package com.winlator.compat;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.aidiag.AiDialogs;
import com.winlator.aidiag.AiEvidence;
import com.winlator.aidiag.AiEvidenceCollector;
import com.winlator.aidiag.AiSession;
import com.winlator.aidiag.AiSessionStore;
import com.winlator.box64.Box64Preset;
import com.winlator.box64.Box64PresetManager;
import com.winlator.container.Container;
import com.winlator.container.DXWrappers;
import com.winlator.container.GraphicsDrivers;
import com.winlator.container.LaunchArgs;
import com.winlator.container.Shortcut;
import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.core.PreloaderDialog;
import com.winlator.xserver.XLock;
import com.winlator.xserver.XServer;
import com.winlator.xserver.Window;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Bounded, deterministic startup recovery.
 *
 * A shortcut launch is watched until a non-dialog window survives long enough to
 * be considered a successful start. If the guest exits before that happens, a
 * few known-safe setting changes are tried one at a time.
 * A successful configuration is written back to the game's shortcut profile.
 * When no combination is left, the app collects local evidence and shows a
 * readable diagnosis instead of silently returning to the launcher.
 */
public abstract class StartupRecovery {
    private static final String TAG = "StartupRecovery";
    public static final String EXTRA_ATTEMPT = "startup_recovery_attempt";
    public static final String EXTRA_BASE_OVERRIDES = "startup_recovery_base_overrides";
    public static final String EXTRA_HISTORY = "startup_recovery_history";
    public static final String EXTRA_CHANGES = "startup_recovery_changes";

    private static final int MAX_FALLBACKS = 3;
    private static final long FAILURE_WINDOW_MS = 120000L;
    private static final long SUCCESS_SETTLE_MS = 12000L;
    private static final long RETRY_DELAY_MS = 900L;

    private static final Map<XServerDisplayActivity, Session> SESSIONS =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static class Fallback {
        final String key;
        final String value;
        final String label;

        Fallback(String key, String value, String label) {
            this.key = key;
            this.value = value;
            this.label = label;
        }
    }

    private static class Session {
        final WeakReference<XServerDisplayActivity> activityRef;
        final Container container;
        final Shortcut shortcut;
        final LaunchArgs launchArgs;
        final LaunchArgs baseLaunchArgs;
        final JSONObject baseOverrides;
        final JSONObject currentOverrides;
        final List<Fallback> plan;
        final JSONArray history;
        final Runnable exitAction;
        final Handler handler = new Handler(Looper.getMainLooper());
        final long startedAt;
        final int attempt;
        final String changesLabel;
        final boolean fallbackEnabled;
        final boolean captureEnabled;
        boolean handled;
        boolean userExit;
        boolean startupConfirmed;
        boolean destroyed;
        Runnable successTimer;
        PreloaderDialog preloader;

        Session(WeakReference<XServerDisplayActivity> activityRef, Container container,
                Shortcut shortcut, LaunchArgs launchArgs, LaunchArgs baseLaunchArgs,
                JSONObject baseOverrides, JSONObject currentOverrides, List<Fallback> plan,
                JSONArray history, Runnable exitAction, long startedAt, int attempt,
                String changesLabel, boolean fallbackEnabled, boolean captureEnabled) {
            this.activityRef = activityRef;
            this.container = container;
            this.shortcut = shortcut;
            this.launchArgs = launchArgs;
            this.baseLaunchArgs = baseLaunchArgs;
            this.baseOverrides = baseOverrides;
            this.currentOverrides = currentOverrides;
            this.plan = plan;
            this.history = history;
            this.exitAction = exitAction;
            this.startedAt = startedAt;
            this.attempt = attempt;
            this.changesLabel = changesLabel;
            this.fallbackEnabled = fallbackEnabled;
            this.captureEnabled = captureEnabled;
        }
    }

    public static void onCreate(final XServerDisplayActivity activity, final Container container,
                                final Shortcut shortcut, final LaunchArgs launchArgs,
                                final Intent intent, final Runnable exitAction) {
        if (activity == null || container == null || shortcut == null || shortcut.path == null ||
                shortcut.path.isEmpty() || launchArgs == null || intent == null) {
            return;
        }
        if (SESSIONS.containsKey(activity)) return;

        // The existing AI repair flow has its own bounded restart/rollback loop.
        AiSession aiSession = AiSessionStore.load(activity);
        if (aiSession != null && !aiSession.isExpired() && aiSession.containerId == container.id) return;

        JSONObject baseOverrides = parseObject(intent.getStringExtra(EXTRA_BASE_OVERRIDES));
        if (baseOverrides == null) baseOverrides = parseObject(intent.getStringExtra(LaunchArgs.EXTRA_LAUNCH_OVERRIDES));
        if (baseOverrides == null) baseOverrides = new JSONObject();

        JSONObject currentOverrides = parseObject(intent.getStringExtra(LaunchArgs.EXTRA_LAUNCH_OVERRIDES));
        if (currentOverrides == null) {
            currentOverrides = parseObject(baseOverrides.toString());
            if (currentOverrides == null) currentOverrides = new JSONObject();
        }

        boolean hasExecPath = intent.hasExtra("exec_path");
        LaunchArgs baseLaunchArgs = new LaunchArgs(baseOverrides, shortcut, hasExecPath);
        List<Fallback> plan = buildPlan(activity, shortcut, container, baseLaunchArgs);
        int attempt = Math.max(0, Math.min(plan.size(), intent.getIntExtra(EXTRA_ATTEMPT, 0)));
        JSONArray history = parseArray(intent.getStringExtra(EXTRA_HISTORY));
        String changesLabel = intent.getStringExtra(EXTRA_CHANGES);
        if (changesLabel == null) changesLabel = labelForPlan(activity, plan, attempt);

        Session session = new Session(new WeakReference<>(activity), container, shortcut, launchArgs,
                baseLaunchArgs, baseOverrides, currentOverrides, plan, history, exitAction,
                System.currentTimeMillis(), attempt, changesLabel,
                GameProfile.isAutoFallbackEnabled(shortcut),
                GameProfile.isAutoCaptureEnabled(shortcut));
        SESSIONS.put(activity, session);
        Log.i(TAG, "watch container="+container.id+" shortcut="+shortcut.name+" attempt="+attempt+
                " plan="+plan.size()+" capture="+session.captureEnabled+" fallback="+session.fallbackEnabled);
    }

    public static void onWindowMapped(final XServerDisplayActivity activity, final Window window) {
        final Session session = SESSIONS.get(activity);
        if (session == null || session.handled || session.userExit || session.startupConfirmed) return;
        if (window == null) return;

        session.handler.post(() -> {
            if (session.destroyed || session.handled || session.userExit || session.startupConfirmed) return;
            XServerDisplayActivity current = session.activityRef.get();
            if (current == null) return;
            XServer xServer = current.getXServer();
            if (xServer == null) return;
            try (XLock lock = xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.DRAWABLE_MANAGER)) {
                if (!window.isRenderable() || window.isDesktopWindow() || window.isDialogBox()) return;
            }
            catch (Throwable ignored) {
                return;
            }
            if (session.successTimer != null) return;
            session.successTimer = () -> {
                if (session.destroyed || session.handled || session.userExit) return;
                session.startupConfirmed = true;
                Log.i(TAG, "startup confirmed, container="+session.container.id+" attempt="+session.attempt);
                onStartupConfirmed(session);
            };
            session.handler.postDelayed(session.successTimer, SUCCESS_SETTLE_MS);
        });
    }

    private static void onStartupConfirmed(Session session) {
        XServerDisplayActivity activity = session.activityRef.get();
        if (activity == null) return;

        boolean captured = false;
        boolean fallbackSaved = false;
        if (session.captureEnabled && !GameProfile.isCaptured(session.shortcut)) {
            captured = GameProfile.captureEffective(session.shortcut, session.container, session.launchArgs);
            fallbackSaved = session.attempt > 0;
            if (captured) {
                // Both cases describe the same successful state; keep the more informative message.
                if (fallbackSaved) AppUtils.showToast(activity, activity.getString(R.string.startup_fallback_profile_saved));
                else AppUtils.showToast(activity, activity.getString(R.string.startup_profile_saved));
                return;
            }
        }
        if (session.attempt > 0) {
            fallbackSaved = GameProfile.saveFallback(session.shortcut, session.container,
                    session.baseLaunchArgs, session.launchArgs);
        }
        if (fallbackSaved) AppUtils.showToast(activity, activity.getString(R.string.startup_fallback_saved));
    }

    /**
     * Called from the guest-process termination callback. Returns true when this
     * class has taken ownership of the failure (retry or diagnostics dialog).
     */
    public static boolean onGuestTerminated(XServerDisplayActivity activity, int exitCode) {
        Session session = SESSIONS.get(activity);
        if (session == null) return false;
        if (session.handled) return true;
        if (session.destroyed || session.userExit || session.startupConfirmed) return false;
        if (activity.isFinishing()) return false;

        long elapsed = System.currentTimeMillis() - session.startedAt;
        if (elapsed > FAILURE_WINDOW_MS) return false;

        session.handled = true;
        if (session.successTimer != null) {
            session.handler.removeCallbacks(session.successTimer);
            session.successTimer = null;
        }
        appendHistory(session, exitCode, elapsed);

        if (session.fallbackEnabled && session.attempt < session.plan.size() &&
                session.attempt < MAX_FALLBACKS) {
            final int nextAttempt = session.attempt + 1;
            final Fallback stage = session.plan.get(session.attempt);
            final JSONObject nextOverrides = applyPlan(session.baseOverrides, session.plan, nextAttempt);
            final String nextLabel = labelForPlan(activity, session.plan, nextAttempt);

            Intent retry = new Intent(activity.getIntent());
            retry.putExtra(LaunchArgs.EXTRA_LAUNCH_OVERRIDES, nextOverrides.toString());
            retry.putExtra(EXTRA_ATTEMPT, nextAttempt);
            retry.putExtra(EXTRA_BASE_OVERRIDES, session.baseOverrides.toString());
            retry.putExtra(EXTRA_HISTORY, session.history.toString());
            retry.putExtra(EXTRA_CHANGES, nextLabel);

            String text = activity.getString(R.string.startup_retrying,
                    formatExitCode(exitCode), nextAttempt, session.plan.size(), stage.label);
            AppUtils.showToast(activity, text);
            Log.i(TAG, "retry attempt="+nextAttempt+" stage="+stage.key+" exit="+formatExitCode(exitCode));
            session.handler.postDelayed(() -> {
                if (session.destroyed) return;
                XServerDisplayActivity current = session.activityRef.get();
                if (current == null || current.isFinishing()) return;
                current.restartSessionWithIntent(retry);
            }, RETRY_DELAY_MS);
            return true;
        }

        showDiagnostics(session, exitCode, elapsed);
        Log.i(TAG, "diagnostics attempt="+session.attempt+" exit="+formatExitCode(exitCode)+" elapsed="+elapsed);
        return true;
    }

    private static void appendHistory(Session session, int exitCode, long elapsedMs) {
        try {
            JSONObject entry = new JSONObject();
            entry.put("attempt", session.attempt + 1);
            entry.put("changes", session.changesLabel);
            entry.put("exitCode", exitCode);
            entry.put("seconds", Math.max(0, elapsedMs / 1000L));
            session.history.put(entry);
        }
        catch (JSONException ignored) {}
    }

    private static void showDiagnostics(final Session session, int exitCode, long elapsedMs) {
        final XServerDisplayActivity activity = session.activityRef.get();
        if (activity == null || activity.isFinishing()) {
            session.exitAction.run();
            return;
        }

        try {
            PreloaderDialog preloader = new PreloaderDialog(activity);
            session.preloader = preloader;
            preloader.show(R.string.startup_collecting);
        }
        catch (Throwable ignored) {}

        AiEvidenceCollector.collect(activity, evidence -> {
            if (session.destroyed) return;
            XServerDisplayActivity current = session.activityRef.get();
            if (current == null || current.isFinishing()) return;

            if (evidence != null) {
                if (containsNonAscii(session.shortcut.path)) {
                    evidence.localRules.put(current.getString(R.string.startup_hint_non_ascii_path));
                }
                try {
                    JSONObject startup = new JSONObject();
                    startup.put("exitCode", exitCode);
                    startup.put("exitCodeHex", formatExitCode(exitCode));
                    startup.put("seconds", Math.max(0, elapsedMs / 1000L));
                    startup.put("attempt", session.attempt + 1);
                    startup.put("autoFallback", session.fallbackEnabled);
                    startup.put("autoCapture", session.captureEnabled);
                    startup.put("changes", session.changesLabel);
                    startup.put("history", session.history);
                    startup.put("shortcutPath", session.shortcut.path);
                    startup.put("baseOverrides", session.baseOverrides);
                    startup.put("currentOverrides", session.currentOverrides);
                    evidence.startup = startup;
                }
                catch (JSONException ignored) {}
            }

            final String resultText = buildResultText(current, session, exitCode, evidence);
            if (evidence == null) {
                closePreloader(session);
                if (session.destroyed) return;
                if (current.isFinishing()) {
                    session.exitAction.run();
                    return;
                }
                AiDialogs.result(current,
                        current.getString(R.string.startup_diagnosis_title),
                        resultText,
                        current.getString(R.string.startup_no_diagnostics),
                        current.getString(R.string.startup_exit),
                        null,
                        session.exitAction,
                        null,
                        null,
                        false);
                return;
            }

            final Context appContext = current.getApplicationContext();
            new Thread(() -> {
                File privateZip = null;
                File publicZip = null;
                File publicTxt = null;
                try {
                    privateZip = evidence.exportPack(appContext);
                    File dir = new File(AppUtils.DIRECTORY_DOWNLOADS, "WinlatorCN-Diagnostics");
                    if (dir.isDirectory() || dir.mkdirs()) {
                        String base = privateZip.getName().replace(".zip", "");
                        File targetZip = new File(dir, privateZip.getName());
                        if (FileUtils.copy(privateZip, targetZip)) publicZip = targetZip;
                        File targetTxt = new File(dir, base+".txt");
                        if (FileUtils.writeString(targetTxt, resultText)) publicTxt = targetTxt;
                    }
                }
                catch (Throwable ignored) {}

                final File savedZip = publicZip != null ? publicZip : privateZip;
                final File savedTxt = publicTxt;
                session.handler.post(() -> {
                    closePreloader(session);
                    if (session.destroyed) return;
                    XServerDisplayActivity currentActivity = session.activityRef.get();
                    if (currentActivity == null || currentActivity.isFinishing()) {
                        session.exitAction.run();
                        return;
                    }
                    String note;
                    if (savedTxt != null) {
                        note = currentActivity.getString(R.string.startup_diag_saved_as, savedTxt.getAbsolutePath());
                    }
                    else if (savedZip != null) {
                        note = currentActivity.getString(R.string.startup_diag_saved_as, savedZip.getAbsolutePath());
                    }
                    else {
                        note = currentActivity.getString(R.string.startup_diag_save_failed);
                    }
                    AiDialogs.result(currentActivity,
                            currentActivity.getString(R.string.startup_diagnosis_title),
                            resultText,
                            note,
                            currentActivity.getString(R.string.startup_exit),
                            null,
                            session.exitAction,
                            null,
                            evidence,
                            false);
                });
            }, "startup-diagnostics").start();
        });
    }

    private static String buildResultText(Context context, Session session, int exitCode, AiEvidence evidence) {
        StringBuilder text = new StringBuilder();
        text.append(context.getString(R.string.startup_failure_summary)).append('\n');
        text.append(context.getString(R.string.startup_exit_code)).append(": ")
                .append(formatExitCode(exitCode)).append("\n\n");

        if (evidence != null) {
            String rules = evidence.rulesText(context);
            if (!rules.isEmpty()) text.append(rules).append("\n\n");
            else text.append(context.getString(R.string.startup_generic_hint)).append("\n\n");
        }

        if (session.history.length() > 0) {
            text.append(context.getString(R.string.startup_attempts_header)).append(":\n");
            for (int i = 0; i < session.history.length(); i++) {
                JSONObject item = session.history.optJSONObject(i);
                if (item == null) continue;
                text.append("• ").append(context.getString(R.string.startup_attempt_line,
                        item.optInt("attempt"),
                        item.optString("changes", ""),
                        formatExitCode(item.optInt("exitCode", 0)),
                        item.optInt("seconds", 0))).append('\n');
            }
            text.append('\n');
        }

        if (evidence != null) {
            text.append(evidence.toUiSummary(context));
        }
        else {
            text.append(context.getString(R.string.startup_no_diagnostics));
        }
        return text.toString().trim();
    }

    public static void onUserExit(XServerDisplayActivity activity) {
        Session session = SESSIONS.remove(activity);
        if (session == null) return;
        session.userExit = true;
        session.handler.removeCallbacksAndMessages(null);
        closePreloader(session);
    }

    public static void onDestroy(XServerDisplayActivity activity) {
        Session session = SESSIONS.remove(activity);
        if (session == null) return;
        session.destroyed = true;
        session.handler.removeCallbacksAndMessages(null);
        closePreloader(session);
    }

    private static void closePreloader(Session session) {
        if (session.preloader != null) {
            session.preloader.close();
            session.preloader = null;
        }
    }

    private static JSONObject parseObject(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            return new JSONObject(json);
        }
        catch (JSONException e) {
            return null;
        }
    }

    private static JSONArray parseArray(String json) {
        if (json == null || json.trim().isEmpty()) return new JSONArray();
        try {
            return new JSONArray(json);
        }
        catch (JSONException e) {
            return new JSONArray();
        }
    }

    private static List<Fallback> buildPlan(Context context, Shortcut shortcut, Container container,
                                            LaunchArgs baseArgs) {
        List<Fallback> plan = new ArrayList<>();

        String dx = baseArgs.getExtra("dxwrapper", container.getDXWrapper());
        if (DXWrappers.DXVK.equals(dx)) {
            plan.add(new Fallback("dxwrapper", DXWrappers.WINED3D,
                    context.getString(R.string.startup_fallback_label_dxwrapper,
                            DXWrappers.getName(DXWrappers.WINED3D))));
        }
        else if (DXWrappers.WINED3D.equals(dx)) {
            plan.add(new Fallback("dxwrapper", DXWrappers.DXVK,
                    context.getString(R.string.startup_fallback_label_dxwrapper,
                            DXWrappers.getName(DXWrappers.DXVK))));
        }

        String preset = baseArgs.getExtra("box64Preset", container.getBox64Preset());
        if (!Box64Preset.STABILITY.equals(preset) &&
                Box64PresetManager.getPreset(context, Box64Preset.STABILITY) != null) {
            Box64Preset stable = Box64PresetManager.getPreset(context, Box64Preset.STABILITY);
            plan.add(new Fallback("box64Preset", Box64Preset.STABILITY,
                    context.getString(R.string.startup_fallback_label_box64,
                            stable != null ? stable.name : Box64Preset.STABILITY)));
        }

        String[] drivers = GraphicsDrivers.parseIdentifiers(
                baseArgs.getExtra("graphicsDriver", container.getGraphicsDriver()));
        if (GraphicsDrivers.ZINK.equals(drivers[1])) {
            String graphics = drivers[0]+","+GraphicsDrivers.VIRGL;
            plan.add(new Fallback("graphicsDriver", graphics,
                    context.getString(R.string.startup_fallback_label_graphics,
                            GraphicsDrivers.getName(drivers[0]), GraphicsDrivers.getName(GraphicsDrivers.VIRGL))));
        }

        return plan;
    }

    private static JSONObject applyPlan(JSONObject baseOverrides, List<Fallback> plan, int count) {
        JSONObject overrides = parseObject(baseOverrides.toString());
        if (overrides == null) overrides = new JSONObject();
        try {
            for (int i = 0; i < count && i < plan.size(); i++) {
                Fallback fallback = plan.get(i);
                overrides.put(fallback.key, fallback.value);
            }
        }
        catch (JSONException ignored) {}
        return overrides;
    }

    private static String labelForPlan(Context context, List<Fallback> plan, int count) {
        if (count <= 0) return context.getString(R.string.startup_attempt_original);
        StringBuilder label = new StringBuilder();
        for (int i = 0; i < count && i < plan.size(); i++) {
            if (label.length() > 0) label.append(" + ");
            label.append(plan.get(i).label);
        }
        return label.toString();
    }

    private static String formatExitCode(int exitCode) {
        return String.format(Locale.ROOT, "0x%08X", (long)exitCode & 0xffffffffL);
    }

    private static boolean containsNonAscii(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 0x7f) return true;
        }
        return false;
    }
}
