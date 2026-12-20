package com.kolla.ymisland;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Внутренний API Яндекс Музыки: OAuth-профиль (uid), анонимный поиск trackId и синхронная лирика.
 * Подпись запроса лирики: base64(HMAC-SHA256(key="p93jhgh689SBReK6ghtw62", data=trackId+timestampSec)).
 */
final class YandexLyrics {
    private YandexLyrics() {}

    static final String LYRICS_HMAC_KEY = "p93jhgh689SBReK6ghtw62";
    private static final int CONNECT_MS = 15000;
    private static final int READ_MS = 20000;

    private static Http.Result getYandex(String pathOrUrl, String token) {
        String url = pathOrUrl.startsWith("http") ? pathOrUrl : Http.API + pathOrUrl;
        return Http.get(url, Http.yandexHeaders(token), CONNECT_MS, READ_MS);
    }

    static String signLyrics(String trackId, long timestampSec) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(LYRICS_HMAC_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] h = mac.doFinal((trackId + timestampSec).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(h);
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Анонимный поиск Яндекс Музыки по названию/исполнителю — чтобы получить настоящий trackId
     * (в MediaMetadata Яндекса лежит playableId «1», «2», …, а не trackId).
     * Возвращает "" или числовой id.
     */
    static String findTrackIdBySearch(String title, String artist, long durationMs) {
        try {
            if (title == null || title.trim().isEmpty()) return "";
            String q = (artist == null || artist.trim().isEmpty() ? "" : artist.trim() + " ") + title.trim();
            Http.Result r = getYandex("/search?text=" + Http.enc(q) + "&type=all&page=0", null);
            Json.Obj o = JsonUtil.parseObj(r.body);
            if (!r.ok() || o == null) return "";
            Json.Obj result = o.optObj("result");
            Json.Obj tracks = result == null ? null : result.optObj("tracks");
            Json.Arr arr = tracks == null ? null : tracks.optArr("results");
            if (arr == null) return "";
            String wantT = JsonUtil.norm(title);
            String wantA = JsonUtil.norm(artist);
            String bestId = "";
            double best = -1;
            for (int i = 0; i < arr.length() && i < 8; i++) {
                Json.Obj t = arr.optObj(i);
                if (t == null) continue;
                String id = JsonUtil.firstDigits(JsonUtil.optStr(t, "realId", "id"));
                if (id.isEmpty()) continue;
                String tt = JsonUtil.norm(JsonUtil.optStr(t, "title"));
                if (tt.isEmpty()) continue;
                double score = 0;
                if (tt.equals(wantT)) score += 5;
                else if (tt.contains(wantT) || wantT.contains(tt)) score += 2.5;
                else continue;
                StringBuilder ar = new StringBuilder();
                Json.Arr artists = t.optArr("artists");
                if (artists != null) {
                    for (int k = 0; k < artists.length(); k++) {
                        Json.Obj a = artists.optObj(k);
                        if (a != null) ar.append(' ').append(JsonUtil.norm(JsonUtil.optStr(a, "name")));
                    }
                }
                String gotA = ar.toString().trim();
                if (!wantA.isEmpty() && !gotA.isEmpty()) {
                    if (gotA.contains(wantA) || wantA.contains(gotA) || gotA.contains(wantA.split(" ")[0])) score += 2.5;
                    else score -= 1;
                }
                long dur = JsonUtil.optLong(t, 0, "durationMs");
                if (durationMs > 0 && dur > 0) {
                    long diff = Math.abs(durationMs - dur);
                    if (diff <= 4000) score += 2.5;
                    else if (diff <= 15000) score += 1;
                    else score -= 1;
                }
                if (score > best) {
                    best = score;
                    bestId = id;
                }
            }
            return best >= 3 ? bestId : "";
        } catch (Exception e) {
            return "";
        }
    }

    /** Возвращает нормализованный синхронный LRC из Яндекс Музыки или "" (нет токена/текста/ошибка). */
    static String getLyricsLrc(String token, String trackId, long durationMs) {
        try {
            if (token == null || token.isEmpty() || trackId == null || !trackId.matches("\\d+")) return "";
            long ts = System.currentTimeMillis() / 1000L;
            String sign = signLyrics(trackId, ts);
            if (sign.isEmpty()) return "";
            String url = Http.API + "/tracks/" + trackId + "/lyrics?format=LRC"
                    + (durationMs > 0 ? "&durationMs=" + durationMs : "")
                    + "&timeStamp=" + ts
                    + "&sign=" + Http.enc(sign);
            Http.Result r = getYandex(url, token);
            Json.Obj o = JsonUtil.parseObj(r.body);
            if (!r.ok() || o == null) return "";
            Json.Obj result = o.optObj("result");
            if (result == null) return "";
            String download = JsonUtil.optStr(result, "downloadUrl", "download_url");
            if (!download.isEmpty()) {
                Http.Result f = getYandex(download, token);
                if (!f.ok()) f = getYandex(download, null);
                if (f.ok()) {
                    String lrc = Lrc.normalizeSynced(f.body);
                    if (!lrc.isEmpty()) return lrc;
                }
            }
            String inline = JsonUtil.optStr(result, "lyrics", "lrc");
            return Lrc.normalizeSynced(inline);
        } catch (Exception e) {
            return "";
        }
    }

    /** uid аккаунта по OAuth-токену (как в bridge YandexApi.getUid). */
    static String getUid(String token) {
        try {
            if (token == null || token.isEmpty()) return "";
            Http.Result r = getYandex("/account/status", token);
            Json.Obj o = JsonUtil.parseObj(r.body);
            if (r.ok() && o != null) {
                Json.Obj result = o.optObj("result");
                Json.Obj account = result == null ? null : result.optObj("account");
                String uid = JsonUtil.optStr(account, "uid");
                if (uid.isEmpty()) uid = JsonUtil.optStr(result, "uid");
                if (uid.matches("\\d+")) return uid;
            }
            r = getYandex("/account/about", token);
            o = JsonUtil.parseObj(r.body);
            if (r.ok() && o != null) {
                Json.Obj result = o.optObj("result");
                String uid = JsonUtil.optStr(result, "uid");
                if (uid.isEmpty()) {
                    Json.Obj account = result == null ? null : result.optObj("account");
                    uid = JsonUtil.optStr(account, "uid");
                }
                if (uid.matches("\\d+")) return uid;
            }
        } catch (Exception ignored) {}
        return "";
    }
}
