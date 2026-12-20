package io.github.xkkabishou.vtmusic.xposed.hooks

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.xkkabishou.vtmusic.protocol.BridgeProtocol
import io.github.xkkabishou.vtmusic.protocol.FreeMusicSessions
import io.github.xkkabishou.vtmusic.protocol.MusicSourceLists
import io.github.xkkabishou.vtmusic.xposed.FreeMusicEntry
import java.util.WeakHashMap

/** 让简洁版显示在随身听和原子岛中，保留通用媒体控制器并同步歌词与收藏。 */
object MusicWidgetMixHook {

    private const val TAG = "${FreeMusicEntry.TAG}/WidgetMix"
    private const val COMMON_UTILS_CLASS = "com.vivo.musicwidgetmix.utils.v"
    private const val BASE_CONTROLLER_CLASS = "com.vivo.musicwidgetmix.controller.c3"
    private const val SESSION_CONTROLLER_CLASS = "com.vivo.musicwidgetmix.controller.z2"
    private const val SESSION_CALLBACK_CLASS = "com.vivo.musicwidgetmix.controller.z2\$b"
    private const val EVENT_BUS_CLASS = "xc.c"
    private const val LRC_EVENT_CLASS = "com.vivo.musicwidgetmix.event.LrcUpdateEvent"
    private const val FAVORITE_EVENT_CLASS = "com.vivo.musicwidgetmix.event.FavoriteStateChangeEvent"
    private const val SONG_INFO_EVENT_CLASS = "com.vivo.musicwidgetmix.event.SongInfoChangeEvent"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val controllerStates = WeakHashMap<Any, ControllerState>()

    private data class ControllerState(
        var lastSongId: String = "",
        var lastTitle: String = "",
        var lastLrc: String = "",
        var lastFavorite: Boolean? = null,
        var lastSeq: Long = 0L,
        var pendingLrcRunnable: Runnable? = null
    )

    fun install(classLoader: ClassLoader) {
        hookDisplayLists(classLoader)
        hookSessionSelector(classLoader)
        hookMediaSessionController(classLoader)
        IslandMediaHook.install(classLoader) { selectPrimaryController(it)?.metadata }
    }

    private fun hookDisplayLists(classLoader: ClassLoader) {
        try {
            val appendHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (param.hasThrowable()) return
                    param.result = MusicSourceLists.withFreeMusic(param.result as List<*>)
                }
            }
            for ((className, methods) in MusicSourceLists.displayMethods) {
                val owner = XposedHelpers.findClass(className, classLoader)
                for (method in methods) {
                    XposedHelpers.findAndHookMethod(owner, method, appendHook)
                }
            }
            XposedBridge.log("$TAG 已加载简洁版显示名单，使用系统媒体会话控制器")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG 显示名单安装失败 $t")
            XposedBridge.log(t)
        }
    }

    private fun hookSessionSelector(classLoader: ClassLoader) {
        try {
            val commonUtilsCls = XposedHelpers.findClass(COMMON_UTILS_CLASS, classLoader)
            XposedHelpers.findAndHookMethod(
                commonUtilsCls,
                "d",
                Context::class.java,
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val pkg = param.args[1] as? String ?: return
                        if (pkg != BridgeProtocol.PKG_FREEMUSIC) return
                        val ctx = param.args[0] as? Context ?: return

                        // 仅剩空会话时也要明确返回空，否则原方法会再次按包名选中它。
                        param.result = selectPrimaryController(ctx)
                    }
                }
            )
            XposedBridge.log("$TAG 已加载简洁版会话选择")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG 简洁版会话选择安装失败 $t")
        }
    }

    private fun selectPrimaryController(context: Context): MediaController? {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        return FreeMusicSessions.select(
            manager.getActiveSessions(null).filter { it.packageName == BridgeProtocol.PKG_FREEMUSIC },
            // Android 11 起才有公开的会话标签，较早系统只能依据实际播放信息选择。
            tag = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) it.tag else null },
            hasMedia = { it.playbackState != null || it.metadata != null }
        )
    }

    private fun hookMediaSessionController(classLoader: ClassLoader) {
        try {
            val c3Cls = XposedHelpers.findClass(BASE_CONTROLLER_CLASS, classLoader)
            val z2Cls = XposedHelpers.findClass(SESSION_CONTROLLER_CLASS, classLoader)
            val z2CbCls = XposedHelpers.findClass(SESSION_CALLBACK_CLASS, classLoader)
            val eventBusCls = XposedHelpers.findClass(EVENT_BUS_CLASS, classLoader)
            val lrcEventCls = XposedHelpers.findClass(LRC_EVENT_CLASS, classLoader)
            val favEventCls = XposedHelpers.findClass(FAVORITE_EVENT_CLASS, classLoader)
            val songEventCls = XposedHelpers.findClass(SONG_INFO_EVENT_CLASS, classLoader)

            // Guarantee capability bitmask always includes lyrics (8) + favorite (64).
            XposedHelpers.findAndHookMethod(
                c3Cls,
                "u",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!isFreeMusicController(z2Cls, param.thisObject)) return
                        val base = param.result as? Int ?: 7
                        param.result = base or BridgeProtocol.CAPABILITY_MASK
                    }
                }
            )

            XposedHelpers.findAndHookMethod(
                z2Cls,
                "e0",
                Long::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!isFreeMusicController(z2Cls, param.thisObject)) return
                        ensureCapabilitiesField(param.thisObject)
                    }
                }
            )

            // Handle Favorite toggle from Origin Island / Lock Screen / Control Center card.
            XposedHelpers.findAndHookMethod(
                c3Cls,
                "L",
                Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!isFreeMusicController(z2Cls, param.thisObject)) return
                        val wantFav = param.args[0] as Boolean
                        val controller = getMediaController(param.thisObject)
                        if (controller != null) {
                            controller.transportControls.sendCustomAction(
                                BridgeProtocol.ACTION_FAVORITE,
                                null
                            )
                            XposedHelpers.setBooleanField(param.thisObject, "t", wantFav)
                            val st = stateFor(param.thisObject)
                            synchronized(st) { st.lastFavorite = wantFav }
                            postEvent(eventBusCls, favEventCls.getDeclaredConstructor().newInstance())
                            XposedBridge.log("$TAG: dispatched favorite toggle -> $wantFav")
                        }
                        param.result = null
                    }
                }
            )

            // Handle explicit whole-LRC pull (`action_request_whole_lrc` -> c3.m()).
            XposedHelpers.findAndHookMethod(
                c3Cls,
                "m",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!isFreeMusicController(z2Cls, param.thisObject)) return
                        val z2 = param.thisObject
                        val extras = getMediaController(z2)?.extras
                        if (extras != null) {
                            applyExtras(
                                z2 = z2,
                                extras = extras,
                                emitEvents = true,
                                fallbackMetadata = getMediaController(z2)?.metadata,
                                eventBusCls = eventBusCls,
                                lrcEventCls = lrcEventCls,
                                favEventCls = favEventCls,
                                songEventCls = songEventCls
                            )
                        }
                        val st = stateFor(z2)
                        val (songId, lrc) = synchronized(st) { st.lastSongId to st.lastLrc }
                        if (songId.isNotEmpty() && lrc.isNotEmpty()) {
                            postEvent(
                                eventBusCls,
                                lrcEventCls.getDeclaredConstructor(String::class.java, String::class.java)
                                    .newInstance(lrc, songId)
                            )
                        }
                        param.result = null
                    }
                }
            )

            // Initial session bind (`z2.b0()`).
            XposedHelpers.findAndHookMethod(
                z2Cls,
                "b0",
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!isFreeMusicController(z2Cls, param.thisObject)) return
                        val controller = getMediaController(param.thisObject)
                        applyExtras(
                            z2 = param.thisObject,
                            extras = controller?.extras,
                            emitEvents = false,
                            fallbackMetadata = controller?.metadata,
                            eventBusCls = eventBusCls,
                            lrcEventCls = lrcEventCls,
                            favEventCls = favEventCls,
                            songEventCls = songEventCls
                        )
                    }

                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!isFreeMusicController(z2Cls, param.thisObject)) return
                        ensureCapabilitiesField(param.thisObject)
                        emitCachedStateDelayed(
                            z2 = param.thisObject,
                            eventBusCls = eventBusCls,
                            lrcEventCls = lrcEventCls,
                            favEventCls = favEventCls
                        )
                    }
                }
            )

            // Track metadata update (`z2.Z(MediaMetadata)`).
            XposedHelpers.findAndHookMethod(
                z2Cls,
                "Z",
                MediaMetadata::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!isFreeMusicController(z2Cls, param.thisObject)) return
                        val controller = getMediaController(param.thisObject)
                        applyExtras(
                            z2 = param.thisObject,
                            extras = controller?.extras,
                            emitEvents = false,
                            fallbackMetadata = param.args[0] as? MediaMetadata,
                            eventBusCls = eventBusCls,
                            lrcEventCls = lrcEventCls,
                            favEventCls = favEventCls,
                            songEventCls = songEventCls
                        )
                    }

                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!isFreeMusicController(z2Cls, param.thisObject)) return
                        ensureCapabilitiesField(param.thisObject)
                        emitCachedStateDelayed(
                            z2 = param.thisObject,
                            eventBusCls = eventBusCls,
                            lrcEventCls = lrcEventCls,
                            favEventCls = favEventCls
                        )
                    }
                }
            )

            // Live bridge updates (`z2$b.onExtrasChanged(Bundle)`).
            XposedHelpers.findAndHookMethod(
                z2CbCls,
                "onExtrasChanged",
                Bundle::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val z2 = runCatching { XposedHelpers.getObjectField(param.thisObject, "a") }
                            .getOrNull() ?: return
                        if (!isFreeMusicController(z2Cls, z2)) return
                        val bundle = param.args[0] as? Bundle ?: return
                        applyExtras(
                            z2 = z2,
                            extras = bundle,
                            emitEvents = true,
                            fallbackMetadata = getMediaController(z2)?.metadata,
                            eventBusCls = eventBusCls,
                            lrcEventCls = lrcEventCls,
                            favEventCls = favEventCls,
                            songEventCls = songEventCls
                        )
                    }
                }
            )

            XposedBridge.log("$TAG: MediaSessionController hooks installed")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: MediaSessionController hooks failed: $t")
        }
    }

    private fun isFreeMusicController(z2Cls: Class<*>, obj: Any?): Boolean {
        if (obj == null || !z2Cls.isInstance(obj)) return false
        val pkg = runCatching { XposedHelpers.getObjectField(obj, "b") as? String }.getOrNull()
        return pkg == BridgeProtocol.PKG_FREEMUSIC
    }

    private fun getMediaController(z2Obj: Any): MediaController? {
        return runCatching { XposedHelpers.getObjectField(z2Obj, "D") as? MediaController }.getOrNull()
    }

    private fun ensureCapabilitiesField(z2Obj: Any) {
        val cur = XposedHelpers.getIntField(z2Obj, "a")
        val updated = cur or BridgeProtocol.CAPABILITY_MASK
        if (updated != cur) {
            XposedHelpers.setIntField(z2Obj, "a", updated)
        }
    }

    private fun stateFor(z2Obj: Any): ControllerState {
        synchronized(controllerStates) {
            return controllerStates.getOrPut(z2Obj) { ControllerState() }
        }
    }

    private fun applyExtras(
        z2: Any,
        extras: Bundle?,
        emitEvents: Boolean,
        fallbackMetadata: MediaMetadata?,
        eventBusCls: Class<*>,
        lrcEventCls: Class<*>,
        favEventCls: Class<*>,
        songEventCls: Class<*>
    ) {
        ensureCapabilitiesField(z2)
        val st = stateFor(z2)

        val hasBridgeData = extras != null && (
            extras.containsKey(BridgeProtocol.KEY_SONG_ID) ||
                extras.containsKey(BridgeProtocol.KEY_FAVORITE) ||
                extras.containsKey(BridgeProtocol.KEY_LRC)
            )

        val metaTitle = extractMetadataTitle(fallbackMetadata)
        val extrasTitle = if (hasBridgeData) extras!!.getString(BridgeProtocol.KEY_TITLE).orEmpty() else ""
        // When onMetadataChanged fires before onExtrasChanged on a track switch, D.extras
        // still carries the previous track's title/songId/lrc; ignore it until extras catches up.
        val isStaleExtrasForNewTrack = !emitEvents &&
            metaTitle.isNotEmpty() &&
            extrasTitle.isNotEmpty() &&
            !extrasTitle.equals(metaTitle, ignoreCase = true)

        val useBridge = hasBridgeData && !isStaleExtrasForNewTrack
        val seq = if (useBridge) extras!!.getLong(BridgeProtocol.KEY_SEQ, 0L) else 0L
        val incomingSongId = if (useBridge) extras!!.getString(BridgeProtocol.KEY_SONG_ID).orEmpty() else ""
        val hasFav = useBridge && extras!!.containsKey(BridgeProtocol.KEY_FAVORITE)
        val incomingFav = if (hasFav) extras!!.getBoolean(BridgeProtocol.KEY_FAVORITE, false) else false
        val incomingLrc = if (useBridge) extras!!.getString(BridgeProtocol.KEY_LRC).orEmpty() else ""

        var songChanged = false
        var favChanged = false
        var lrcChanged = false
        var effectiveSongId: String
        var effectiveLrc: String

        synchronized(st) {
            if (isStaleExtrasForNewTrack) {
                cancelPendingLrc(st)
                st.lastLrc = ""
                st.lastTitle = metaTitle
                val fallbackId = buildFallbackSongId(fallbackMetadata)
                if (fallbackId.isNotEmpty()) {
                    XposedHelpers.setObjectField(z2, "d", fallbackId)
                    XposedHelpers.setObjectField(z2, "i", fallbackId)
                    st.lastSongId = fallbackId
                }
                return
            }
            if (seq > 0L && seq < st.lastSeq) {
                return
            }
            if (seq > st.lastSeq) {
                st.lastSeq = seq
            }
            if (extrasTitle.isNotEmpty()) {
                st.lastTitle = extrasTitle
            } else if (metaTitle.isNotEmpty()) {
                st.lastTitle = metaTitle
            }

            val existingId = runCatching { XposedHelpers.getObjectField(z2, "d") as? String }
                .getOrNull().orEmpty()
            effectiveSongId = when {
                incomingSongId.isNotEmpty() -> incomingSongId
                existingId.isNotEmpty() -> existingId
                else -> buildFallbackSongId(fallbackMetadata)
            }

            if (effectiveSongId.isNotEmpty() && effectiveSongId != existingId) {
                cancelPendingLrc(st)
                XposedHelpers.setObjectField(z2, "d", effectiveSongId)
                XposedHelpers.setObjectField(z2, "i", effectiveSongId)
                st.lastSongId = effectiveSongId
                st.lastLrc = ""
                songChanged = true
            } else if (effectiveSongId.isNotEmpty()) {
                st.lastSongId = effectiveSongId
            }

            if (hasFav) {
                val oldFav = XposedHelpers.getBooleanField(z2, "t")
                XposedHelpers.setBooleanField(z2, "t", incomingFav)
                favChanged = (oldFav != incomingFav) || (st.lastFavorite == null)
                st.lastFavorite = incomingFav
            }

            if (incomingLrc.isNotEmpty() && effectiveSongId.isNotEmpty()) {
                if (incomingLrc != st.lastLrc || songChanged) {
                    st.lastLrc = incomingLrc
                    lrcChanged = true
                }
            }
            effectiveLrc = st.lastLrc
        }

        if (!emitEvents) return

        if (songChanged) {
            postEvent(eventBusCls, songEventCls.getDeclaredConstructor().newInstance())
        }
        if (favChanged) {
            postEvent(eventBusCls, favEventCls.getDeclaredConstructor().newInstance())
        }
        if (lrcChanged && effectiveSongId.isNotEmpty() && effectiveLrc.isNotEmpty()) {
            scheduleLrcEvent(
                st = st,
                eventBusCls = eventBusCls,
                lrcEventCls = lrcEventCls,
                lrc = effectiveLrc,
                songId = effectiveSongId,
                delayMs = if (songChanged) 180L else 0L
            )
        }
    }

    private fun emitCachedStateDelayed(
        z2: Any,
        eventBusCls: Class<*>,
        lrcEventCls: Class<*>,
        favEventCls: Class<*>
    ) {
        val st = stateFor(z2)
        val songId: String
        val lrc: String
        val fav: Boolean?
        synchronized(st) {
            songId = st.lastSongId
            lrc = st.lastLrc
            fav = st.lastFavorite
        }
        if (fav != null) {
            postEvent(eventBusCls, favEventCls.getDeclaredConstructor().newInstance(), delayMs = 120L)
        }
        if (songId.isNotEmpty() && lrc.isNotEmpty()) {
            scheduleLrcEvent(st, eventBusCls, lrcEventCls, lrc, songId, delayMs = 180L)
        }
    }

    private fun extractMetadataTitle(metadata: MediaMetadata?): String {
        if (metadata == null) return ""
        return metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
    }

    private fun cancelPendingLrc(st: ControllerState) {
        st.pendingLrcRunnable?.let { mainHandler.removeCallbacks(it) }
        st.pendingLrcRunnable = null
    }

    private fun scheduleLrcEvent(
        st: ControllerState,
        eventBusCls: Class<*>,
        lrcEventCls: Class<*>,
        lrc: String,
        songId: String,
        delayMs: Long
    ) {
        val lrcEvent = lrcEventCls.getDeclaredConstructor(String::class.java, String::class.java)
            .newInstance(lrc, songId)
        val runnable = Runnable {
            try {
                val bus = XposedHelpers.callStaticMethod(eventBusCls, "c")
                XposedHelpers.callMethod(bus, "m", lrcEvent)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG: EventBus post failed for LrcUpdateEvent: $t")
            }
        }
        synchronized(st) {
            cancelPendingLrc(st)
            st.pendingLrcRunnable = runnable
        }
        if (delayMs > 0L) {
            mainHandler.postDelayed(runnable, delayMs)
        } else {
            mainHandler.post(runnable)
        }
    }

    private fun buildFallbackSongId(metadata: MediaMetadata?): String {
        if (metadata == null) return ""
        val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
            ?: ""
        if (title.isBlank()) return ""
        return "fm_${(title + "|" + artist).hashCode().toUInt()}"
    }

    private fun postEvent(eventBusCls: Class<*>, event: Any, delayMs: Long = 0L) {
        val runnable = Runnable {
            try {
                val bus = XposedHelpers.callStaticMethod(eventBusCls, "c")
                XposedHelpers.callMethod(bus, "m", event)
            } catch (t: Throwable) {
                XposedBridge.log("$TAG: EventBus post failed for ${event.javaClass.simpleName}: $t")
            }
        }
        if (delayMs > 0L) {
            mainHandler.postDelayed(runnable, delayMs)
        } else {
            mainHandler.post(runnable)
        }
    }
}
