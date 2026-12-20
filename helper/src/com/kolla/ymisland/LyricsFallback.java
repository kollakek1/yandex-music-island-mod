package com.kolla.ymisland;

import java.net.URLEncoder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Внешние источники синхронного текста: LRCLIB → Musixmatch → NetEase.
 * Портировано из yandex-island-bridge/LyricsFallback.java (эвристики из ym-plus, MIT).
 * Не использует android.* и org.json — тестируется на JVM.
 */
final class LyricsFallback {
    static final class Result {
        final String lrc;
        final String source;

        Result(String lrc, String source) {
            this.lrc = lrc;
            this.source = source;
        }
    }

    private static final Pattern STAMP = Pattern.compile("\\[\\d+:\\d+(?:[.:]\\d+)?\\]");
    private static final Pattern CREDIT = Pattern.compile("(作词|作曲|编曲|制作|混音|母带|录音|和声|吉他|贝斯|监制|出品)\\s*[:：]");
    private static final String UA = "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36";
    private static final String MXM = "https://apic-desktop.musixmatch.com/ws/1.1/";
    private static final String MXM_APP = "web-desktop-app-v1.0";
    private static final int CONNECT_MS = 3000;
    private static final int READ_MS = 4500;

    /** Кэш токена Musixmatch на время жизни процесса. */
    private static volatile String mxmToken = "";

    private LyricsFallback() {}

    static Result find(String artist, String title, long durationMs) {
        if (title == null || title.trim().isEmpty()) return null;
        Result r = null;
        try {
            r = check(fromLrclib(artist, title, durationMs), artist, title);
        } catch (Exception ignored) {}
        if (r == null) {
            try {
                r = check(fromMusixmatch(artist, title, durationMs), artist, title);
            } catch (Exception ignored) {}
        }
        if (r == null) {
            try {
                r = check(fromNetease(artist, title, durationMs), artist, title);
            } catch (Exception ignored) {}
        }
        return r;
    }

    private static Result check(Result r, String artist, String title) {
        if (r == null) return null;
        String norm = Lrc.normalizeSynced(r.lrc);
        if (norm.isEmpty() || !plausible(norm, artist, title)) return null;
        return new Result(norm, r.source);
    }

    // ---------------- общее ----------------

    private static String http(String url, String... headers) throws Exception {
        Map<String, String> h = new LinkedHashMap<String, String>();
        h.put("User-Agent", UA);
        for (int i = 0; i + 1 < headers.length; i += 2) h.put(headers[i], headers[i + 1]);
        Http.Result r = Http.request("GET", url, h, null, null, CONNECT_MS, READ_MS);
        if (r.code >= 400 || r.code < 0) throw new Exception("HTTP " + r.code);
        return r.body;
    }

    private static Json.Obj parseObjOrThrow(String body) throws Exception {
        Json.Obj o = Json.parseObj(body);
        if (o == null) throw new Exception("bad json object");
        return o;
    }

    private static Json.Obj objOrThrow(Json.Obj parent, String key) throws Exception {
        Json.Obj o = parent == null ? null : parent.optObj(key);
        if (o == null) throw new Exception("json: no object \"" + key + "\"");
        return o;
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    }

    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase().replace('ё', 'е').replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    private static boolean synced(String lrc) {
        if (lrc == null) return false;
        int lines = 0;
        for (String l : lrc.split("\n")) {
            if (STAMP.matcher(l).find() && STAMP.matcher(l).replaceAll("").trim().length() > 0) lines++;
        }
        return lines >= 3;
    }

    private static final Pattern CYR = Pattern.compile("[а-яА-ЯёЁ]");
    private static final Pattern FAKE_LINE = Pattern.compile("^[A-Z][a-z]{1,8}( [a-z]{1,8}){1,3}$");

    /** Отсекаем «выдуманные» тексты Musixmatch и латиницу у русской песни. */
    static boolean plausible(String lrc, String artist, String title) {
        StringBuilder all = new StringBuilder();
        int lines = 0, fake = 0;
        for (String l : lrc.split("\n")) {
            String t = STAMP.matcher(l).replaceAll("").trim();
            if (t.isEmpty()) continue;
            lines++;
            all.append(t).append('\n');
            if (FAKE_LINE.matcher(t).matches()) fake++;
        }
        if (lines < 3) return false;
        String text = all.toString();
        boolean cyrSong = CYR.matcher((artist == null ? "" : artist) + (title == null ? "" : title)).find();
        if (cyrSong && !CYR.matcher(text).find()) return false;
        return !(fake >= lines * 0.8 && !text.matches("(?s).*[,.!?'’-].*"));
    }

    private static String cleanTitle(String t) {
        return t == null ? "" : t.replaceAll("\\s*[(\\[].*?[)\\]]", "").trim();
    }

    private static String mainArtist(String a) {
        if (a == null) return "";
        return a.split(",|&| feat\\.| ft\\.| x ")[0].trim();
    }

    private static boolean sameSong(String wantArtist, String wantTitle, String gotArtist, String gotTitle) {
        String wt = norm(cleanTitle(wantTitle)), gt = norm(cleanTitle(gotTitle));
        if (wt.isEmpty() || gt.isEmpty() || !(wt.contains(gt) || gt.contains(wt))) return false;
        String wa = norm(mainArtist(wantArtist)), ga = norm(gotArtist);
        return !wa.isEmpty() && !ga.isEmpty() && (wa.contains(ga) || ga.contains(wa));
    }

    // ---------------- LRCLIB ----------------

    private static Result fromLrclib(String artist, String title, long durMs) throws Exception {
        String[] queries = {
                "track_name=" + enc(title) + "&artist_name=" + enc(artist),
                "track_name=" + enc(cleanTitle(title)) + "&artist_name=" + enc(mainArtist(artist)),
                "q=" + enc(mainArtist(artist) + " " + cleanTitle(title)),
        };
        for (String q : queries) {
            try {
                Json.Arr arr = Json.parseArr(http("https://lrclib.net/api/search?" + q,
                        "Lrclib-Client", "origin-island-direct"));
                if (arr == null) continue;
                String best = null;
                int bestScore = -1;
                for (int i = 0; i < arr.length(); i++) {
                    Json.Obj o = arr.optObj(i);
                    if (o == null) continue;
                    String lrc = o.optString("syncedLyrics", "");
                    if (!synced(lrc)) continue;
                    if (q.startsWith("q=") && !sameSong(artist, title, o.optString("artistName"), o.optString("trackName"))) continue;
                    int score = 1;
                    double d = o.optDouble("duration", 0);
                    if (durMs > 0 && d > 0 && Math.abs(d - durMs / 1000.0) <= 3) score += 2;
                    if (score > bestScore) {
                        bestScore = score;
                        best = lrc;
                    }
                }
                if (best != null) return new Result(best, "LRCLIB");
            } catch (Exception ignored) {
                // пробуем следующий вариант запроса
            }
        }
        return null;
    }

    // ---------------- Musixmatch ----------------

    private static String mxmToken(boolean fresh) throws Exception {
        String t = mxmToken;
        if (!fresh && !t.isEmpty()) return t;
        Json.Obj root = parseObjOrThrow(http(MXM + "token.get?app_id=" + MXM_APP + "&user_language=en&t=" + System.currentTimeMillis(),
                "Cookie", "AWSELBCORS=0; AWSELB=0"));
        Json.Obj msg = objOrThrow(root, "message");
        Json.Obj body = msg.optObj("body");
        t = body != null ? body.optString("user_token", "") : "";
        if (t.isEmpty() || t.startsWith("UpgradeOnly")) throw new Exception("musixmatch: нет токена");
        mxmToken = t;
        return t;
    }

    private static Result fromMusixmatch(String artist, String title, long durMs) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            String token = mxmToken(attempt > 0);
            String url = MXM + "macro.subtitles.get?format=json&namespace=lyrics_richsynched&subtitle_format=lrc"
                    + "&app_id=" + MXM_APP + "&usertoken=" + enc(token)
                    + "&q_artist=" + enc(mainArtist(artist)) + "&q_track=" + enc(cleanTitle(title))
                    + (durMs > 0 ? "&q_duration=" + (durMs / 1000) : "");
            Json.Obj root = parseObjOrThrow(http(url, "Cookie", "AWSELBCORS=0; AWSELB=0"));
            Json.Obj msg = objOrThrow(root, "message");
            int code = objOrThrow(msg, "header").optInt("status_code", 0);
            if (code == 401) continue;
            Json.Obj body = msg.optObj("body");
            Json.Obj calls = body != null ? body.optObj("macro_calls") : null;
            if (calls == null) return null;
            Json.Obj mt = calls.optObj("matcher.track.get");
            Json.Obj mtm = mt != null ? mt.optObj("message") : null;
            Json.Obj mtb = mtm != null ? mtm.optObj("body") : null;
            Json.Obj track = mtb != null ? mtb.optObj("track") : null;
            if (track == null || track.optInt("instrumental", 0) == 1 || track.optInt("restricted", 0) == 1) return null;
            if (!sameSong(artist, title, track.optString("artist_name"), track.optString("track_name"))) return null;
            Json.Obj sub = calls.optObj("track.subtitles.get");
            Json.Obj sm = sub != null ? sub.optObj("message") : null;
            if (sm != null && objOrThrow(sm, "header").optInt("status_code", 0) == 401) continue;
            Json.Obj sb = sm != null ? sm.optObj("body") : null;
            Json.Arr list = sb != null ? sb.optArr("subtitle_list") : null;
            if (list == null || list.length() == 0) return null;
            Json.Obj first = list.optObj(0);
            Json.Obj st = first != null ? first.optObj("subtitle") : null;
            if (st == null || st.optInt("restricted", 0) == 1) return null;
            String lrc = st.optString("subtitle_body", "");
            return synced(lrc) ? new Result(lrc, "Musixmatch") : null;
        }
        return null;
    }

    // ---------------- NetEase ----------------

    private static Result fromNetease(String artist, String title, long durMs) throws Exception {
        String s = mainArtist(artist) + " " + cleanTitle(title);
        Json.Obj root = parseObjOrThrow(http("https://music.163.com/api/search/get?type=1&limit=10&s=" + enc(s),
                "Referer", "https://music.163.com/"));
        Json.Obj res = root.optObj("result");
        Json.Arr songs = res != null ? res.optArr("songs") : null;
        if (songs == null) return null;
        for (int i = 0; i < songs.length(); i++) {
            Json.Obj song = songs.optObj(i);
            if (song == null) continue;
            Json.Arr ar = song.optArr("artists");
            StringBuilder names = new StringBuilder();
            if (ar != null) {
                for (int k = 0; k < ar.length(); k++) {
                    Json.Obj a = ar.optObj(k);
                    if (a != null) names.append(a.optString("name", "")).append(' ');
                }
            }
            if (!sameSong(artist, title, names.toString(), song.optString("name", ""))) continue;
            long d = song.optLong("duration", 0);
            if (durMs > 0 && d > 0 && Math.abs(d - durMs) > 5000) continue;
            Json.Obj lyr = parseObjOrThrow(http("https://music.163.com/api/song/lyric?lv=1&kv=1&tv=-1&id=" + song.optLong("id", 0),
                    "Referer", "https://music.163.com/"));
            Json.Obj l = lyr.optObj("lrc");
            String lrc = l != null ? l.optString("lyric", "") : "";
            if (lrc.contains("纯音乐")) return null;
            StringBuilder out = new StringBuilder();
            for (String line : lrc.split("\n")) {
                if (!CREDIT.matcher(line).find()) out.append(line).append('\n');
            }
            if (synced(out.toString())) return new Result(out.toString(), "NetEase");
        }
        return null;
    }
}
