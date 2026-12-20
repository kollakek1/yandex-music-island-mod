package com.egorcek.ymmod.api;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.egorcek.ymmod.Log;
import com.egorcek.ymmod.net.DnsHook;

/**
 * Тонкий клиент api.music.yandex.net.
 * Ключи те же, что в десктопном моде (подпись запросов делает сервер, не клиент).
 */
public final class Api {

    public static final String BASE = "https://api.music.yandex.net";
    /** ключ подписи get-file-info (публичный секрет десктоп/андроид клиентов) */
    public static final String FILE_KEY = "kzqU4XhfCaY6B6JTHODeq5";
    /** ключ подписи текстов */
    public static final String LYRICS_KEY = "p93jhgh689SBReK6ghtw62";
    public static final String CLIENT = "YandexMusicAndroid/24026611";

    public static final String Q_LOSSLESS = "lossless";
    public static final String Q_NQ = "nq";
    public static final String Q_LQ = "lq";

    public static final String CODECS_ALL = "flac,aac,he-aac,mp3,flac-mp4,aac-mp4,he-aac-mp4";
    public static final String CODECS_MP3 = "mp3";
    public static final String CODECS_FLAC = "flac,flac-mp4";

    private Api() {
    }

    public static String signFile(String data) {
        String b64 = hmac(data, FILE_KEY);
        // десктопный мод срезает последний символ base64 — повторяем 1:1
        return b64.isEmpty() ? b64 : b64.substring(0, b64.length() - 1);
    }

    public static String signLyrics(String data) {
        return hmac(data, LYRICS_KEY);
    }

    private static String hmac(String data, String key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] out = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(out);
        } catch (Throwable t) {
            Log.e("hmac", t);
            return "";
        }
    }

    public static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable t) {
            return s;
        }
    }

    /** downloadInfo: {url, key, codec, trackId} либо null */
    public static JSONObject fileInfo(String trackId, String quality, String codecs, String auth) {
        long ts = System.currentTimeMillis() / 1000L;
        String sign = signFile(ts + trackId + quality + codecs.replace(",", "") + "encraw");
        String url = BASE + "/get-file-info?ts=" + ts
                + "&trackId=" + enc(trackId)
                + "&quality=" + enc(quality)
                + "&codecs=" + enc(codecs)
                + "&transports=encraw"
                + "&sign=" + enc(sign);
        for (int attempt = 0; attempt < 5; attempt++) {
            try {
                JSONObject resp = getJson(url, auth);
                JSONObject di = resp == null ? null : resp.optJSONObject("downloadInfo");
                if (di != null) {
                    // на ссылку /album/{a}/track/{t} API отвечает downloadInfo с голым trackId —
                    // это не повод выбрасывать ссылку, главное что есть url
                    if (!di.optString("url", "").isEmpty()) {
                        if (!trackId.equals(di.optString("trackId"))) {
                            Log.d("file-info trackId " + di.optString("trackId") + " для " + trackId);
                        }
                        return di;
                    }
                }
            } catch (Throwable t) {
                Log.e("file-info", t);
            }
            sleep(150);
        }
        return null;
    }

    public static JSONArray tracks(String idsCsv, String auth) {
        try {
            JSONObject resp = getJsonObject(BASE + "/tracks?trackIds=" + enc(idsCsv)
                    + "&removeDuplicates=false&withProgress=true", auth);
            if (resp == null) return null;
            JSONArray arr = resp.optJSONArray("result");
            if (arr == null) arr = new JSONArray().put(resp);
            return arr;
        } catch (Throwable t) {
            Log.e("tracks", t);
            return null;
        }
    }

    public static JSONArray albumTracks(String albumId, String auth) {
        try {
            JSONObject resp = getJsonObject(BASE + "/albums/" + enc(albumId)
                    + "/with-tracks?resumeStream=false&richTracks=false&withListeningFinished=false", auth);
            if (resp == null) return null;
            JSONObject result = resp.optJSONObject("result");
            if (result == null) result = resp;
            JSONArray volumes = result.optJSONArray("volumes");
            if (volumes == null) return null;
            JSONArray ids = new JSONArray();
            for (int v = 0; v < volumes.length(); v++) {
                JSONArray vol = volumes.optJSONArray(v);
                for (int i = 0; vol != null && i < vol.length(); i++) {
                    JSONObject tr = vol.optJSONObject(i);
                    if (tr != null) ids.put(tr.optString("id"));
                }
            }
            return ids;
        } catch (Throwable t) {
            Log.e("album", t);
            return null;
        }
    }

    public static JSONArray playlistTracks(String owner, String kind, String auth) {
        try {
            JSONObject resp = getJsonObject(BASE + "/users/" + enc(owner) + "/playlists/" + enc(kind)
                    + "?resumeStream=false&richTracks=false", auth);
            if (resp == null) return null;
            JSONObject result = resp.optJSONObject("result");
            if (result == null) result = resp;
            JSONArray tracks = result.optJSONArray("tracks");
            if (tracks == null) return null;
            JSONArray ids = new JSONArray();
            for (int i = 0; i < tracks.length(); i++) {
                JSONObject tr = tracks.optJSONObject(i);
                if (tr == null) continue;
                String id = tr.optString("id", null);
                if (id == null) id = tr.optString("trackId", null);
                if (id != null) ids.put(id);
            }
            return ids;
        } catch (Throwable t) {
            Log.e("playlist", t);
            return null;
        }
    }

    /** Плейлист по uuid из ссылки music.yandex.ru/playlists/<uuid>. */
    public static JSONArray playlistUuidTracks(String uuid, String auth) {
        String[] paths = {"/playlists/", "/playlist/"};
        for (String path : paths) {
            try {
                JSONObject resp = getJsonObject(BASE + path + enc(uuid)
                        + "?resumeStream=false&richTracks=false", auth);
                if (resp == null) continue;
                JSONObject result = resp.optJSONObject("result");
                if (result == null) continue;
                JSONArray tracks = result.optJSONArray("tracks");
                if (tracks == null) continue;
                JSONArray ids = new JSONArray();
                for (int i = 0; i < tracks.length(); i++) {
                    JSONObject tr = tracks.optJSONObject(i);
                    if (tr == null) continue;
                    String id = tr.optString("id", null);
                    if (id == null) id = tr.optString("trackId", null);
                    if (id != null) ids.put(id);
                }
                if (ids.length() > 0) return ids;
            } catch (Throwable t) {
                Log.e("playlist uuid " + uuid, t);
            }
        }
        return null;
    }

    public static JSONArray artistTracks(String artistId, String auth) {
        try {
            JSONObject resp = getJsonObject(BASE + "/artists/" + enc(artistId) + "/track-ids", auth);
            if (resp == null) return null;
            JSONArray arr = resp.optJSONArray("result");
            if (arr == null) arr = resp.optJSONArray("trackIds");
            return arr;
        } catch (Throwable t) {
            Log.e("artist", t);
            return null;
        }
    }

    private static JSONObject getJsonObject(String url, String auth) {
        try {
            return new JSONObject(new String(getBytes(url, auth), StandardCharsets.UTF_8));
        } catch (Throwable t) {
            Log.e("get " + url, t);
            return null;
        }
    }

    private static JSONObject getJson(String url, String auth) throws Exception {
        return new JSONObject(new String(getBytes(url, auth), StandardCharsets.UTF_8));
    }

    public static byte[] getBytes(String url, String auth) throws Exception {
        DnsHook.BYPASS.set(Boolean.TRUE);
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestProperty("X-Yandex-Music-Client", CLIENT);
            c.setRequestProperty("X-Yandex-Music-Frontend", "new");
            c.setRequestProperty("X-Yandex-Music-Without-Invocation-Info", "1");
            c.setRequestProperty("Accept", "*/*");
            if (auth != null && !auth.isEmpty()) c.setRequestProperty("Authorization", auth);
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in == null) return new byte[0];
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            in.close();
            return out.toByteArray();
        } finally {
            DnsHook.BYPASS.remove();
        }
    }

    /** Скачивание самого аудиофайла (URL на CDN, без подписи). */
    public static byte[] downloadAudio(String url) throws Exception {
        DnsHook.BYPASS.set(Boolean.TRUE);
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "Yandex-Music-Android");
            int code = c.getResponseCode();
            if (code >= 400) throw new RuntimeException("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            in.close();
            return out.toByteArray();
        } finally {
            DnsHook.BYPASS.remove();
        }
    }

    public interface ByteProgress {
        void on(int percent);
    }

    /** Потоковое скачивание аудио в файл. null — успех, иначе причина. */
    public static String downloadTo(String url, java.io.File dst, ByteProgress cb) {
        DnsHook.BYPASS.set(Boolean.TRUE);
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "Yandex-Music-Android");
            int code = c.getResponseCode();
            if (code >= 400) return "HTTP " + code;
            long total = c.getContentLengthLong();
            try (InputStream in = c.getInputStream();
                 OutputStream out = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[64 * 1024];
                long got = 0;
                int r;
                int lastPct = -1;
                while ((r = in.read(buf)) > 0) {
                    out.write(buf, 0, r);
                    got += r;
                    if (total > 0 && cb != null) {
                        int pct = (int) (got * 100 / total);
                        if (pct / 10 != lastPct / 10) {
                            lastPct = pct;
                            cb.on(pct);
                        }
                    }
                }
            }
            if (dst.length() == 0) return "пустой ответ";
            return null;
        } catch (Throwable t) {
            Log.e("download " + url, t);
            return String.valueOf(t.getMessage());
        } finally {
            DnsHook.BYPASS.remove();
        }
    }

    public static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }
}
