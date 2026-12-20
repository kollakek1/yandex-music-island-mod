package io.github.xkkabishou.vtmusic.xposed.hooks

import android.content.Context
import android.media.MediaMetadata
import android.os.Bundle
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.xkkabishou.vtmusic.island.IslandMediaPolicy
import io.github.xkkabishou.vtmusic.protocol.BridgeProtocol
import io.github.xkkabishou.vtmusic.xposed.FreeMusicEntry

/** 在随身听收起卡片、释放播放控制器后，仍然让原子岛收到当前歌曲的图和播放状态。 */
internal object IslandMediaHook {
    private const val TAG = "${FreeMusicEntry.TAG}/岛内容"
    private const val WAVE = "island.superx.rightInfo.waveState"

    fun install(loader: ClassLoader, metadata: (Context) -> MediaMetadata?) {
        try {
            val base = loader.loadClass("x7.a")
            val manager = loader.loadClass("x7.t")
            val app = XposedHelpers.findField(base, "k")
            val context = XposedHelpers.findField(base, "g")
            val playing = XposedHelpers.findField(base, "h")
            val right = XposedHelpers.findField(base, "e")
            val loadCover = loader.loadClass("com.vivo.musicwidgetmix.utils.s").getMethod(
                "K", Context::class.java, String::class.java, MediaMetadata::class.java, Boolean::class.javaPrimitiveType
            )

            XposedHelpers.findAndHookMethod(
                base, "y", String::class.java, String::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (param.hasThrowable() || param.args[1] != BridgeProtocol.PKG_FREEMUSIC) return
                        val ctx = context.get(param.thisObject) as Context
                        val song = metadata(ctx) ?: return
                        val hasArt = song.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) != null
                        val shouldRead = IslandMediaPolicy.shouldReadCover(
                            source = param.args[1] as String,
                            activeSource = app.get(param.thisObject) as String?,
                            hasArt = hasArt
                        )
                        if (!shouldRead) return

                        // 系统按歌曲读取缓存，未命中时从会话制图，并发送原生图片更新事件。
                        loadCover.invoke(null, ctx, BridgeProtocol.PKG_FREEMUSIC, song, true)
                    }
                }
            )
            XposedHelpers.findAndHookMethod(
                manager, "o", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        // 音源切换会更新播放标记，但不会经过常规播放回调，可能仍沿用暂停波形。
                        val owner = param.thisObject
                        val state = IslandMediaPolicy.waveState(
                            app.get(owner) as String?, param.args[0] as Int, playing.getBoolean(owner)
                        ) ?: return
                        val info = right.get(owner) as Bundle? ?: Bundle().also { right.set(owner, it) }
                        if (info.getInt(WAVE, -1) != state) info.putInt(WAVE, state)
                    }
                }
            )
            XposedBridge.log("$TAG 已加载封面与波形同步")
        } catch (error: Throwable) {
            XposedBridge.log("$TAG 安装失败 $error")
            XposedBridge.log(error)
        }
    }
}
