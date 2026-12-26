package com.winlator.aidiag;

import org.json.JSONObject;

/** Persistent state of one automatic repair/retry session. */
public class AiSession {
    public String id = "";
    public int containerId;
    public int actions;
    public boolean consent = true;
    public long createdAt;
    public String phase = "active";
    public String lastErrorSignature = "";
    public String lastSummary = "";
    public String originalSnapshot = "";
    public String lastSnapshot = "";
    public String finalTitle = "";
    public String finalMessage = "";

    public boolean isExpired() {
        return System.currentTimeMillis() - createdAt > 30L * 60 * 1000;
    }

    public JSONObject toJson() throws Exception {
        JSONObject json = new JSONObject();
        json.put("id", id);
        json.put("containerId", containerId);
        json.put("actions", actions);
        json.put("consent", consent);
        json.put("createdAt", createdAt);
        json.put("phase", phase);
        json.put("lastErrorSignature", lastErrorSignature);
        json.put("lastSummary", lastSummary);
        json.put("originalSnapshot", originalSnapshot);
        json.put("lastSnapshot", lastSnapshot);
        json.put("finalTitle", finalTitle);
        json.put("finalMessage", finalMessage);
        return json;
    }

    public static AiSession fromJson(JSONObject json) throws Exception {
        AiSession session = new AiSession();
        session.id = json.optString("id", "");
        session.containerId = json.optInt("containerId", 0);
        session.actions = json.optInt("actions", 0);
        session.consent = json.optBoolean("consent", true);
        session.createdAt = json.optLong("createdAt", 0);
        session.phase = json.optString("phase", "active");
        session.lastErrorSignature = json.optString("lastErrorSignature", "");
        session.lastSummary = json.optString("lastSummary", "");
        session.originalSnapshot = json.optString("originalSnapshot", "");
        session.lastSnapshot = json.optString("lastSnapshot", "");
        session.finalTitle = json.optString("finalTitle", "");
        session.finalMessage = json.optString("finalMessage", "");
        return session;
    }
}
