package com.whale.ime.storage.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import kotlinx.serialization.Serializable

/**
 * 普通上屏字词的待学习缓存（晋升前的暂存区）。
 *
 * 与最终用户词库 [UserWord] 分开存储：
 * - 普通上屏非常频繁，不能每个字词直接进 `user_word`；
 * - 同一候选词按 `word` 聚合并累计滚动窗口 [recentHits] 中的命中次数，
 *   达到用户设置的阈值后才晋升到 `user_word`；
 * - 超过窗口未再命中的条目由后台清理丢弃。
 *
 * 主键只用 `word`（不使用 `word + code`）：同一个词通过全拼/九键/双拼输入的编码不同，
 * 按词聚合才能正确累计使用次数；`code` 保存最近一次观测到的编码，晋升时写入用户词库。
 * [Serializable] 供备份（`UserDataBackup`）以 jsonl 形式导出/恢复，与 Room 注解互不影响。
 */
@Serializable
@Entity(
    tableName = "staged_word",
    primaryKeys = ["word"],
    indices = [Index("lastSeenAt"), Index("hits")]
)
data class StagedWord(
    @ColumnInfo(name = "word")
    var word: String,
    @ColumnInfo(name = "code")
    var code: String,
    @ColumnInfo(name = "schema")
    var schema: String = "",
    /** 当前窗口内的有效命中次数（与 recentHits 中的时间戳数量一致） */
    @ColumnInfo(name = "hits")
    var hits: Int = 1,
    /** 最近若干次命中时间戳（毫秒），逗号分隔，最多保存上限个 */
    @ColumnInfo(name = "recentHits")
    var recentHits: String = "",
    @ColumnInfo(name = "createdAt")
    var createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "lastSeenAt")
    var lastSeenAt: Long = System.currentTimeMillis(),
)
