package io.github.xkkabishou.vtmusic.xposed.hooks

import android.content.Context
import android.media.session.MediaSession
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.xkkabishou.vtmusic.lyric.QrcToLrcConverter
import io.github.xkkabishou.vtmusic.protocol.BridgeProtocol
import io.github.xkkabishou.vtmusic.xposed.FreeMusicEntry
import java.io.File
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Hooks QQ Music Lite (`com.tencent.freemusic`) to publish authoritative song ID,
 * favorite state, and normalized LRC lyrics via `QQFreeMusicSession` extras.
 */
object FreeMusicSideHook {

    private const val TAG = "${FreeMusicEntry.TAG}/FreeMusic"
    private const val HOST_SESSION_CLASS = "cn.wenyu.bodian.HostMediaSession"
    private const val DESK_LYRIC_CLASS = "cn.wenyu.bodian.method.DeskLyricController"
    private const val OPEN_API_SDK_CLASS = "com.tencent.qqmusic.openapisdk.core.OpenApiSDK"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "ofm-lyric-io").apply { isDaemon = true }
    }
    private val seqCounter = AtomicLong(0L)
    private val lrcCache = LruCache<String, String>(64)
    private val inFlightSongs = Collections.synchronizedSet(HashSet<String>())

    @Volatile
    private var appClassLoader: ClassLoader? = null

    @Volatile
    private var hostSessionClass: Class<*>? = null

    @Volatile
    private var openApiSdkClass: Class<*>? = null

    @Volatile
    private var currentSongId: String = ""

    @Volatile
    private var currentSongMid: String? = null

    @Volatile
    private var currentTitle: String = ""

    @Volatile
    private var currentFavorite: Boolean = false

    @Volatile
    private var lastPublishedKey: String = ""

    @Volatile
    private var lastPlayPollMs: Long = 0L

    private data class ResolvedSong(
        val songId: String,
        val numericSongId: Long?,
        val songMid: String?,
        val title: String,
        val artist: String
    )

    fun install(classLoader: ClassLoader) {
        appClassLoader = classLoader
        try {
            val hostCls = XposedHelpers.findClass(HOST_SESSION_CLASS, classLoader)
            hostSessionClass = hostCls
            openApiSdkClass = XposedHelpers.findClassIfExists(OPEN_API_SDK_CLASS, classLoader)

            XposedHelpers.findAndHookMethod(
                hostCls,
                "v",
                Context::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        XposedBridge.log("$TAG: HostMediaSession.v initialized")
                        syncFromPlayer(reason = "session_init", retryAttempt = 0)
                        mainHandler.postDelayed({ syncFromPlayer("session_init_delay", retryAttempt = 1) }, 600L)
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                hostCls,
                "K",
                String::class.java,
                String::class.java,
                Long::class.javaPrimitiveType,
                String::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val title = param.args[0] as? String ?: ""
                        val artist = param.args[1] as? String ?: ""
                        syncFromPlayer(
                            reason = "metadata_change",
                            fallbackTitle = title,
                            fallbackArtist = artist,
                            retryAttempt = 0
                        )
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                hostCls,
                "G",
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        currentFavorite = param.args[0] as Boolean
                        publishCurrentExtras("favorite_update")
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                hostCls,
                "M",
                Boolean::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val isPlaying = param.args[0] as Boolean
                        if (!isPlaying) return
                        val now = System.currentTimeMillis()
                        if (currentSongId.isEmpty() || now - lastPlayPollMs >= 2000L) {
                            lastPlayPollMs = now
                            val resolved = resolveCurrentSong("", "")
                            if (resolved != null && resolved.songId != currentSongId) {
                                syncFromPlayer("play_state_sync", retryAttempt = 0)
                            }
                        }
                    }
                }
            )

            hookDeskLyricCollect(classLoader)
            XposedBridge.log("$TAG: hooks installed successfully")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: install failed: $t")
        }
    }

    private fun hookDeskLyricCollect(classLoader: ClassLoader) {
        try {
            val deskCls = XposedHelpers.findClassIfExists(DESK_LYRIC_CLASS, classLoader) ?: return
            XposedHelpers.findAndHookMethod(
                deskCls,
                "u",
                String::class.java,
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val songId = param.args[0] as? String
                        val isLike = param.args[1] as Boolean
                        if (songId.isNullOrBlank() || currentSongId.isEmpty() || songId == currentSongId) {
                            currentFavorite = isLike
                            publishCurrentExtras("desk_lyric_collect")
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: DeskLyricController.u hook skipped: $t")
        }
    }

    private fun syncFromPlayer(
        reason: String,
        fallbackTitle: String = "",
        fallbackArtist: String = "",
        retryAttempt: Int
    ) {
        val hostCls = hostSessionClass ?: return
        currentFavorite = runCatching { XposedHelpers.getStaticBooleanField(hostCls, "n") }
            .getOrDefault(currentFavorite)

        val prevSongId = currentSongId
        val title = fallbackTitle.ifBlank {
            runCatching { XposedHelpers.getStaticObjectField(hostCls, "e") as? String }.getOrNull().orEmpty()
        }
        val artist = fallbackArtist.ifBlank {
            runCatching { XposedHelpers.getStaticObjectField(hostCls, "f") as? String }.getOrNull().orEmpty()
        }

        val resolved = resolveCurrentSong(title, artist)
        if (resolved == null) {
            if (retryAttempt < 2) {
                mainHandler.postDelayed(
                    { syncFromPlayer(reason, title, artist, retryAttempt + 1) },
                    350L
                )
            }
            return
        }

        // When metadata K() fires slightly before OpenApiSDK switches currentSongInfo,
        // schedule a short confirming re-poll so we catch the updated songId promptly.
        val titleMismatch = title.isNotBlank() &&
            resolved.title.isNotBlank() &&
            !resolved.title.equals(title, ignoreCase = true)
        if (titleMismatch && retryAttempt < 2) {
            mainHandler.postDelayed(
                { syncFromPlayer("${reason}_recheck", title, artist, retryAttempt + 1) },
                350L * (retryAttempt + 1)
            )
        }

        val songChanged = resolved.songId != prevSongId
        currentSongId = resolved.songId
        currentSongMid = resolved.songMid
        currentTitle = title.ifBlank { resolved.title }

        if (songChanged || lrcCache.get(resolved.songId).isNullOrEmpty()) {
            publishCurrentExtras(reason)
            ensureLyricsLoaded(resolved)
        } else {
            publishCurrentExtras(reason)
        }
    }

    private fun resolveCurrentSong(fallbackTitle: String, fallbackArtist: String): ResolvedSong? {
        val sdkCls = openApiSdkClass
        if (sdkCls != null) {
            val songInfo = runCatching {
                val playerApi = XposedHelpers.callStaticMethod(sdkCls, "getPlayerApi")
                XposedHelpers.callMethod(playerApi, "getCurrentSongInfo")
            }.getOrNull()

            if (songInfo != null) {
                val idLong = runCatching {
                    (XposedHelpers.callMethod(songInfo, "getSongId") as? Number)?.toLong() ?: 0L
                }.getOrDefault(0L)
                val mid = runCatching {
                    XposedHelpers.callMethod(songInfo, "getSongMid") as? String
                }.getOrNull()
                val name = runCatching {
                    XposedHelpers.callMethod(songInfo, "getSongName") as? String
                }.getOrNull().orEmpty()
                val singer = runCatching {
                    XposedHelpers.callMethod(songInfo, "getSingerName") as? String
                }.getOrNull().orEmpty()

                if (idLong > 0L) {
                    return ResolvedSong(
                        songId = idLong.toString(),
                        numericSongId = idLong,
                        songMid = mid,
                        title = name.ifBlank { fallbackTitle },
                        artist = singer.ifBlank { fallbackArtist }
                    )
                }
                if (!mid.isNullOrBlank()) {
                    return ResolvedSong(
                        songId = mid,
                        numericSongId = null,
                        songMid = mid,
                        title = name.ifBlank { fallbackTitle },
                        artist = singer.ifBlank { fallbackArtist }
                    )
                }
            }
        }

        if (fallbackTitle.isNotBlank()) {
            val synthetic = "fm_${(fallbackTitle + "|" + fallbackArtist).hashCode().toUInt()}"
            return ResolvedSong(
                songId = synthetic,
                numericSongId = null,
                songMid = null,
                title = fallbackTitle,
                artist = fallbackArtist
            )
        }
        return null
    }

    private fun ensureLyricsLoaded(song: ResolvedSong) {
        val songId = song.songId
        if (!lrcCache.get(songId).isNullOrEmpty()) return
        if (!inFlightSongs.add(songId)) return

        ioExecutor.execute {
            try {
                val fromDisk = readCachedLyricFromDisk(songId)
                if (fromDisk.isNotEmpty()) {
                    lrcCache.put(songId, fromDisk)
                    inFlightSongs.remove(songId)
                    mainHandler.post {
                        if (currentSongId == songId) {
                            publishCurrentExtras("lrc_disk_cache")
                        }
                    }
                    return@execute
                }

                val requestedSdk = requestLyricViaOpenApi(song)
                if (!requestedSdk) {
                    inFlightSongs.remove(songId)
                }

                // Fallback disk re-check in case QQ Music Lite writes the cache file asynchronously.
                mainHandler.postDelayed({
                    if (currentSongId == songId && lrcCache.get(songId).isNullOrEmpty()) {
                        ioExecutor.execute {
                            val retryDisk = readCachedLyricFromDisk(songId)
                            inFlightSongs.remove(songId)
                            if (retryDisk.isNotEmpty()) {
                                lrcCache.put(songId, retryDisk)
                                mainHandler.post {
                                    if (currentSongId == songId) {
                                        publishCurrentExtras("lrc_disk_retry")
                                    }
                                }
                            }
                        }
                    } else {
                        inFlightSongs.remove(songId)
                    }
                }, 1500L)
            } catch (t: Throwable) {
                inFlightSongs.remove(songId)
                XposedBridge.log("$TAG: lyric load error for $songId: $t")
            }
        }
    }

    private fun readCachedLyricFromDisk(songId: String): String {
        val hostCls = hostSessionClass ?: return ""
        val ctx = runCatching {
            XposedHelpers.getStaticObjectField(hostCls, "b") as? Context
        }.getOrNull() ?: return ""

        val lyricDir = File(ctx.cacheDir, "lyric")
        if (!lyricDir.isDirectory) return ""

        val candidates = arrayOf(
            File(lyricDir, "$songId.qrc"),
            File(lyricDir, "$songId.lrc")
        )
        for (file in candidates) {
            if (!file.isFile || !file.canRead()) continue
            val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
            val converted = QrcToLrcConverter.toStandardLrc(raw)
            if (converted.isNotEmpty()) {
                return converted
            }
        }
        return ""
    }

    private fun requestLyricViaOpenApi(song: ResolvedSong): Boolean {
        val cl = appClassLoader ?: return false
        val sdkCls = openApiSdkClass ?: return false
        if (song.numericSongId == null && song.songMid.isNullOrBlank()) return false

        return try {
            val openApi = XposedHelpers.callStaticMethod(sdkCls, "getOpenApi") ?: return false
            val fn1Class = XposedHelpers.findClass("kotlin.jvm.functions.Function1", cl)
            val unitInstance = runCatching {
                val unitCls = XposedHelpers.findClass("kotlin.Unit", cl)
                XposedHelpers.getStaticObjectField(unitCls, "INSTANCE")
            }.getOrNull()

            val songId = song.songId
            val callback = Proxy.newProxyInstance(cl, arrayOf(fn1Class)) { _, method, args ->
                when (method.name) {
                    "invoke" -> {
                        val resp = args?.firstOrNull()
                        handleOpenApiLyricResponse(songId, resp)
                        unitInstance
                    }
                    "toString" -> "VTMUSICLyricCallback($songId)"
                    "hashCode" -> songId.hashCode()
                    "equals" -> false
                    else -> null
                }
            }

            XposedHelpers.callMethod(
                openApi,
                "f",
                arrayOf<Class<*>>(Long::class.javaObjectType, String::class.java, fn1Class),
                song.numericSongId,
                song.songMid,
                callback
            )
            true
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: OpenApi lyric request failed for ${song.songId}: $t")
            false
        }
    }

    private fun handleOpenApiLyricResponse(songId: String, resp: Any?) {
        inFlightSongs.remove(songId)
        if (resp == null) return
        try {
            val ok = XposedHelpers.callMethod(resp, "l") as? Boolean ?: false
            if (!ok) return
            val lyric = XposedHelpers.callMethod(resp, "b") ?: return

            val qrcRaw = runCatching { XposedHelpers.callMethod(lyric, "getQrcLyric") as? String }.getOrNull()
            val lrcRaw = runCatching { XposedHelpers.callMethod(lyric, "getLrcLyric") as? String }.getOrNull()

            val converted = QrcToLrcConverter.toStandardLrc(lrcRaw)
                .ifEmpty { QrcToLrcConverter.toStandardLrc(qrcRaw) }
            if (converted.isEmpty()) return

            lrcCache.put(songId, converted)
            mainHandler.post {
                if (currentSongId == songId) {
                    publishCurrentExtras("lrc_openapi")
                }
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: handleOpenApiLyricResponse failed: $t")
        }
    }

    private fun publishCurrentExtras(reason: String) {
        val hostCls = hostSessionClass ?: return
        val sessionCompat = runCatching {
            XposedHelpers.getStaticObjectField(hostCls, "a")
        }.getOrNull() ?: return

        val songId = currentSongId
        val title = currentTitle
        val fav = currentFavorite
        val lrc = if (songId.isNotEmpty()) lrcCache.get(songId).orEmpty() else ""

        val dedupKey = "$songId|$title|$fav|${lrc.length}|${lrc.hashCode()}"
        if (dedupKey == lastPublishedKey && reason != "session_init") {
            return
        }
        lastPublishedKey = dedupKey

        val seq = seqCounter.incrementAndGet()
        val bundle = Bundle().apply {
            putString(BridgeProtocol.KEY_SONG_ID, songId)
            putString(BridgeProtocol.KEY_TITLE, title)
            putBoolean(BridgeProtocol.KEY_FAVORITE, fav)
            putString(BridgeProtocol.KEY_LRC, lrc)
            putLong(BridgeProtocol.KEY_SEQ, seq)
        }

        try {
            XposedHelpers.callMethod(sessionCompat, "setExtras", bundle)
            XposedBridge.log(
                "$TAG: published extras($reason) songId=$songId fav=$fav lrcLen=${lrc.length} seq=$seq"
            )
        } catch (t: Throwable) {
            runCatching {
                val fwk = XposedHelpers.callMethod(sessionCompat, "getMediaSession") as? MediaSession
                fwk?.setExtras(bundle)
            }.onFailure {
                XposedBridge.log("$TAG: setExtras failed: $t / $it")
            }
        }
    }
}
