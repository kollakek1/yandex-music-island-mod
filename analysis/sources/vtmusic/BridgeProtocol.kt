package io.github.xkkabishou.vtmusic.protocol

/** 简洁版与随身听使用媒体会话传递信息，原子岛沿用随身听提供的实际应用包名。 */
object BridgeProtocol {
    const val MODULE_PKG = "io.github.xkkabishou.vtmusic"
    const val PKG_FREEMUSIC = "com.tencent.freemusic"
    const val PKG_MUSICWIDGETMIX = "com.vivo.musicwidgetmix"
    const val PKG_QQ_MUSIC = "com.tencent.qqmusic"
    const val PKG_ISLAND_PLUGIN = "com.vivo.systemuiplugin"
    const val PROCESS_ISLAND = "$PKG_ISLAND_PLUGIN:island"

    const val TAG_MAIN_SESSION = "QQFreeMusicSession"
    const val ACTION_FAVORITE = "cn.wenyu.bodian.media.favorite"

    /** 随身听的能力位，8 代表歌词，64 代表收藏。 */
    const val BIT_LYRICS = 8
    const val BIT_FAVORITE = 64
    const val CAPABILITY_MASK = BIT_LYRICS or BIT_FAVORITE

    const val KEY_SONG_ID = "ofm.song_id"
    const val KEY_TITLE = "ofm.title"
    const val KEY_FAVORITE = "ofm.favorite"
    const val KEY_LRC = "ofm.lrc"
    const val KEY_SEQ = "ofm.seq"

    /** 限制通过媒体会话传输的歌词长度，控制 Binder 消息大小。 */
    const val MAX_LRC_CHARS = 65_536
}
