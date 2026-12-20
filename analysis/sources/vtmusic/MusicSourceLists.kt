package io.github.xkkabishou.vtmusic.protocol

/** 简洁版通过标准媒体会话供随身听控制，显示资格与厂商专用接入资格相互独立。 */
internal object MusicSourceLists {
    // x7.v0.b 是合作播放器表。把简洁版加入该表会触发专用接口检查，导致控制器为空。
    val displayMethods = mapOf(
        "x7.v0" to listOf("d", "e"),
        "com.vivo.musicwidgetmix.utils.MusicListUtils" to listOf("s")
    )

    /** 系统会缓存并复用原列表，只向本次显示查询返回添加了简洁版的副本。 */
    fun withFreeMusic(packages: List<*>): List<*> {
        if (BridgeProtocol.PKG_FREEMUSIC in packages) return packages
        val qqIndex = packages.indexOf(BridgeProtocol.PKG_QQ_MUSIC)
        val position = if (qqIndex >= 0) qqIndex + 1 else packages.size
        return ArrayList<Any?>(packages).apply { add(position, BridgeProtocol.PKG_FREEMUSIC) }
    }
}
