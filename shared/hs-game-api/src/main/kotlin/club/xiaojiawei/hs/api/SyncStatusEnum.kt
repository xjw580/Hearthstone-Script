package club.xiaojiawei.hs.api


/**
 * 观测同步状态，不表示已知隐藏游戏信息。
 * @author 肖嘉威
 * @date 2026/10/24
 */
enum class SyncStatusEnum {

    /**
 * 初始同步或状态重建仍在进行。
 */
    RECOVERING,
    /**
 * 核心已到达同步边界。
 */
    SYNCHRONIZED,
    /**
 * 输入缺失或不一致，须恢复后才能继续动作。
 */
    DESYNCHRONIZED,
    /**
 * 已观测到对局结束。
 */
    ENDED

}
