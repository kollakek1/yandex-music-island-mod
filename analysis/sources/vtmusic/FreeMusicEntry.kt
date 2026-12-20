package io.github.xkkabishou.vtmusic.xposed

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import io.github.xkkabishou.vtmusic.BuildConfig
import io.github.xkkabishou.vtmusic.protocol.BridgeProtocol
import io.github.xkkabishou.vtmusic.xposed.hooks.FreeMusicSideHook
import io.github.xkkabishou.vtmusic.xposed.hooks.MusicIslandHook
import io.github.xkkabishou.vtmusic.xposed.hooks.MusicWidgetMixHook

class FreeMusicEntry : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        when (lpparam.packageName) {
            BridgeProtocol.MODULE_PKG -> hookSelf(lpparam.classLoader)
            BridgeProtocol.PKG_FREEMUSIC -> FreeMusicSideHook.install(lpparam.classLoader)
            BridgeProtocol.PKG_MUSICWIDGETMIX -> MusicWidgetMixHook.install(lpparam.classLoader)
            BridgeProtocol.PKG_ISLAND_PLUGIN -> if (lpparam.processName == BridgeProtocol.PROCESS_ISLAND) {
                MusicIslandHook.install(lpparam.classLoader)
            }
        }
    }

    private fun hookSelf(classLoader: ClassLoader) {
        try {
            val cls = XposedHelpers.findClass(ModuleStatus::class.java.name, classLoader)
            XposedHelpers.findAndHookMethod(
                cls,
                "isModuleActive",
                XC_MethodReplacement.returnConstant(true)
            )
            XposedHelpers.findAndHookMethod(
                cls,
                "getActiveVersion",
                XC_MethodReplacement.returnConstant(BuildConfig.VERSION_NAME)
            )
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: self-hook failed: $t")
        }
    }

    companion object {
        const val TAG = "VTMUSIC"
    }
}
