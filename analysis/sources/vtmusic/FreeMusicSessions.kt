package io.github.xkkabishou.vtmusic.protocol

internal object FreeMusicSessions {
    /** 允许主会话先注册再填充歌曲。其余同包会话只有提供播放信息后才能接管。 */
    fun <T> select(candidates: List<T>, tag: (T) -> String?, hasMedia: (T) -> Boolean): T? =
        candidates.firstOrNull { tag(it) == BridgeProtocol.TAG_MAIN_SESSION }
            ?: candidates.firstOrNull(hasMedia)
}
