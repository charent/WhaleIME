package com.whale.ime.ui.clipboard

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.whale.ime.clipboard.ClipboardExpiry

/**
 * 剪贴板到期的持久调度（[AlarmManager]）。
 *
 * [ClipboardExpiry] 进程内的定时器会被 Cached Apps Freezer 冻住、被系统回收直接丢掉，
 * 只有闹钟能在「键盘已经收起、进程已经不在了」的情况下把进程重新拉起来执行到期清空。
 *
 * 取舍：
 * - 用 [AlarmManager.setAndAllowWhileIdle]（**不**用精确闹钟）：`SCHEDULE_EXACT_ALARM`
 *   在 targetSdk 33+ 默认不授予、应用商店也限制，为一次剪贴板清空不值得。代价是 Doze
 *   期间会被推迟到维护窗口（深睡最长十几分钟一次）；但用户要粘贴时通常亮屏，亮屏不在
 *   Doze，基本准点。
 * - 不监听 `BOOT_COMPLETED`：系统剪贴板是内存里的，重启后本来就是空的，没有内容需要
 *   失效；为此让整个进程在开机时跑一遍 Rime 初始化不划算。闹钟本身重启即失效，
 *   等下一次进程启动（用户打字）时由 [ClipboardExpiry.installDurableScheduler] 重排即可。
 */
object ClipboardExpiryAlarm : ClipboardExpiry.DurableScheduler {

    /** 固定 requestCode + 同一个显式 Intent，后一次排程才会替换前一次而不是叠加 */
    private const val REQUEST_CODE = 0x1C0DE

    private var appContext: Context? = null

    /**
     * 安装（[com.whale.BaseApplication] 在 `Launcher.initData` 之后调用）。
     *
     * 必须在 `AppPrefs` 初始化之后：内部会立刻按当前状态结算并重排一次。
     */
    fun install(context: Context) {
        appContext = context.applicationContext
        ClipboardExpiry.installDurableScheduler(this)
    }

    override fun reschedule(atMillis: Long?) {
        val context = appContext ?: return
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = pendingIntent(context)
        if (atMillis == null) {
            manager.cancel(pending)
            return
        }
        runCatching {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
        }
    }

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, ClipboardExpiryReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}
