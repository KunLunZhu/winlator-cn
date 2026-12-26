package com.winlator.aidiag;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.container.Container;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.xserver.Window;
import com.winlator.xserver.XLock;
import com.winlator.xserver.XServer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Orchestrates evidence collection, model requests, confirmation, snapshots, restart,
 * verification and the bounded rollback loop. All UI callbacks run on the main thread.
 */
public abstract class AiDiagnosisCoordinator {
    private static final long VERIFY_SETTLE_MS = 15000;
    private static final long VERIFY_FALLBACK_MS = 90000;
    private static final long FINAL_FALLBACK_MS = 20000;

    private static final Map<XServerDisplayActivity, ActivityState> STATES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static class ActivityState {
        final Handler handler = new Handler(Looper.getMainLooper());
        boolean busy;
        boolean destroyed;
        ContentDialog progress;
        AiSession pendingVerify;
        AiSession pendingFinal;
        Runnable verifyTimer;
        Runnable finalTimer;
    }

    public static void onActivityReady(final XServerDisplayActivity activity) {
        ActivityState state = new ActivityState();
        STATES.put(activity, state);
        AiSession session;
        try {
            session = AiSessionStore.load(activity);
        }
        catch (Throwable t) {
            return;
        }
        if (session == null) return;
        Container container = activity.getContainer();
        if (container == null || session.containerId != container.id) return;
        if (session.isExpired()) {
            AiSessionStore.clear(activity);
            return;
        }

        if ("verify".equals(session.phase)) {
            state.pendingVerify = session;
            state.handler.postDelayed(() -> {
                if (state == STATES.get(activity) && !state.destroyed && !state.busy) {
                    startAutoVerification(activity, state);
                }
            }, VERIFY_FALLBACK_MS);
        }
        else if ("final".equals(session.phase)) {
            state.pendingFinal = session;
            state.handler.postDelayed(() -> showPendingFinal(activity, state), FINAL_FALLBACK_MS);
        }
        else {
            AiSessionStore.clear(activity);
        }
    }

    public static void onWindowMapped(final XServerDisplayActivity activity, final Window window) {
        final ActivityState state = STATES.get(activity);
        if (state == null || state.destroyed) return;
        state.handler.post(() -> {
            if (state != STATES.get(activity) || state.destroyed || state.busy) return;
            if (!isUsableWindow(activity, window)) return;

            if (state.pendingVerify != null) {
                if (state.verifyTimer != null) state.handler.removeCallbacks(state.verifyTimer);
                state.verifyTimer = () -> {
                    if (state == STATES.get(activity) && !state.destroyed && !state.busy && state.pendingVerify != null) {
                        startAutoVerification(activity, state);
                    }
                };
                state.handler.postDelayed(state.verifyTimer, VERIFY_SETTLE_MS);
            }

            if (state.pendingFinal != null && state.finalTimer == null) {
                state.finalTimer = () -> showPendingFinal(activity, state);
                state.handler.postDelayed(state.finalTimer, 1200);
            }
        });
    }

    public static void onActivityDestroyed(XServerDisplayActivity activity) {
        ActivityState state = STATES.remove(activity);
        if (state == null) return;
        state.destroyed = true;
        state.handler.removeCallbacksAndMessages(null);
        dismissProgress(state);
    }

    private static boolean isUsableWindow(XServerDisplayActivity activity, Window window) {
        XServer xServer = activity.getXServer();
        if (xServer == null || window == null) return false;
        try (XLock lock = xServer.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.DRAWABLE_MANAGER)) {
            if (window == xServer.windowManager.rootWindow) return false;
            if (window.isDesktopWindow() || !window.isRenderable()) return false;
            return !window.getName().isEmpty() || !window.getClassName().isEmpty() || window.isSurface();
        }
        catch (Throwable t) {
            return false;
        }
    }

    private static void startAutoVerification(final XServerDisplayActivity activity, final ActivityState state) {
        if (state.busy || state.pendingVerify == null || activity.isFinishing()) return;
        final AiSession session = state.pendingVerify;
        state.pendingVerify = null;
        if (state.verifyTimer != null) {
            state.handler.removeCallbacks(state.verifyTimer);
            state.verifyTimer = null;
        }
        state.busy = true;
        state.progress = showProgress(activity,
                activity.getString(R.string.ai_diag_verifying, session.actions, AiPrefs.MAX_ACTIONS));
        AiEvidenceCollector.collect(activity, evidence -> {
            if (state != STATES.get(activity) || state.destroyed || activity.isFinishing()) return;
            if (evidence == null) {
                dismissProgress(state);
                state.busy = false;
                AiSessionStore.clear(activity);
                AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_error_title),
                        activity.getString(R.string.ai_diag_collect_failed_simple),
                        activity.getString(R.string.ai_diag_rollback_note), null);
                return;
            }
            requestModel(activity, state, session, evidence, "verification");
        });
    }

    public static void startManual(final XServerDisplayActivity activity, final AiEvidence evidence) {
        if (activity.isFinishing() || evidence == null) return;
        ActivityState state = STATES.get(activity);
        if (state == null) {
            state = new ActivityState();
            STATES.put(activity, state);
        }
        if (state.busy) return;
        Container container = activity.getContainer();
        if (container == null) return;

        AiSession existing = AiSessionStore.load(activity);
        if (existing != null && "verify".equals(existing.phase) && !existing.isExpired() &&
                existing.containerId == container.id) {
            AppUtils.showToast(activity, activity.getString(R.string.ai_diag_verifying,
                    existing.actions, AiPrefs.MAX_ACTIONS));
            return;
        }
        if (existing != null && "final".equals(existing.phase)) {
            AiSessionStore.clear(activity);
            state.pendingFinal = null;
            if (state.finalTimer != null) {
                state.handler.removeCallbacks(state.finalTimer);
                state.finalTimer = null;
            }
        }

        AiSession session = new AiSession();
        session.id = UUID.randomUUID().toString();
        session.containerId = container.id;
        session.createdAt = System.currentTimeMillis();
        session.phase = "active";
        session.consent = true;

        state.busy = true;
        state.progress = showProgress(activity, activity.getString(R.string.ai_diag_running));
        requestModel(activity, state, session, evidence, "initial");
    }

    private static void requestModel(final XServerDisplayActivity activity, final ActivityState state,
                                     final AiSession session, final AiEvidence evidence, final String mode) {
        final Container container = activity.getContainer();
        if (container == null) {
            dismissProgress(state);
            state.busy = false;
            return;
        }
        final String endpoint;
        final String model;
        final String apiKey;
        final String error;
        String baseUrl = AiPrefs.getBaseUrl(activity);
        endpoint = AiPrefs.normalizeEndpoint(baseUrl);
        model = AiPrefs.getModel(activity);
        if (!AiPrefs.isValidBaseUrl(baseUrl)) error = "Base URL is invalid";
        else if (endpoint.isEmpty()) error = "Base URL is empty";
        else if (model.isEmpty()) error = "Model name is empty";
        else if (!AiPrefs.hasUsableKey(activity)) error = "API key is missing or unreadable";
        else error = null;
        String key;
        try {
            key = AiPrefs.loadApiKey(activity);
        }
        catch (Exception e) {
            key = "";
        }
        apiKey = key;

        new Thread(() -> {
            try {
                if (error != null || apiKey.isEmpty()) {
                    throw new AiHttpClient.AiApiException(error != null ? error : "API key is empty");
                }
                JSONObject evidenceJson = evidence.toEvidenceJson();
                evidenceJson.put("mode", mode);
                evidenceJson.put("appLanguage", Locale.getDefault().getLanguage());
                evidenceJson.put("actionsUsed", session.actions);
                evidenceJson.put("actionsRemaining", Math.max(0, AiPrefs.MAX_ACTIONS - session.actions));
                if (!session.lastErrorSignature.isEmpty()) {
                    JSONObject previous = new JSONObject();
                    previous.put("errorSignature", session.lastErrorSignature);
                    previous.put("summary", session.lastSummary);
                    evidenceJson.put("previous", previous);
                }

                String userText = "EVIDENCE_JSON:\n"+evidenceJson.toString()+
                        "\n\nReturn ONLY the single JSON object required by the system prompt.";
                JSONArray messages = AiHttpClient.messageArray(AiPrompt.SYSTEM);
                JSONObject user = new JSONObject();
                user.put("role", "user");
                user.put("content", AiHttpClient.userContent(userText,
                        evidence.imageDataUrlFull, evidence.imageDataUrlCrop));
                messages.put(user);

                String content = AiHttpClient.chat(endpoint, apiKey, model, messages);
                AiModelResult result;
                try {
                    result = AiModelResult.parse(content, activity.getApplicationContext(), container, evidence.windows);
                }
                catch (AiModelResult.FormatException formatError) {
                    messages.put(new JSONObject().put("role", "assistant").put("content", content));
                    messages.put(new JSONObject().put("role", "user").put("content", AiPrompt.REPAIR));
                    content = AiHttpClient.chat(endpoint, apiKey, model, messages);
                    result = AiModelResult.parse(content, activity.getApplicationContext(), container, evidence.windows);
                }
                evidence.modelResponse = content;
                final AiModelResult finalResult = result;
                final Handler main = new Handler(Looper.getMainLooper());
                main.post(() -> {
                    if (state != STATES.get(activity) || state.destroyed || activity.isFinishing()) return;
                    dismissProgress(state);
                    state.busy = false;
                    handleResult(activity, state, session, evidence, finalResult, mode);
                });
            }
            catch (Throwable t) {
                String message = t.getMessage();
                if (message == null || message.trim().isEmpty()) message = t.getClass().getSimpleName();
                if (message.length() > 800) message = message.substring(0, 800)+"…";
                final String finalMessage = message;
                final Handler main = new Handler(Looper.getMainLooper());
                main.post(() -> {
                    if (state != STATES.get(activity) || state.destroyed || activity.isFinishing()) return;
                    dismissProgress(state);
                    state.busy = false;
                    AiSessionStore.clear(activity);
                    String note = "verify".equals(session.phase)
                            ? activity.getString(R.string.ai_diag_rollback_note) : "";
                    AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_error_title),
                            finalMessage, note, evidence);
                });
            }
        }, "ai-request").start();
    }

    private static void handleResult(final XServerDisplayActivity activity, final ActivityState state,
                                     final AiSession session, final AiEvidence evidence,
                                     final AiModelResult result, String mode) {
        boolean hasSnapshot = !session.originalSnapshot.isEmpty();
        if (!result.blocking || "no_problem".equals(result.action)) {
            AiSessionStore.clear(activity);
            if (hasSnapshot) {
                String message = activity.getString(R.string.ai_diag_success_message, result.summary)+
                        "\n\n"+activity.getString(R.string.ai_diag_rollback_note);
                AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_success_title),
                        message, "", evidence);
            }
            else {
                AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_no_problem_title),
                        result.summary, "", evidence);
            }
            return;
        }

        boolean sameError = session.actions > 0 && !session.lastErrorSignature.isEmpty() &&
                result.errorSignature.equals(session.lastErrorSignature);
        boolean limitReached = session.actions >= AiPrefs.MAX_ACTIONS;

        switch (result.action) {
            case "propose_changes": {
                ArrayList<AiChange> applicable = result.applicableChanges();
                if (applicable.isEmpty()) {
                    rollbackOrStop(activity, session, evidence, result.summary,
                            activity.getString(R.string.ai_diag_no_dialog_changes));
                    return;
                }
                if (sameError) {
                    rollbackOrStop(activity, session, evidence, result.summary,
                            activity.getString(R.string.ai_diag_repeat_error_reason));
                    return;
                }
                if (limitReached) {
                    rollbackOrStop(activity, session, evidence, result.summary,
                            activity.getString(R.string.ai_diag_max_attempts, AiPrefs.MAX_ACTIONS));
                    return;
                }
                final String text = buildResultText(activity, result, true);
                String note = activity.getString(R.string.ai_diag_snapshot_saved)+"\n"+
                        activity.getString(R.string.ai_diag_rollback_note);
                AiDialogs.result(activity, activity.getString(R.string.ai_diag_result_title),
                        text, note, activity.getString(R.string.ai_diag_apply_button),
                        activity.getString(R.string.ai_diag_cancel),
                        () -> applyAndRestart(activity, session, evidence, result),
                        () -> cancelFlow(activity, session, evidence),
                        evidence, false);
                return;
            }
            case "click_button": {
                if (sameError) {
                    rollbackOrStop(activity, session, evidence, result.summary,
                            activity.getString(R.string.ai_diag_repeat_error_reason));
                    return;
                }
                if (limitReached) {
                    rollbackOrStop(activity, session, evidence, result.summary,
                            activity.getString(R.string.ai_diag_max_attempts, AiPrefs.MAX_ACTIONS));
                    return;
                }
                String text = buildResultText(activity, result, false);
                String confirmMessage = activity.getString(R.string.ai_diag_click_confirm_message,
                        result.clickWindowTitle, result.clickLabel)+"\n\n"+text;
                AiDialogs.result(activity, activity.getString(R.string.ai_diag_click_confirm_title),
                        confirmMessage, activity.getString(R.string.ai_diag_rollback_note),
                        activity.getString(R.string.ai_diag_click_button, result.clickLabel),
                        activity.getString(R.string.ai_diag_cancel),
                        () -> performClickAndContinue(activity, session, evidence, result),
                        () -> cancelFlow(activity, session, evidence),
                        evidence, false);
                return;
            }
            case "cannot_fix":
                rollbackOrStop(activity, session, evidence, result.summary,
                        activity.getString(R.string.ai_diag_cannot_fix_title));
                return;
            case "need_more_evidence": {
                AiSessionStore.clear(activity);
                String note = hasSnapshot ? activity.getString(R.string.ai_diag_rollback_note) : "";
                AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_need_evidence_title),
                        result.summary, note, evidence);
                return;
            }
            default:
                AiSessionStore.clear(activity);
                AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_error_title),
                        activity.getString(R.string.ai_diag_no_dialog_changes), "", evidence);
        }
    }

    private static String buildResultText(XServerDisplayActivity activity, AiModelResult result, boolean showChanges) {
        StringBuilder builder = new StringBuilder(result.summary);
        if (showChanges) {
            builder.append("\n\n").append(activity.getString(R.string.ai_diag_changed_properties)).append(":\n");
            int count = 0;
            for (AiChange change : result.changes) {
                count++;
                String label = change.label == null || change.label.isEmpty() ? change.key : change.label;
                if (change.applicable) {
                    builder.append("• ").append(label).append(": ")
                            .append(change.oldDisplay == null ? "?" : change.oldDisplay)
                            .append(" → ")
                            .append(change.newDisplay == null ? "?" : change.newDisplay);
                    if (change.reason != null && !change.reason.isEmpty()) {
                        builder.append("\n    ").append(change.reason);
                    }
                }
                else {
                    builder.append("• ").append(label).append(": ")
                            .append(change.error == null ? activity.getString(R.string.ai_diag_invalid_change, change.rawValue)
                                    : change.error);
                }
                builder.append("\n");
            }
            if (count == 0) builder.append(activity.getString(R.string.ai_diag_no_changes)).append("\n");
        }
        if (result.action.equals("click_button")) {
            builder.append("\n\n").append(activity.getString(R.string.ai_diag_click_target,
                    result.clickWindowTitle, result.clickLabel));
        }
        builder.append("\n\n").append(activity.getString(R.string.ai_diag_confidence,
                Math.round(result.confidence * 100)));
        return builder.toString();
    }

    private static void performClickAndContinue(final XServerDisplayActivity activity, final AiSession session,
                                                final AiEvidence evidence, final AiModelResult result) {
        boolean clicked = AiEvidenceCollector.injectClick(activity, result.clickWindowId, result.clickX, result.clickY);
        if (!clicked) {
            if (!session.originalSnapshot.isEmpty()) {
                rollbackAndRestart(activity, session, activity.getString(R.string.ai_diag_rollback_title),
                        activity.getString(R.string.ai_diag_rollback_message,
                                activity.getString(R.string.ai_diag_click_missing_window)+"\n"+result.summary));
            }
            else {
                AiSessionStore.clear(activity);
                AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_error_title),
                        activity.getString(R.string.ai_diag_click_failed)+"\n"+result.summary, "", evidence);
            }
            return;
        }

        session.actions++;
        session.lastErrorSignature = result.errorSignature;
        if ("verify".equals(session.phase)) AiSessionStore.save(activity, session);

        final ActivityState state = STATES.get(activity);
        if (state == null || state.destroyed) return;
        state.busy = true;
        state.progress = showProgress(activity, "verify".equals(session.phase)
                ? activity.getString(R.string.ai_diag_verifying, session.actions, AiPrefs.MAX_ACTIONS)
                : activity.getString(R.string.ai_diag_running));
        state.handler.postDelayed(() -> {
            if (state != STATES.get(activity) || state.destroyed || activity.isFinishing()) return;
            AiEvidenceCollector.collect(activity, newEvidence -> {
                if (state != STATES.get(activity) || state.destroyed || activity.isFinishing()) return;
                if (newEvidence == null) {
                    dismissProgress(state);
                    state.busy = false;
                    AiSessionStore.clear(activity);
                    AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_error_title),
                            activity.getString(R.string.ai_diag_collect_failed_simple),
                            activity.getString(R.string.ai_diag_rollback_note), null);
                    return;
                }
                requestModel(activity, state, session, newEvidence, "after_click");
            });
        }, 2500);
    }

    private static void applyAndRestart(final XServerDisplayActivity activity, final AiSession session,
                                        final AiEvidence evidence, final AiModelResult result) {
        if (activity.isFinishing()) return;
        Container container = activity.getContainer();
        if (container == null) return;
        AiSnapshotStore.Snapshot snapshot = null;
        try {
            ArrayList<AiChange> changes = result.applicableChanges();
            if (changes.isEmpty()) throw new IllegalStateException("no applicable changes");
            snapshot = AiSnapshotStore.save(activity, container, "AI auto change: "+shortText(result.summary));
            if (session.originalSnapshot.isEmpty()) session.originalSnapshot = snapshot.id;
            session.lastSnapshot = snapshot.id;
            int applied = AiChange.applyAll(container, changes);
            if (applied <= 0) throw new IllegalStateException("no changes applied");
            session.actions++;
            session.lastErrorSignature = result.errorSignature;
            session.lastSummary = result.summary;
            session.consent = true;
            session.phase = "verify";
            if (!AiSessionStore.save(activity, session)) throw new IllegalStateException("cannot persist session");
            activity.restartSessionForAi();
        }
        catch (Throwable t) {
            String message = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            if (snapshot != null) {
                try {
                    AiSnapshotStore.restore(activity, snapshot);
                }
                catch (Exception restoreError) {
                    message += "; restore failed: "+restoreError.getMessage();
                }
            }
            AiSessionStore.clear(activity);
            AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_error_title),
                    activity.getString(R.string.ai_diag_apply_failed, message),
                    activity.getString(R.string.ai_diag_rollback_note), evidence);
        }
    }

    private static void rollbackOrStop(final XServerDisplayActivity activity, final AiSession session,
                                       final AiEvidence evidence, final String summary, final String reason) {
        if (!session.originalSnapshot.isEmpty()) {
            String body = summary;
            if (reason != null && !reason.isEmpty()) body += "\n"+reason;
            String message = activity.getString(R.string.ai_diag_rollback_message,
                    body+"\n\n"+activity.getString(R.string.ai_diag_rollback_note));
            rollbackAndRestart(activity, session, activity.getString(R.string.ai_diag_rollback_title), message);
        }
        else {
            AiSessionStore.clear(activity);
            String message = activity.getString(R.string.ai_diag_stopped_message, summary, reason == null ? "" : reason);
            AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_stopped_title),
                    message, "", evidence);
        }
    }

    private static void rollbackAndRestart(final XServerDisplayActivity activity, final AiSession session,
                                           final String finalTitle, final String finalMessage) {
        if (activity.isFinishing()) return;
        try {
            AiSnapshotStore.Snapshot snapshot = AiSnapshotStore.load(activity, session.originalSnapshot);
            if (snapshot == null) throw new IllegalStateException("snapshot not found");
            AiSnapshotStore.restore(activity, snapshot);
            AiSnapshotStore.clearLatest(activity);
        }
        catch (Throwable t) {
            AiSessionStore.clear(activity);
            String message = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_error_title),
                    activity.getString(R.string.ai_diag_rollback_failed, message), "", null);
            return;
        }
        session.phase = "final";
        session.finalTitle = finalTitle;
        session.finalMessage = finalMessage;
        AiSessionStore.save(activity, session);
        AppUtils.showToast(activity, activity.getString(R.string.ai_diag_rollback_restarting));
        activity.restartSessionForAi();
    }

    private static void showPendingFinal(final XServerDisplayActivity activity, final ActivityState state) {
        if (state.destroyed || state.pendingFinal == null || activity.isFinishing()) return;
        AiSession session = state.pendingFinal;
        state.pendingFinal = null;
        if (state.finalTimer != null) {
            state.handler.removeCallbacks(state.finalTimer);
            state.finalTimer = null;
        }
        AiSessionStore.clear(activity);
        String title = session.finalTitle.isEmpty() ? activity.getString(R.string.ai_diag_title) : session.finalTitle;
        AiDialogs.finalDialog(activity, title, session.finalMessage, "", null);
    }

    private static void cancelFlow(final XServerDisplayActivity activity, final AiSession session,
                                   final AiEvidence evidence) {
        AiSessionStore.clear(activity);
        AiDialogs.finalDialog(activity, activity.getString(R.string.ai_diag_cancelled_title),
                activity.getString(R.string.ai_diag_cancelled_message), "", evidence);
    }

    private static ContentDialog showProgress(Activity activity, String text) {
        if (activity.isFinishing()) return null;
        AiProgressDialog dialog = new AiProgressDialog(activity, text);
        dialog.show();
        return dialog;
    }

    private static void dismissProgress(ActivityState state) {
        if (state == null || state.progress == null) return;
        try {
            state.progress.dismiss();
        }
        catch (Throwable ignored) {}
        state.progress = null;
    }

    private static String shortText(String text) {
        if (text == null) return "";
        String value = text.replace('\n', ' ').trim();
        return value.length() > 200 ? value.substring(0, 200)+"…" : value;
    }
}
