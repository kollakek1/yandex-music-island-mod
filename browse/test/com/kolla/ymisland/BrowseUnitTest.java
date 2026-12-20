package com.kolla.ymisland;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

/**
 * JVM-тесты чистой логики IslandBrowse (разбор JSON/обложек/mediaId, bridge к IslandPatch).
 * Запускаются с android.jar (стабы) + реальным org.json + test-stub IslandPatch.
 * Android-зависимые пути (Bundle/Uri/Log/SystemClock) в этих тестах не вызываются.
 */
public final class BrowseUnitTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testNormalizeCover();
        testPlaylistId();
        testTrackIdExtraction();
        testCallers();
        testParseTrack();
        testParseLikedBody();
        testParsePlaylists();
        testParsePlaylistTracks();
        testPatchBridge();
        testEntryPointsNullSafe();

        System.out.println("PASSED=" + passed + " FAILED=" + failed);
        if (failed > 0) System.exit(1);
    }

    private static void check(boolean cond, String name) {
        if (cond) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL: " + name);
        }
    }

    private static void eq(Object actual, Object expected, String name) {
        boolean ok = expected == null ? actual == null : expected.equals(actual);
        if (!ok) System.out.println("  " + name + ": expected=<" + expected + "> actual=<" + actual + ">");
        check(ok, name);
    }

    private static void testNormalizeCover() {
        eq(IslandBrowse.normalizeCover("avatars.yandex.net/get-music-content/1/2/%%"),
                "https://avatars.yandex.net/get-music-content/1/2/460x460", "cover %% prefix");
        eq(IslandBrowse.normalizeCover("//avatars.mds.yandex.net/get-music-content/1/2/600x600"),
                "https://avatars.mds.yandex.net/get-music-content/1/2/460x460", "cover // + size");
        eq(IslandBrowse.normalizeCover("https://avatars.mds.yandex.net/x/m600x600"),
                "https://avatars.mds.yandex.net/x/m460x460", "cover m-size");
        eq(IslandBrowse.normalizeCover("http://x.y/z/%%"), "https://x.y/z/460x460", "cover http->https");
        eq(IslandBrowse.normalizeCover("ftp://bad/%%"), "", "cover bad scheme");
        eq(IslandBrowse.normalizeCover("   "), "", "cover empty");
        eq(IslandBrowse.normalizeCover(null), "", "cover null");
    }

    private static void testPlaylistId() {
        String[] a = IslandBrowse.parsePlaylistId("island:playlist:12345:3");
        check(a != null && "12345".equals(a[0]) && "3".equals(a[1]), "playlist id simple");
        String[] b = IslandBrowse.parsePlaylistId("island:playlist:12345:1001");
        check(b != null && "1001".equals(b[1]), "playlist id kind");
        check(IslandBrowse.parsePlaylistId("island:playlist:abc:3") == null, "playlist id non-digit owner");
        check(IslandBrowse.parsePlaylistId("island:playlist:12345:") == null, "playlist id empty kind");
        check(IslandBrowse.parsePlaylistId("island:playlist:12345:3:4") == null, "playlist id extra colon");
        check(IslandBrowse.parsePlaylistId("island:playlist:12345") == null, "playlist id no kind");
        check(IslandBrowse.parsePlaylistId("island:track:12345") == null, "playlist id wrong prefix");
        check(IslandBrowse.parsePlaylistId(null) == null, "playlist id null");
    }

    private static void testTrackIdExtraction() {
        eq(IslandBrowse.extractTrackIdFromString(
                        "track_playable_base_prefix_123456 track_playable_content_id_777"),
                "123456", "native track id");
        eq(IslandBrowse.extractTrackIdFromString("12345678"), "12345678", "digits id");
        eq(IslandBrowse.extractTrackIdFromString("1"), "", "short synthetic id");
        eq(IslandBrowse.extractTrackIdFromString("1234"), "1234", "pure digits ≥4 are a track id candidate");
        check(IslandBrowse.isShortSyntheticId("1234"), "but 1-4 digit ids are guarded as synthetic in onAddMediaItems");
        eq(IslandBrowse.extractTrackIdFromString("track_playable_base_prefix_555 track_playable_content_id_9"),
                "555", "native prefix wins even for short id");
        eq(IslandBrowse.extractTrackIdFromString("track_playable_base_prefix_123456 track_playable_content_id_777"),
                "123456", "two numbers → first (track)");
        eq(IslandBrowse.extractTrackIdFromString("foo 999999 bar"), "999999", "long digits fallback");
        eq(IslandBrowse.extractTrackIdFromString(null), "", "null");

        eq(IslandBrowse.cleanTrackId("12345"), "12345", "clean id");
        eq(IslandBrowse.cleanTrackId(" 12345:abc "), "12345", "clean composite");
        eq(IslandBrowse.cleanTrackId(""), "", "clean empty");
        check(IslandBrowse.isShortSyntheticId("1"), "synthetic 1");
        check(IslandBrowse.isShortSyntheticId("9999"), "synthetic 9999");
        check(!IslandBrowse.isShortSyntheticId("12345"), "not synthetic 5 digits");
        check(!IslandBrowse.isShortSyntheticId("a"), "not synthetic letter");
    }

    private static void testCallers() {
        check(IslandBrowse.isVivoCaller("com.vivo.musicwidgetmix"), "vivo musicwidgetmix");
        check(IslandBrowse.isVivoCaller("com.vivo.systemuiplugin"), "vivo systemuiplugin");
        check(IslandBrowse.isVivoCaller("android"), "system uid");
        check(IslandBrowse.isVivoCaller("com.android.systemui"), "systemui");
        check(IslandBrowse.isVivoCaller("com.vivo.musicmixcard"), "vivo musicmixcard");
        check(IslandBrowse.isVivoCaller("com.some.unknown"), "unknown non-allowlist caller gets our tree");
        check(!IslandBrowse.isVivoCaller("com.google.android.projection.gearhead"), "android auto untouched");
        check(!IslandBrowse.isVivoCaller("com.google.android.googlequicksearchbox"), "google app untouched");
        check(!IslandBrowse.isVivoCaller("com.google.android.wearable.app"), "wear untouched");
        check(!IslandBrowse.isVivoCaller("com.google.android.carassistant"), "carassistant untouched");
        check(!IslandBrowse.isVivoCaller("com.yandex.music.sdk.demo"), "sdk demo untouched");
        check(!IslandBrowse.isVivoCaller(""), "empty untouched");
        check(!IslandBrowse.isVivoCaller(null), "null untouched");
    }

    private static void testParseTrack() throws Exception {
        String json = "{\"id\":\"123456\",\"title\":\"Song\",\"artists\":[{\"name\":\"A\"},{\"name\":\"B\"}],"
                + "\"albums\":[{\"id\":777,\"title\":\"Alb\",\"coverUri\":\"avatars.yandex.net/get-music-content/1/2/%%\"}],"
                + "\"durationMs\":185000,\"liked\":true,\"likeState\":\"liked\"}";
        IslandBrowse.TrackInfo t = IslandBrowse.parseTrack(new JSONObject(json), false);
        check(t != null, "track parsed");
        if (t != null) {
            eq(t.id, "123456", "track id");
            eq(t.title, "Song", "track title");
            eq(t.artist, "A, B", "track artists");
            eq(t.album, "Alb", "track album");
            eq(t.albumId, "777", "track albumId");
            eq(t.coverUrl, "https://avatars.yandex.net/get-music-content/1/2/460x460", "track cover");
            eq(t.durationMs, 185000L, "track durationMs");
            check(t.liked, "track liked");
        }

        // rich-wrapper {"track": {...}}
        String wrapped = "{\"recent\":true,\"track\":{\"id\":\"987654\",\"title\":\"W\",\"artists\":[\"StrArt\"],"
                + "\"duration\":200,\"coverUri\":\"//c.d/e/800x800\"}}";
        IslandBrowse.TrackInfo w = IslandBrowse.parseTrack(new JSONObject(wrapped), true);
        check(w != null, "wrapped parsed");
        if (w != null) {
            eq(w.id, "987654", "wrapped id");
            eq(w.title, "W", "wrapped title");
            eq(w.artist, "StrArt", "wrapped string artist");
            eq(w.durationMs, 200000L, "wrapped duration seconds→ms");
            eq(w.coverUrl, "https://c.d/e/460x460", "wrapped cover");
            check(w.liked, "wrapped forceLiked");
        }

        // forceLiked=false, likeState=neutral
        IslandBrowse.TrackInfo n = IslandBrowse.parseTrack(
                new JSONObject("{\"id\":42,\"likeState\":\"neutral\",\"title\":\"T\"}"), false);
        check(n != null && !n.liked, "neutral not liked");

        check(IslandBrowse.parseTrack(new JSONObject("{\"title\":\"no id\"}"), false) == null, "track without id skipped");
        check(IslandBrowse.parseTrack(null, false) == null, "track null");
    }

    private static void testParseLikedBody() throws Exception {
        String likes = "{\"result\":{\"tracks\":[{\"track\":{\"id\":\"111\",\"title\":\"One\",\"artists\":[{\"name\":\"X\"}],\"durationMs\":1000}},"
                + "{\"track\":{\"id\":\"222\",\"title\":\"Two\",\"artists\":[{\"name\":\"Y\"}],\"durationMs\":2000}},"
                + "{\"track\":null}]}}";
        List<IslandBrowse.TrackInfo> l = IslandBrowse.parseLikedBody(likes, true);
        check(l != null && l.size() == 2, "liked tracks size");
        if (l != null && l.size() == 2) {
            eq(l.get(0).id, "111", "liked[0] id");
            eq(l.get(1).id, "222", "liked[1] id");
            check(l.get(0).liked && l.get(1).liked, "liked forced true");
        }

        String library = "{\"result\":{\"library\":{\"tracks\":[{\"id\":\"333\",\"title\":\"L\"}]}}}";
        List<IslandBrowse.TrackInfo> lib = IslandBrowse.parseLikedBody(library, true);
        check(lib != null && lib.size() == 1 && "333".equals(lib.get(0).id), "likes/tracks library.tracks");

        String items = "{\"result\":{\"items\":[{\"id\":\"444\",\"title\":\"I\"}]}}";
        List<IslandBrowse.TrackInfo> it = IslandBrowse.parseLikedBody(items, true);
        check(it != null && it.size() == 1 && "444".equals(it.get(0).id), "likes/tracks result.items");

        check(IslandBrowse.parseLikedBody("not json", true) == null, "liked invalid json → null");
        check(IslandBrowse.parseLikedBody("{\"error\":\"x\"}", true) == null, "liked error json → null");
    }

    private static void testParsePlaylists() throws Exception {
        String body = "{\"result\":{\"playlists\":["
                + "{\"owner\":{\"uid\":12345},\"kind\":\"3\",\"title\":\"Мне нравится\",\"trackCount\":10,\"cover\":{\"uri\":\"avatars.yandex.net/get-music-content/1/%%\"}},"
                + "{\"kind\":\"1001\",\"title\":\"My\",\"tracksCount\":5},"
                + "{\"owner\":{\"uid\":\"12345\"},\"kind\":\"3\",\"title\":\"Dup\"},"
                + "{\"title\":\"no kind\"}]}}";
        List<IslandBrowse.PlaylistInfo> pls = IslandBrowse.parsePlaylistsBody(body, "555", false);
        check(pls != null && pls.size() == 2, "playlists size (dedup + no-kind skipped)");
        if (pls != null && pls.size() == 2) {
            eq(pls.get(0).ownerUid, "12345", "playlist owner uid");
            eq(pls.get(0).kind, "3", "playlist kind");
            eq(pls.get(0).title, "Мне нравится", "playlist title");
            eq(pls.get(0).trackCount, 10, "playlist count");
            eq(pls.get(0).coverUrl, "https://avatars.yandex.net/get-music-content/1/460x460", "playlist cover");
            eq(pls.get(1).ownerUid, "555", "playlist fallback owner");
            eq(pls.get(1).trackCount, 5, "playlist count alt key");
        }

        String listBody = "{\"result\":[{\"owner\":{\"uid\":\"777\"},\"kind\":\"42\",\"title\":\"L\"}]}";
        List<IslandBrowse.PlaylistInfo> l = IslandBrowse.parsePlaylistsBody(listBody, "555", true);
        check(l != null && l.size() == 1 && "777".equals(l.get(0).ownerUid), "playlists/list array in result");
        check(IslandBrowse.parsePlaylistsBody("{\"result\":{}}", "1", false) == null, "playlists missing array → null");
        check(IslandBrowse.parsePlaylistsBody("bad", "1", false) == null, "playlists bad json → null");
    }

    private static void testParsePlaylistTracks() throws Exception {
        String body = "{\"result\":{\"tracks\":["
                + "{\"track\":{\"id\":\"1234567\",\"title\":\"P1\",\"artists\":[{\"name\":\"A\"}],\"albums\":[{\"id\":-5,\"title\":\"Al\"}],\"durationMs\":12345}},"
                + "{\"id\":\"7654321\",\"title\":\"P2\"}]}}";
        List<IslandBrowse.TrackInfo> tracks = IslandBrowse.parsePlaylistTracksBody(body);
        check(tracks != null && tracks.size() == 2, "playlist tracks size");
        if (tracks != null && tracks.size() == 2) {
            eq(tracks.get(0).id, "1234567", "playlist track[0] id");
            eq(tracks.get(0).albumId, "5", "playlist track[0] albumId digits");
            eq(tracks.get(1).id, "7654321", "playlist track[1] id");
            check(!tracks.get(0).liked, "playlist track not forced liked");
        }
        check(IslandBrowse.parsePlaylistTracksBody("{\"result\":{}}") == null, "playlist tracks missing → null");
        check(IslandBrowse.parsePlaylistTracksBody("bad") == null, "playlist tracks bad json → null");
    }

    private static void testPatchBridge() throws Exception {
        IslandPatch.token = "test-token";
        IslandPatch.uid = "123456";
        IslandPatch.session = "SESSION";
        IslandPatch.currentMediaId = "media-1";

        Method patchToken = IslandBrowse.class.getDeclaredMethod("patchToken");
        patchToken.setAccessible(true);
        eq(patchToken.invoke(null), "test-token", "patchToken via stub");
        Method patchUid = IslandBrowse.class.getDeclaredMethod("patchUid");
        patchUid.setAccessible(true);
        eq(patchUid.invoke(null), "123456", "patchUid via stub");
        Method patchSession = IslandBrowse.class.getDeclaredMethod("patchSession");
        patchSession.setAccessible(true);
        eq(patchSession.invoke(null), "SESSION", "patchSession via stub");
        Method session = IslandBrowse.class.getDeclaredMethod("session");
        session.setAccessible(true);
        eq(session.invoke(null), "SESSION", "session via stub");

        IslandPatch.token = null;
        eq(patchToken.invoke(null), "", "patchToken null → empty");
        IslandPatch.session = null;
        eq(session.invoke(null), null, "session fallback fails gracefully in JVM");
    }

    private static void testEntryPointsNullSafe() {
        check(IslandBrowse.onGetLibraryRoot(null, null) == null, "onGetLibraryRoot unknown caller → null");
        check(IslandBrowse.onGetItem(null, null, "unknown") == null, "onGetItem unknown id → null");
        check(IslandBrowse.onGetItem(null, null, null) == null, "onGetItem null id → null");
        check(IslandBrowse.onGetChildren(null, "unknown_parent", 0, null) == null, "onGetChildren unknown parent → null");
        check(IslandBrowse.onGetChildren(null, null, 0, null) == null, "onGetChildren null parent → null");
        check(IslandBrowse.onSubscribe(null, "unknown_parent", null) == null, "onSubscribe unknown → null");
        check(IslandBrowse.onAddMediaItems(null, null, null) == null, "onAddMediaItems null list → null");
        check(IslandBrowse.onAddMediaItems(null, null, Arrays.asList("x")) == null, "onAddMediaItems foreign item → null");
    }
}
