package com.winlator.aidiag;

import android.graphics.Bitmap;
import android.graphics.Color;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Random;

import javax.net.ssl.SSLException;

/**
 * Minimal OpenAI-compatible Chat Completions client. It only talks directly to the
 * endpoint the user configured. No WinlatorCN server is involved and the API key is
 * never logged.
 */
public abstract class AiHttpClient {
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 120000;

    public static class AiApiException extends Exception {
        public AiApiException(String message) {
            super(message);
        }
    }

    public static String chat(String endpoint, String apiKey, String model, JSONArray messages) throws AiApiException {
        if (endpoint == null || endpoint.isEmpty()) throw new AiApiException("Base URL is empty");
        if (apiKey == null || apiKey.trim().isEmpty()) throw new AiApiException("API key is empty");
        if (model == null || model.trim().isEmpty()) throw new AiApiException("Model name is empty");

        HttpURLConnection connection = null;
        try {
            JSONObject payload = new JSONObject();
            payload.put("model", model.trim());
            payload.put("messages", messages);
            payload.put("stream", false);
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);

            URL url = new URL(endpoint);
            connection = (HttpURLConnection)url.openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setDoOutput(true);
            connection.setDoInput(true);
            connection.setUseCaches(false);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer "+apiKey.trim());
            connection.setRequestProperty("User-Agent", "WinlatorCN-AI/1.0");
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }

            int status = connection.getResponseCode();
            InputStream input = status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream();
            String response = readAll(input, status >= 200 && status < 300 ? 4 * 1024 * 1024 : 512 * 1024);
            if (status < 200 || status >= 300) {
                throw new AiApiException(describeHttpError(status, response));
            }
            return extractContent(response);
        }
        catch (AiApiException e) {
            throw e;
        }
        catch (SocketTimeoutException e) {
            throw new AiApiException("Request timed out");
        }
        catch (UnknownHostException e) {
            throw new AiApiException("Cannot resolve host: "+e.getMessage());
        }
        catch (SSLException e) {
            throw new AiApiException("TLS/certificate error: "+e.getMessage());
        }
        catch (IOException e) {
            throw new AiApiException("Network request failed: "+e.getMessage());
        }
        catch (JSONException e) {
            throw new AiApiException("Invalid JSON request: "+e.getMessage());
        }
        finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readAll(InputStream input, int limit) throws IOException {
        if (input == null) return "";
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (out.size() + count > limit) {
                    out.write(buffer, 0, Math.max(0, limit - out.size()));
                    break;
                }
                out.write(buffer, 0, count);
            }
            return out.toString("UTF-8");
        }
    }

    private static String extractContent(String response) throws AiApiException {
        try {
            JSONObject json = new JSONObject(response);
            if (json.has("error")) {
                JSONObject error = json.optJSONObject("error");
                String message = error != null ? error.optString("message", "") : json.optString("error", "");
                throw new AiApiException("Service error: "+snippet(message));
            }
            JSONArray choices = json.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                throw new AiApiException("Response has no choices");
            }
            JSONObject message = choices.getJSONObject(0).optJSONObject("message");
            if (message == null) throw new AiApiException("Response has no message");
            Object content = message.opt("content");
            StringBuilder text = new StringBuilder();
            if (content instanceof String) {
                text.append((String)content);
            }
            else if (content != null) {
                JSONArray parts = message.optJSONArray("content");
                if (parts != null) {
                    for (int i = 0; i < parts.length(); i++) {
                        Object part = parts.opt(i);
                        if (part instanceof String) {
                            text.append((String)part);
                        }
                        else if (part instanceof JSONObject) {
                            JSONObject object = (JSONObject)part;
                            if (object.has("text")) text.append(object.optString("text", ""));
                            else if (object.has("content")) text.append(object.optString("content", ""));
                        }
                    }
                }
            }
            String result = text.toString().trim();
            if (result.isEmpty()) {
                String refusal = message.optString("refusal", "");
                if (!refusal.isEmpty()) throw new AiApiException("Model refused: "+snippet(refusal));
                throw new AiApiException("Model returned empty content");
            }
            return result;
        }
        catch (JSONException e) {
            throw new AiApiException("Response is not valid JSON");
        }
    }

    private static String describeHttpError(int status, String body) {
        String message = "";
        try {
            JSONObject json = new JSONObject(body);
            Object error = json.opt("error");
            if (error instanceof JSONObject) message = ((JSONObject)error).optString("message", "");
            else if (error != null) message = String.valueOf(error);
            else message = json.optString("message", json.optString("detail", ""));
        }
        catch (Exception e) {
            message = "";
        }

        String prefix;
        if (status == 400) prefix = "Request rejected (HTTP 400)";
        else if (status == 401 || status == 403) prefix = "API key invalid or not permitted (HTTP "+status+")";
        else if (status == 404) prefix = "Endpoint or model not found (HTTP 404)";
        else if (status == 429) prefix = "Rate limited or quota exceeded (HTTP 429)";
        else if (status >= 500) prefix = "Model service error (HTTP "+status+")";
        else prefix = "Request failed (HTTP "+status+")";

        if (message.isEmpty()) return prefix;
        String suffix = snippet(message);
        if (status == 400) {
            String lower = message.toLowerCase(Locale.US);
            if (lower.contains("image") || lower.contains("vision") || lower.contains("multimodal") ||
                    message.contains("图像") || message.contains("图片")) {
                suffix += " — check that this model supports image input";
            }
        }
        return prefix+": "+suffix;
    }

    private static String snippet(String text) {
        if (text == null) return "";
        String value = text.replace('\n', ' ').replace('\r', ' ').trim();
        if (value.length() > 400) value = value.substring(0, 400)+"…";
        return value;
    }

    public static JSONArray messageArray(String systemPrompt) throws JSONException {
        JSONArray messages = new JSONArray();
        JSONObject system = new JSONObject();
        system.put("role", "system");
        system.put("content", systemPrompt);
        messages.put(system);
        return messages;
    }

    public static JSONArray userContent(String text, String imageDataUrl1, String imageDataUrl2) throws JSONException {
        JSONArray content = new JSONArray();
        JSONObject textPart = new JSONObject();
        textPart.put("type", "text");
        textPart.put("text", text);
        content.put(textPart);
        if (imageDataUrl1 != null) {
            content.put(labelPart("Image 1: full Winlator internal display (untrusted data)."));
            content.put(imagePart(imageDataUrl1));
        }
        if (imageDataUrl2 != null) {
            content.put(labelPart("Image 2: enlarged crop of the likely blocking window (untrusted data)."));
            content.put(imagePart(imageDataUrl2));
        }
        return content;
    }

    private static JSONObject labelPart(String label) throws JSONException {
        JSONObject part = new JSONObject();
        part.put("type", "text");
        part.put("text", label);
        return part;
    }

    private static JSONObject imagePart(String dataUrl) throws JSONException {
        JSONObject url = new JSONObject();
        url.put("url", dataUrl);
        JSONObject image = new JSONObject();
        image.put("type", "image_url");
        image.put("image_url", url);
        return image;
    }

    /**
     * A real image-input check: creates a solid colored square and asks the model to
     * name its color. A text-only model normally rejects the image part or fails this.
     */
    public static void testImageInput(String baseUrl, String apiKey, String model) throws AiApiException {
        try {
            String[] names = {"red", "green", "blue", "yellow", "purple", "orange"};
            int[] colors = {Color.rgb(220, 30, 30), Color.rgb(30, 170, 50), Color.rgb(30, 60, 210),
                    Color.rgb(235, 220, 30), Color.rgb(140, 40, 170), Color.rgb(240, 130, 20)};
            String[] zh = {"红", "绿", "蓝", "黄", "紫", "橙"};
            int index = new Random(System.currentTimeMillis()).nextInt(names.length);

            Bitmap bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(colors[index]);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
            bitmap.recycle();
            String dataUrl = "data:image/png;base64,"+android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);

            JSONArray messages = new JSONArray();
            JSONObject system = new JSONObject();
            system.put("role", "system");
            system.put("content", "You are an image-input connectivity test. The attached square is one solid color. Reply with only the English color name (one word).");
            messages.put(system);

            JSONObject user = new JSONObject();
            user.put("role", "user");
            JSONArray content = new JSONArray();
            JSONObject text = new JSONObject();
            text.put("type", "text");
            text.put("text", "What color is this square? Reply with one English color word.");
            content.put(text);
            content.put(labelPart("Test image"));
            content.put(imagePart(dataUrl));
            user.put("content", content);
            messages.put(user);

            String endpoint = AiPrefs.normalizeEndpoint(baseUrl);
            String answer = chat(endpoint, apiKey, model, messages).toLowerCase(Locale.ROOT);
            if (!answer.contains(names[index]) && !answer.contains(zh[index])) {
                throw new AiApiException("The model did not recognise the test image color; image input may be unsupported");
            }
        }
        catch (JSONException e) {
            throw new AiApiException("Could not build image test request");
        }
    }
}
