package com.whale.ime.clipboard

/**
 * 「系统剪贴板当前内容该怎么办」的纯判定，不含 IO、不含时间读取。
 *
 * 抽出来是为了能被普通 JUnit 覆盖（[ClipboardExpiry] 本身要 Room + 系统剪贴板，
 * 只能上真机验证）。所有输入都是调用方现取的快照：
 *
 * @param current 系统剪贴板正文（按 `ClipboardHelper.MAX_CONTENT_LENGTH` 截断后）；null = 空/读不到
 * @param recorded 这条内容在 `clipboard` 表里有记录（说明复制时我们进程活着）
 * @param recordedExpired 这条记录已经超过保留时长
 * @param adopted 「收养」记录里的内容；空串表示没有收养
 * @param adoptedAt 收养时刻（墙钟毫秒）
 * @param now 当前墙钟毫秒
 * @param durationMs 保留时长
 */
internal object ClipboardExpiryPolicy {

    /** 对系统剪贴板要执行的动作 */
    enum class Action {
        /** 什么都不做：还没到期，或者已经清干净了 */
        NOTHING,

        /** 清空系统剪贴板（内容已到期） */
        CLEAR,

        /** 收养：记住「现在第一次看到这条内容」，从此刻起算保留时长 */
        ADOPT,

        /** 丢掉收养记录：当前内容已被我们记录、或剪贴板已经空了 */
        RESET_ADOPTION,
    }

    fun action(
        current: String?,
        recorded: Boolean,
        recordedExpired: Boolean,
        adopted: String?,
        adoptedAt: Long,
        now: Long,
        durationMs: Long,
    ): Action {
        // 剪贴板空了：没有内容需要失效，收养记录也失去意义
        if (current == null) return Action.RESET_ADOPTION
        // 我们记录过且已过期：清系统剪贴板（置顶行不参与删历史，但系统剪贴板照样清）
        if (recordedExpired) return Action.CLEAR
        // 记录过但还没到期：它是「真·复制」来的，收养记录不该继续存在
        if (recorded) return Action.RESET_ADOPTION
        // 没记录过：只可能是「复制时我们进程不在」的内容，从第一次观察到它起算
        if (adopted == current) {
            // 时刻丢了（只写进去一半的偏好）：重新打一次点，绝不按 0 直接清
            if (adoptedAt <= 0L) return Action.ADOPT
            return if (now - adoptedAt >= durationMs) Action.CLEAR else Action.NOTHING
        }
        return Action.ADOPT
    }
}
