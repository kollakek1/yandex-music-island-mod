package com.kolla.ymisland;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Минимальный HTTP-клиент на HttpURLConnection (без Android-зависимостей — тестируется на JVM).
 * Возвращает код и тело ответа; никогда не бросает исключений наружу.
 */
public final class Http {
    private Http() {}

    public static final String API = "https://api.music.yandex.net";
    public static final String YM_CLIENT = "YandexMusicAndroid/24026621";
    public static final String UA = "YandexMusicAndroid/24026621 (OriginIslandDirect)";

    public static final class Result {
        public final int code;
        public final String body;

        public Result(int code, String body) {
            this.code = code;
            this.body = body == null ? "" : body;
        }

        public boolean ok() {
            return code >= 200 && code < 300;
        }

        @Override
        public String toString() {
            return "HTTP " + code + " (" + body.length() + " chars)";
        }
    }

    public static Result request(String method, String url, Map<String, String> headers,
                                 String body, String contentType,
                                 int connectTimeoutMs, int readTimeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method == null ? "GET" : method);
            c.setConnectTimeout(connectTimeoutMs > 0 ? connectTimeoutMs : 15000);
            c.setReadTimeout(readTimeoutMs > 0 ? readTimeoutMs : 20000);
            c.setInstanceFollowRedirects(true);
            c.setUseCaches(false);
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        c.setRequestProperty(e.getKey(), e.getValue());
                    }
                }
            }
            if (body != null) {
                c.setDoOutput(true);
                if (contentType != null && !contentType.isEmpty()) {
                    c.setRequestProperty("Content-Type", contentType);
                }
                byte[] out = body.getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(out.length);
                OutputStream os = c.getOutputStream();
                try {
                    os.write(out);
                } finally {
                    try {
                        os.close();
                    } catch (Exception ignored) {}
                }
            }
            int code = c.getResponseCode();
            InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = readAll(is);
            return new Result(code, text);
        } catch (Exception e) {
            return new Result(-1, e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Exception ignored) {}
            }
        }
    }

    public static Result get(String url, Map<String, String> headers, int connectTimeoutMs, int readTimeoutMs) {
        return request("GET", url, headers, null, null, connectTimeoutMs, readTimeoutMs);
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        try {
            char[] buf = new char[8192];
            int n;
            while ((n = br.read(buf)) > 0) sb.append(buf, 0, n);
        } finally {
            try {
                br.close();
            } catch (Exception ignored) {}
        }
        return sb.toString();
    }

    public static Map<String, String> yandexHeaders(String token) {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("Accept", "application/json, text/plain, */*");
        h.put("User-Agent", UA);
        h.put("X-Yandex-Music-Client", YM_CLIENT);
        if (token != null && !token.isEmpty()) h.put("Authorization", "OAuth " + token);
        return h;
    }

    public static Map<String, String> genericHeaders(String url, String token) {
        Map<String, String> h;
        if (url != null && url.indexOf("yandex") >= 0) {
            h = yandexHeaders(token);
        } else {
            h = new LinkedHashMap<String, String>();
            h.put("Accept", "application/json, text/plain, */*");
            h.put("User-Agent", UA);
            if (token != null && !token.isEmpty()) h.put("Authorization", "OAuth " + token);
        }
        return h;
    }

    public static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }
}
