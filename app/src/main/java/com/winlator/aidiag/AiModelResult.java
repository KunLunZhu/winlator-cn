package com.winlator.aidiag;

import android.content.Context;

import com.winlator.container.Container;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;

/** A parsed and whitelist-validated model response. */
public class AiModelResult {
    public static class FormatException extends Exception {
        public FormatException(String message) {
            super(message);
        }
    }

    public boolean blocking;
    public String summary = "";
    public String errorSignature = "";
    public String action = "";
    public ArrayList<AiChange> changes = new ArrayList<>();
    public int clickWindowId = -1;
    public String clickWindowTitle = "";
    public float clickX;
    public float clickY;
    public String clickLabel = "";
    public double confidence;
    public String raw = "";

    public ArrayList<AiChange> applicableChanges() {
        ArrayList<AiChange> result = new ArrayList<>();
        for (AiChange change : changes) if (change.applicable) result.add(change);
        return result;
    }

    public static AiModelResult parse(String content, Context context, Container container, JSONArray windows) throws FormatException {
        if (content == null) throw new FormatException("empty reply");
        JSONObject json = extractObject(content);
        AiModelResult result = new AiModelResult();
        result.raw = content;

        try {
            result.summary = json.optString("summary", "").trim();
            if (result.summary.length() > 2000) result.summary = result.summary.substring(0, 2000)+"…";
            if (result.summary.isEmpty()) throw new FormatException("summary is empty");

            result.blocking = json.optBoolean("blocking", false);
            result.action = json.optString("action", "").trim().toLowerCase(Locale.ROOT);
            if (!result.action.equals("propose_changes") && !result.action.equals("click_button") &&
                    !result.action.equals("cannot_fix") && !result.action.equals("need_more_evidence") &&
                    !result.action.equals("no_problem")) {
                throw new FormatException("unknown action");
            }

            if (!result.blocking && !result.action.equals("no_problem")) {
                result.action = "no_problem";
                result.changes = new ArrayList<>();
                result.clickWindowId = -1;
            }
            if (!result.blocking && result.action.equals("no_problem")) {
                result.errorSignature = "";
                result.changes = new ArrayList<>();
                result.clickWindowId = -1;
            }
            if (result.blocking && result.action.equals("no_problem")) {
                throw new FormatException("blocking=true but action=no_problem");
            }

            result.errorSignature = json.optString("errorSignature", "").trim();
            if (result.errorSignature.length() > 200) result.errorSignature = result.errorSignature.substring(0, 200);
            if (result.blocking && result.errorSignature.isEmpty()) {
                result.errorSignature = result.summary.length() > 120 ? result.summary.substring(0, 120) : result.summary;
            }

            JSONArray changeArray = json.optJSONArray("changes");
            if (changeArray != null && result.blocking) {
                result.changes = AiChange.parse(context, container, changeArray);
            }
            if (result.action.equals("propose_changes") && result.changes.isEmpty()) {
                throw new FormatException("propose_changes without changes");
            }

            if (result.action.equals("click_button")) {
                JSONObject click = json.optJSONObject("click");
                if (click == null) throw new FormatException("click_button without click");
                result.clickWindowId = click.optInt("windowId", -1);
                result.clickX = (float)click.optDouble("x", Double.NaN);
                result.clickY = (float)click.optDouble("y", Double.NaN);
                if (Float.isNaN(result.clickX) || Float.isNaN(result.clickY) ||
                        result.clickX < -0.05f || result.clickX > 1.05f ||
                        result.clickY < -0.05f || result.clickY > 1.05f) {
                    throw new FormatException("click coordinates out of range");
                }
                result.clickX = Math.max(0, Math.min(1, result.clickX));
                result.clickY = Math.max(0, Math.min(1, result.clickY));
                result.clickLabel = click.optString("label", "button").trim();
                if (result.clickLabel.length() > 80) result.clickLabel = result.clickLabel.substring(0, 80);
                JSONObject target = findWindow(windows, result.clickWindowId);
                if (target == null) throw new FormatException("click target window is not in the evidence");
                result.clickWindowTitle = target.optString("title", "");
                if (result.clickWindowTitle.isEmpty()) result.clickWindowTitle = target.optString("className", "window");
            }

            result.confidence = json.optDouble("confidence", 0.0);
            if (Double.isNaN(result.confidence)) result.confidence = 0.0;
            result.confidence = Math.max(0, Math.min(1, result.confidence));
            return result;
        }
        catch (JSONException e) {
            throw new FormatException("invalid JSON fields: "+e.getMessage());
        }
    }

    private static JSONObject extractObject(String content) throws FormatException {
        String text = content.trim();
        int fence = text.indexOf("```");
        if (fence != -1) {
            text = text.substring(text.indexOf('\n', fence) + 1);
            int end = text.lastIndexOf("```");
            if (end != -1) text = text.substring(0, end);
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start == -1 || end == -1 || end <= start) throw new FormatException("reply is not a JSON object");
        try {
            return new JSONObject(text.substring(start, end+1));
        }
        catch (JSONException e) {
            throw new FormatException("reply is not valid JSON");
        }
    }

    private static JSONObject findWindow(JSONArray windows, int id) {
        if (windows == null || id <= 0) return null;
        for (int i = 0; i < windows.length(); i++) {
            JSONObject window = windows.optJSONObject(i);
            if (window != null && window.optInt("id", -1) == id) return window;
        }
        return null;
    }
}
