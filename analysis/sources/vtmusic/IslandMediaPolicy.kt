package io.github.xkkabishou.vtmusic.island

import io.github.xkkabishou.vtmusic.protocol.BridgeProtocol

/** 随身听共用一份岛通知，只有当前简洁版音源能更新它，撤销通知不改内容。 */
internal object IslandMediaPolicy {
    private const val POST = 0
    private const val UPDATE = 1

    fun shouldReadCover(source: String?, activeSource: String?, hasArt: Boolean): Boolean =
        source == BridgeProtocol.PKG_FREEMUSIC && source == activeSource && hasArt

    fun waveState(source: String?, operation: Int, playing: Boolean): Int? {
        if (source != BridgeProtocol.PKG_FREEMUSIC || (operation != POST && operation != UPDATE)) return null
        return if (playing) 1 else 0
    }
}
