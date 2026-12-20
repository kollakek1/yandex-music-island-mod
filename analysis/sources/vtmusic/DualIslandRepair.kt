package io.github.xkkabishou.vtmusic.island

import android.view.View

/**
 * 只读取当前容器和系统当次选出的主副岛。预先解析插件接口，避免每次刷新重新查找。
 * 不持有视图或通知，切换歌曲、退出应用和展开卡片时均由系统管理生命周期。
 */
internal class DualIslandRepair(loader: ClassLoader) {
    private val controller = loader.loadClass("com.vivo.island.data.AtomIslandDisplayController")
    private val mainIsland = controller.getMethod("getMainIsland")
    private val sideIsland = controller.getMethod("getSideIsland")
    private val cardIsland = controller.getMethod("getCardIsland")
    private val bean = loader.loadClass("com.vivo.island.data.AtomIslandsBean")
    private val business = bean.getMethod("getBusinessKey")
    private val source = bean.getMethod("getSourcePackageName")
    private val landing = bean.getMethod("getLandingInfoPackageName")
    private val rightTemplate = bean.getMethod("getRightTemplate")
    private val bindRight = bean.getMethod(
        "generateRightIslandView",
        loader.loadClass("com.vivo.island.view.CapsuleContentView"),
        Boolean::class.javaPrimitiveType
    )
    private val rightId = loader.loadClass("com.vivo.island.R\$id")
        .getField("main_island_layout_right").getInt(null)
    private val waveField = loader.loadClass("com.vivo.island.template.AtomMainIslandRightTemplate")
        .getDeclaredField("mMusicAnimView").apply { isAccessible = true }

    fun repair(display: Any, right: View): Boolean {
        val side = sideIsland.invoke(display) ?: return false
        if (cardIsland.invoke(display) != null) return false
        val main = mainIsland.invoke(display) ?: return false
        val template = right.findViewById<View>(rightId) ?: return false

        // 动画中断后缓存的模板编号可能已经是车次，实际波形仍作为普通或过渡子视图挂着。
        val wave = waveField.get(template) as View
        if (wave.parent !== template) return false
        val stale = DualIslandPolicy.isStaleWave(
            mainBusiness = business.invoke(main) as String?,
            mainRightTemplate = rightTemplate.invoke(main) as Int,
            sideBusiness = business.invoke(side) as String?,
            sideSource = source.invoke(side) as String?,
            sideLanding = landing.invoke(side) as String?
        )
        if (!stale) return false

        // 与系统配置变化时使用相同的强制创建参数，仅重建右侧，沿用系统的点击分发。
        bindRight.invoke(main, right, true)
        return true
    }
}
