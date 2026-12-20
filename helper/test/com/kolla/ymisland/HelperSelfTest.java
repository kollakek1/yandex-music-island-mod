package com.kolla.ymisland;

import java.nio.charset.StandardCharsets;

/**
 * JVM-самотест чистой логики helper'а (без Android): LRC, HMAC-подпись, HTTP-клиент, LRCLIB,
 * анонимный поиск trackId Яндекс Музыки, эвристики LyricsFallback.
 *
 * Запуск: см. run-tests.ps1 (классpath: out/helper-classes + test-classes + org.json jar).
 */
public final class HelperSelfTest {
    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        testJson();
        testLrc();
        testHmac();
        testPlausible();
        testHttp();
        testLiveLyrics();
        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("PASS " + name);
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    private static void checkEq(String name, Object expected, Object actual) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (!ok) System.out.println("  expected=" + expected + " actual=" + actual);
        check(name, ok);
    }

    // ------------------------------------------------------------------ Json

    private static void testJson() {
        Json.Obj o = Json.parseObj("{\"a\":1,\"b\":\"x\\ny\\\"z\",\"c\":[1,2.5,-3e2,true,false,null],\"d\":{\"k\":\"v\"},\"a\":2}");
        check("json.dup last wins", o != null && o.optInt("a", 0) == 2);
        checkEq("json.escape", "x\ny\"z", o == null ? null : o.optString("b", ""));
        Json.Arr arr = o == null ? null : o.optArr("c");
        check("json.array len", arr != null && arr.length() == 6);
        if (arr != null) {
            check("json.array num", arr.opt(0) instanceof Long && ((Number) arr.opt(0)).intValue() == 1);
            check("json.array double", arr.opt(1) instanceof Double && ((Number) arr.opt(1)).doubleValue() == 2.5);
            check("json.array exp", arr.opt(2) instanceof Double && ((Number) arr.opt(2)).doubleValue() == -300.0);
            check("json.array bool", Boolean.TRUE.equals(arr.opt(3)) && Boolean.FALSE.equals(arr.opt(4)));
            check("json.array null", arr.opt(5) == null);
        }
        Json.Obj d = o == null ? null : o.optObj("d");
        checkEq("json.nested", "v", d == null ? null : d.optString("k", ""));
        check("json.bad null", Json.parseObj("{bad") == null && Json.parseArr("[1,") == null);
        Json.Obj u = Json.parseObj("{\"t\":\"\\u041f\\u0440\\u0438\\u0432\\u0435\\u0442\"}");
        checkEq("json.unicode", "Привет", u == null ? null : u.optString("t", ""));
        Json.Obj idObj = Json.parseObj("{\"id\":123}");
        checkEq("json.number optStr", "123", idObj == null ? null : JsonUtil.optStr(idObj, "id"));
        Json.Arr top = Json.parseArr("[{\"x\":1},{\"x\":2}]");
        check("json.top array", top != null && top.length() == 2 && top.optObj(1).optInt("x", 0) == 2);
    }

    // ------------------------------------------------------------------ LRC

    private static void testLrc() {
        String raw = "\uFEFF[ar:Queen]\r\n[00:01.00]Line one\r\n[00:05.50]Line two\r\n[01:02.345]Line three\r\n";
        String norm = Lrc.normalizeSynced(raw);
        check("lrc.normalizeSynced non-empty", !norm.isEmpty());
        check("lrc.no-BOM", !norm.startsWith("\uFEFF"));
        check("lrc.no-CR", norm.indexOf('\r') < 0);
        check("lrc.keeps-lines", norm.contains("[00:01.00]Line one") && norm.contains("[01:02.345]Line three"));
        check("lrc.hasTimestamps true", Lrc.hasTimestamps(norm));
        check("lrc.hasTimestamps brackets", Lrc.hasTimestamps("[1:02.5]x"));
        check("lrc.hasTimestamps 3-digit min", Lrc.hasTimestamps("[123:45.678]x"));
        check("lrc.hasTimestamps meta false", !Lrc.hasTimestamps("[ar:Queen]\n[ti:Song]"));
        checkEq("lrc.plain not synced", "", Lrc.normalizeSynced("[ar:Queen]\njust plain lyrics\nno timestamps"));
        checkEq("lrc.normalizeAny plain", "hello\nworld", Lrc.normalizeAny("\uFEFFhello\r\nworld\r\n"));
        checkEq("lrc.empty", "", Lrc.normalizeSynced(null));
        checkEq("lrc.stripMetaTags", "[00:01.00]Hello\n[00:02.00]World",
                Lrc.stripMetaTags("[ar:Queen]\n[ti:Song]\n[00:01.00]Hello\n[offset:0]\n[00:02.00]World"));

        StringBuilder sb = new StringBuilder();
        String line = "[00:01.00]Привет мир, это длинная строка текста для проверки обрезки \n";
        while (sb.length() * 2 < Lrc.MAX_BYTES + 50_000) sb.append(line);
        String truncated = Lrc.truncateForBinder(sb.toString());
        byte[] tb = truncated.getBytes(StandardCharsets.UTF_8);
        check("lrc.truncate <= MAX_BYTES", tb.length <= Lrc.MAX_BYTES);
        check("lrc.truncate > half", tb.length > Lrc.MAX_BYTES / 2);
        check("lrc.truncate line boundary", truncated.endsWith("обрезки ") || truncated.endsWith("обрезки"));
        check("lrc.truncate utf8 valid", !truncated.contains("\uFFFD"));
        check("lrc.truncate short unchanged", Lrc.truncateForBinder("abc").equals("abc"));
    }

    // ------------------------------------------------------------------ HMAC / sign

    private static void testHmac() {
        checkEq("hmac.12345", "Ucx7ny+5EZuyvj1G6+agFdud6MV8nQXkvdrNs95cyEM=",
                YandexLyrics.signLyrics("12345", 1700000000L));
        checkEq("hmac.987654321", "uCAcjUDESw7ZMR05KXfw91VXM8BbUYr3bfqg/AmhQxI=",
                YandexLyrics.signLyrics("987654321", 1766160000L));
        checkEq("hmac.1.0", "rKN2cilI8jenizEIalX0Wj4LnCr8QxuxzfCcOQsyRJo=",
                YandexLyrics.signLyrics("1", 0L));
        check("urlenc.sign", Http.enc("Ucx7ny+5E/=").equals("Ucx7ny%2B5E%2F%3D"));
        check("urlenc.space", Http.enc("a b").equals("a+b"));
        checkEq("lyrics.no-token", "", YandexLyrics.getLyricsLrc("", "12345", 355000L));
        checkEq("lyrics.bad-track", "", YandexLyrics.getLyricsLrc("dummy", "not-a-number", 0L));
        checkEq("uid.no-token", "", YandexLyrics.getUid(""));
    }

    // ------------------------------------------------------------------ LyricsFallback heuristics

    private static void testPlausible() {
        String real = "[00:01.00]Is this the real life?\n[00:02.00]Is this just fantasy?\n[00:03.00]Caught in a landslide";
        check("plausible.real", LyricsFallback.plausible(real, "Queen", "Bohemian Rhapsody"));
        String fake = "[00:01.00]La la la\n[00:02.00]Na na na\n[00:03.00]Da da da";
        check("plausible.fake rejected", !LyricsFallback.plausible(fake, "Queen", "Bohemian Rhapsody"));
        String ru = "[00:01.00]Привет, это тест\n[00:02.00]Вторая строка текста\n[00:03.00]Третья строка, конец.";
        check("plausible.cyr ok", LyricsFallback.plausible(ru, "Кино", "Группа крови"));
        String enForRu = "[00:01.00]Hello, this is a test\n[00:02.00]Second line of the text\n[00:03.00]Third line, the end.";
        check("plausible.cyr mismatch rejected", !LyricsFallback.plausible(enForRu, "Кино", "Группа крови"));
        checkEq("norm", "bohemianrhapsody", LyricsFallback.norm("Bohemian Rhapsody!"));
    }

    // ------------------------------------------------------------------ HTTP

    private static void testHttp() {
        Http.Result bad = Http.get("https://nonexistent.invalid.example/api", null, 2500, 2500);
        checkEq("http.bad-host code=-1", -1, bad.code);
        check("http.bad-host !ok", !bad.ok());

        java.util.Map<String, String> h = new java.util.LinkedHashMap<String, String>();
        h.put("Lrclib-Client", "origin-island-direct-test");
        Http.Result r = Http.get("https://lrclib.net/api/search?track_name=Bohemian%20Rhapsody&artist_name=Queen",
                h, 10000, 15000);
        checkEq("http.lrclib 200", 200, r.code);
        check("http.lrclib json array", r.body.trim().startsWith("[") && r.body.contains("syncedLyrics"));
    }

    // ------------------------------------------------------------------ live lyrics + yandex search

    private static void testLiveLyrics() {
        long t0 = System.currentTimeMillis();
        LyricsFallback.Result r = LyricsFallback.find("Queen", "Bohemian Rhapsody", 355000L);
        long dt = System.currentTimeMillis() - t0;
        check("live.fallback found", r != null && r.lrc != null && !r.lrc.isEmpty());
        if (r != null) {
            System.out.println("  live.fallback source=" + r.source + " len=" + r.lrc.length() + " in " + dt + " ms");
            check("live.fallback synced", Lrc.hasTimestamps(r.lrc) && Lrc.hasTimestamps(r.lrc));
            System.out.println("  live.fallback head=" + r.lrc.substring(0, Math.min(90, r.lrc.length())).replace('\n', '|'));
        }
        LyricsFallback.Result none = LyricsFallback.find("", "", 0);
        check("live.fallback empty title null", none == null);

        long t1 = System.currentTimeMillis();
        String trackId = YandexLyrics.findTrackIdBySearch("Bohemian Rhapsody", "Queen", 355890L);
        long dt1 = System.currentTimeMillis() - t1;
        System.out.println("  live.yandex search trackId=" + trackId + " in " + dt1 + " ms");
        check("live.yandex search numeric", trackId != null && trackId.matches("\\d+"));
        String miss = YandexLyrics.findTrackIdBySearch("zzzz qqqq nonexistent song 12345", "nobody xyz", 0L);
        checkEq("live.yandex search miss empty", "", miss);
    }
}
