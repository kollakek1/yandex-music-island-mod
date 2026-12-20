package io.github.xkkabishou.vtmusic.xposed.hooks

import android.view.View
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.xkkabishou.vtmusic.BuildConfig
import io.github.xkkabishou.vtmusic.island.DualIslandRepair
import io.github.xkkabishou.vtmusic.xposed.FreeMusicEntry

internal object MusicIslandHook {
    private const val TAG = "${FreeMusicEntry.TAG}/双岛"
    private const val CONTAINER = "com.vivo.island.view.DynamicCapsuleContainer"

    fun install(loader: ClassLoader) {
        try {
            val repair = DualIslandRepair(loader)
            val container = loader.loadClass(CONTAINER)
            val display = XposedHelpers.findField(container, "mAtomIslandDisplayController")
            val right = XposedHelpers.findField(container, "mCapContentRight")
            XposedHelpers.findAndHookMethod(
                container, "updateContentView", Boolean::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (param.hasThrowable()) return
                        val host = param.thisObject
                        val controller = checkNotNull(display.get(host)) { "原子岛显示控制器未初始化" }
                        if (repair.repair(controller, right.get(host) as View)) {
                            XposedBridge.log("$TAG 已清除主岛右侧残留波形")
                        }
                    }
                }
            )
            XposedBridge.log("$TAG 已加载 v${BuildConfig.VERSION_NAME}")
        } catch (error: Throwable) {
            XposedBridge.log("$TAG 安装失败 $error")
            XposedBridge.log(error)
        }
    }
}
