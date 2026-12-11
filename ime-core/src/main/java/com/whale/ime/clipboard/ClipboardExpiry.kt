package com.whale.ime.clipboard

import com.whale.ime.boot.Launcher
import com.whale.ime.preference.AppPrefs
import com.whale.ime.preference.CLIPBOARD_EXPIRE_DURATION_MAX
import com.whale.ime.preference.CLIPBOARD_EXPIRE_DURATION_MIN
import com.whale.ime.preference.ManagedPreference
import com.whale.ime.storage.WhaleDatabase
import com.whale.ime.storage.dao.ClipboardDao
import com.whale.ime.util.android.clipboardManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 剪贴板内容自动失效。
 *
 * 到期要做两件事：
 * 1. 清空系统剪贴板——这是「系统长按粘贴也拿不到」的唯一手段（[android.content.ClipboardManager.clearPrimaryClip]）；
 * 2. 「不保留到历史」时把过期记录从库里删掉（置顶行不删，见 [ClipboardDao.deleteExpired]）。
 *    注意这一步**不追溯**：只有「关掉这个开关之后复制的内容」才会被删（[keepHistorySince]），
 *    关开关这个动作本身不会清空已有的历史。
 *
 * 设计要点：
 * - **到期时刻不落库**，由 `clipboard.time + 当前保留时长` 推导。改时长对已有记录立即生效，
 *   数据库也因此不用升版本（`clipboard` 表结构不变，备份包不用动）。
 * - **同一时刻只有一个 [Job]**：每次复制/设置变更都取消旧的、按「最近的边界」重排一个，
 *   不用给每条记录挂定时器。边界有三种——最新记录的到期（清系统剪贴板）、最老可删记录的
 *   到期（删历史，仅在不保留历史时）、收养记录的到期（见下）。
 * - **幂等**：[refresh] 先处理已经过期的内容再排下一次，所以进程重启、设置改动、
 *   甚至系统时间回拨之后随便多调几次都不会错。
 *
 * ## 为什么需要「收养」
 *
 * [ClipboardHelper] 的监听是 binder 注册，**进程不在就收不到复制事件**：键盘收起后进程被
 * 系统回收，用户在别的 App 复制 → 库里没有这条记录 → 之后无论怎么 sweep，`countExpired`
 * 都是 0，这条内容永远不清（重启进程也救不回来，因为查不到它）。
 *
 * 所以 sweep 发现「系统剪贴板里有内容、库里却没有」时，把它记成一条**收养**记录
 * （`AppPrefs.internal.clipboardAdopt*`，不写 `clipboard` 表，避免污染历史面板），
 * 从「第一次观察到它」起算保留时长。语义因此从「复制后 N 分钟」变成「观察到后 N 分钟」，
 * 方向是安全的：只会更晚清、绝不会更早清。
 *
 * ## 进程被杀/冻结怎么办
 *
 * 定时器活在进程内，Cached Apps Freezer 会把它冻住、系统回收会直接丢掉它，所以
 * [scheduleAt] 同时通知一个可选的 [DurableScheduler]（UI 层的 AlarmManager 实现）：
 * 闹钟能把进程重新拉起来，[ClipboardExpiryReceiver] 收到后调 [refresh] 结算并重排。
 * 两者都走 [refresh]，重复触发没有副作用。
 */
object ClipboardExpiry {

    /**
     * 跨进程死亡的持久调度器（`AlarmManager` 实现）。
     *
     * core 不引用任何组件类，具体实现与 receiver 都在 UI 层（`ClipboardExpiryAlarm`）。
     */
    fun interface DurableScheduler {
        /** [atMillis] = 下一次到期时刻（墙钟）；null 表示没有待办，取消闹钟 */
        fun reschedule(atMillis: Long?)
    }

    /** 清空没生效时的重试间隔与上限（10 分钟内每 30 秒一次，之后交回正常边界） */
    private const val RETRY_DELAY_MS = 30_000L
    private const val MAX_RETRY = 20

    /** [touch] 的节流窗口：键盘每弹一次都会调，不能每次都查库 */
    private const val TOUCH_INTERVAL_MS = 1_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 下一个到期边界；同一时刻只保留一个 */
    private var job: Job? = null

    /** 持久调度器（[installDurableScheduler] 注入），未安装时只靠进程内定时器 */
    private var durable: DurableScheduler? = null

    /** 上一次 [touch] 的时刻，用于节流 */
    @Volatile
    private var lastTouchAt = 0L

    /** 本次 [refresh] 里已经重试过几次（外部触发会清零） */
    private var retryAttempts = 0

    /**
     * 已经清过、但系统剪贴板里还是它（ROM 忽略了 clearPrimaryClip）。
     *
     * 存在时优先重试，且**不看数据库**——上一次 sweep 可能已经把记录删了，
     * 靠库判断会把它当成「新内容」重新收养，白等一个保留周期。
     */
    private var pendingClear: String? = null

    /**
     * 正在清空系统剪贴板。
     *
     * 清空本身会回调 [ClipboardHelper.onPrimaryClipChanged]，置位期间把它当成系统事件忽略；
     * 清空后 `primaryClip` 为 null，即使回调晚到也不会被记成一条空记录。
     */
    @Volatile
    var isClearing: Boolean = false
        private set

    /**
     * 「不保留到历史」只在开关被关闭之后复制的内容上生效。
     *
     * 关开关这个动作本身不能清空历史，所以把关闭时刻记下来当作分界点：
     * 更早的记录就算过期也永不追溯删除（系统剪贴板照样会被清空）。
     */
    fun keepHistorySince(): Long = runCatching {
        AppPrefs.getInstance().internal.clipboardExpireKeepSince.getValue()
    }.getOrDefault(0L)

    /** 记录开关翻转：关掉「保留到历史」的那一刻打上分界点 */
    private val keepHistoryListener = ManagedPreference.OnChangeListener<Boolean> { _, value ->
        if (!value) {
            runCatching {
                AppPrefs.getInstance().internal.clipboardExpireKeepSince
                    .setValue(System.currentTimeMillis())
            }
        }
        refresh()
    }

    /** 进程启动时调用一次：注册开关监听 + 补做到期动作 + 排下一次 */
    fun init() {
        AppPrefs.getInstance().clipboard.clipboardExpireKeepHistory
            .registerOnChangeListener(keepHistoryListener)
        refresh()
    }

    /**
     * 安装持久调度器并立刻按当前状态重排。
     *
     * 必须在 [Launcher] 初始化之后调用（内部要读偏好）；重复调用会替换实现。
     */
    fun installDurableScheduler(scheduler: DurableScheduler) {
        durable = scheduler
        refresh()
    }

    /** 功能是否生效：必须同时满足「记录剪贴板历史」与「内容自动失效」 */
    fun isEnabled(): Boolean = runCatching {
        val clipboard = AppPrefs.getInstance().clipboard
        clipboard.clipboardListening.getValue() && clipboard.clipboardExpireEnable.getValue()
    }.getOrDefault(false)

    /** 保留时长（毫秒）；功能关闭时为 0 */
    fun durationMs(): Long {
        if (!isEnabled()) return 0L
        val seconds = runCatching {
            AppPrefs.getInstance().clipboard.clipboardExpireDuration.getValue()
        }.getOrDefault(CLIPBOARD_EXPIRE_DURATION_MIN)
        return seconds.coerceIn(CLIPBOARD_EXPIRE_DURATION_MIN, CLIPBOARD_EXPIRE_DURATION_MAX) * 1000L
    }

    private fun keepsHistory(): Boolean = runCatching {
        AppPrefs.getInstance().clipboard.clipboardExpireKeepHistory.getValue()
    }.getOrDefault(true)

    /**
     * 有机会就结算一次。
     *
     * 用于高频时机（键盘弹出/收起、剪贴板面板打开、从设置页返回）：这些时刻进程一定活着，
     * 顺手把「后台期间该清没清」的补上。1 秒内重复调用直接忽略——内部要查库，
     * 不能每次弹键盘都扫一遍。
     */
    fun touch() {
        val now = System.currentTimeMillis()
        if (now - lastTouchAt < TOUCH_INTERVAL_MS) return
        lastTouchAt = now
        refresh()
    }

    /**
     * 处理已过期内容 + 重排下一个边界。
     *
     * 调用点：复制成功（[ClipboardHelper]）、设置变更（`SettingsEffects`）、进程启动（[Launcher]）、
     * 键盘/面板/设置页的 [touch]、持久闹钟（`ClipboardExpiryReceiver`）。
     */
    fun refresh() = refreshInternal(resetRetry = true)

    /**
     * 持久闹钟到点。
     *
     * 与 [refresh] 的唯一区别是**不重置重试计数**：万一某个 ROM 永远忽略
     * `clearPrimaryClip`，闹钟每次到点都把计数清零就会变成 30 秒一次的无限唤醒。
     * 计数用完后不再重试，等下一次用户交互（[touch] / [refresh]）重新开始。
     */
    fun refreshFromAlarm() = refreshInternal(resetRetry = false)

    @Synchronized
    private fun refreshInternal(resetRetry: Boolean) {
        // 先取消：本次会重新算边界，旧的可能已经不成立了
        job?.cancel()
        job = null
        if (resetRetry) retryAttempts = 0
        if (!isEnabled()) {
            pendingClear = null
            scheduleAt(null)
            return
        }
        val dao = runCatching { WhaleDatabase.instance.clipboardDao() }.getOrNull()
        if (dao == null) {
            scheduleAt(null)
            return
        }
        val now = System.currentTimeMillis()
        val result = runCatching { sweep(dao, now) }.getOrDefault(SweepResult.Done)
        // 清空没生效：别把边界丢掉（以前是「错过一次就再也不排」），退避重试几次
        if (result == SweepResult.Retry && retryAttempts < MAX_RETRY) {
            retryAttempts++
            scheduleAt(now + RETRY_DELAY_MS)
            return
        }
        scheduleNext(dao, now)
    }

    /**
     * 单条被用户删除：系统剪贴板里正放着它的话，一起清掉。
     *
     * 删库不会让系统剪贴板里的内容消失（那是系统的事），不主动清的话，
     * 别的 App 长按还能粘贴到刚被删掉的那条。只在功能生效时接管，关闭时保持原有行为。
     */
    fun onContentRemoved(content: String) {
        if (!isEnabled()) return
        if (currentClipboardText() == content) clearSystemClipboard()
        // 被删的是不是最新那条都重排一次：到期边界取决于剩下的记录
        refresh()
    }

    /**
     * 整表即将被清空：系统剪贴板里要是正放着我们记录过的内容，一起清掉。
     *
     * **必须在删库之前调用**——删完就查不到「这条是不是我们记录的」了。
     */
    fun clearSystemClipboardIfRecorded() {
        if (!isEnabled()) return
        val current = currentClipboardText() ?: return
        val recorded = runCatching {
            WhaleDatabase.instance.clipboardDao().countByContent(current)
        }.getOrDefault(0)
        if (recorded > 0) clearSystemClipboard()
    }

    private enum class SweepResult {
        /** 该做的都做了 */
        Done,

        /** 清空动作没生效（ROM 忽略 / 读不到剪贴板），需要退避重试 */
        Retry,
    }

    /**
     * 到点动作：清系统剪贴板 + 按设置删历史。只做已经过期的，未来的一律不动。
     *
     * 判定逻辑在 [ClipboardExpiryPolicy]（纯函数，可单测），这里只负责执行与落库。
     */
    private fun sweep(dao: ClipboardDao, now: Long): SweepResult {
        val duration = durationMs()
        if (duration <= 0L) return SweepResult.Done
        val expireBefore = now - duration
        val current = currentClipboardText()

        // 上一次清空没生效：内容没变就再试，变了/空了就不再纠缠
        pendingClear?.let { pending ->
            if (current != null && current == pending) {
                if (!clearAndVerify(pending)) return SweepResult.Retry
                pendingClear = null
                resetAdoption()
                // 系统剪贴板这条已经清掉，剩下的只是历史（不保留历史时删掉过期行）
                if (!keepsHistory()) {
                    runCatching { dao.deleteExpired(expireBefore, keepHistorySince()) }
                }
                return SweepResult.Done
            }
            pendingClear = null
        }

        val recorded = current != null && dao.countByContent(current) > 0
        val recordedExpired = current != null && recorded && dao.countExpired(current, expireBefore) > 0
        val action = ClipboardExpiryPolicy.action(
            current = current,
            recorded = recorded,
            recordedExpired = recordedExpired,
            adopted = adoptionContent(),
            adoptedAt = adoptionTime(),
            now = now,
            durationMs = duration,
        )
        when (action) {
            ClipboardExpiryPolicy.Action.CLEAR -> {
                // 判定为 CLEAR 时 current 一定非空
                val expired = current ?: return SweepResult.Done
                if (!clearAndVerify(expired)) {
                    // 清不掉：记住这条内容，30 秒后重试（数据库可能已经删了记录，不能靠它）
                    pendingClear = expired
                    return SweepResult.Retry
                }
                resetAdoption()
            }

            ClipboardExpiryPolicy.Action.ADOPT -> {
                if (current != null) setAdoption(current, now)
            }

            ClipboardExpiryPolicy.Action.RESET_ADOPTION -> resetAdoption()

            ClipboardExpiryPolicy.Action.NOTHING -> Unit
        }
        if (!keepsHistory()) {
            runCatching { dao.deleteExpired(expireBefore, keepHistorySince()) }
        }
        return SweepResult.Done
    }

    /**
     * 排下一个边界，只取**未来**的时刻。
     *
     * 已经过去的边界一定已经被 [sweep] 处理过（`refresh` 里先 sweep 再排），
     * 所以这里过滤掉过去时刻，既不会空转，也不会漏掉「还剩一点时间」的记录。
     * 没有任何未来边界时（功能关掉 / 只剩置顶的过期行）就不挂定时器，等到下次 [refresh]。
     */
    private fun scheduleNext(dao: ClipboardDao, now: Long) {
        val duration = durationMs()
        if (duration <= 0L) {
            scheduleAt(null)
            return
        }
        val boundaries = buildList {
            dao.newestTime()?.let { add(it + duration) }
            if (!keepsHistory()) dao.oldestDeletableTime(keepHistorySince())?.let { add(it + duration) }
            // 收养的内容不落库，边界只能从收养时刻推
            adoptionTime().takeIf { it > 0L }?.let { add(it + duration) }
        }
        scheduleAt(boundaries.filter { it > now }.minOrNull())
    }

    /**
     * 同时排「进程内定时器」和「持久闹钟」。
     *
     * 两者职责不同：定时器是快路径（进程活着时准点），闹钟是兜底（进程被冻结/回收后
     * 还能把进程拉起来）。重复调用只会替换，不会叠加。
     */
    private fun scheduleAt(atMillis: Long?) {
        durable?.reschedule(atMillis)
        if (atMillis == null) return
        job = scope.launch {
            delay((atMillis - System.currentTimeMillis()).coerceAtLeast(0L))
            // 到点：清过期 + 重排下一次（refresh 会取消当前 Job，之后没有挂起点，安全）
            refreshInternal(resetRetry = false)
        }
    }

    /** 系统剪贴板正文；与落库时同样按 [ClipboardHelper.MAX_CONTENT_LENGTH] 截断后再比对 */
    private fun currentClipboardText(): String? = runCatching {
        Launcher.instance.context.clipboardManager.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.text
            ?.toString()
            ?.takeIf { it.isNotBlank() }
            ?.takeContent(ClipboardHelper.MAX_CONTENT_LENGTH)
    }.getOrNull()

    /**
     * 清空并复核。
     *
     * `clearPrimaryClip` 在部分 ROM 上会被静默忽略，所以清完再读一次：
     * 内容变了（别的 App 刚好复制了新东西）或变空都算清掉。
     */
    private fun clearAndVerify(expected: String): Boolean {
        clearSystemClipboard()
        return currentClipboardText() != expected
    }

    private fun clearSystemClipboard() {
        isClearing = true
        try {
            runCatching { Launcher.instance.context.clipboardManager.clearPrimaryClip() }
        } finally {
            isClearing = false
        }
    }

    // ------------------------------------------------------------------
    // 收养记录（internal 偏好，不落 clipboard 表，不污染历史面板）
    // ------------------------------------------------------------------

    private fun adoptionContent(): String? = runCatching {
        AppPrefs.getInstance().internal.clipboardAdoptContent.getValue()
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun adoptionTime(): Long = runCatching {
        AppPrefs.getInstance().internal.clipboardAdoptTime.getValue()
    }.getOrDefault(0L)

    private fun setAdoption(content: String, at: Long) {
        runCatching {
            val internal = AppPrefs.getInstance().internal
            internal.clipboardAdoptContent.setValue(content)
            internal.clipboardAdoptTime.setValue(at)
        }
    }

    private fun resetAdoption() {
        runCatching {
            val internal = AppPrefs.getInstance().internal
            if (internal.clipboardAdoptContent.getValue().isNotEmpty()) {
                internal.clipboardAdoptContent.setValue("")
            }
            if (internal.clipboardAdoptTime.getValue() != 0L) {
                internal.clipboardAdoptTime.setValue(0L)
            }
        }
    }
}
