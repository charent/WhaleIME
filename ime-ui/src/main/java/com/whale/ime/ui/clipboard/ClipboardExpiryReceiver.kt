package com.whale.ime.ui.clipboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.whale.ime.clipboard.ClipboardExpiry

/**
 * 剪贴板到期闹钟的落点，也接一次应用更新后的重排。
 *
 * 收到时进程可能是刚被闹钟拉起来的：`Application.onCreate` 已经跑过
 * `Launcher.initData`（补做了一次到期动作），这里再结算一次并按当前状态重排——
 * 结算本身幂等，重复调用没有副作用。走 [ClipboardExpiry.refreshFromAlarm] 是为了
 * 不重置重试计数，避免「永远清不掉」时变成无限唤醒。
 *
 * `MY_PACKAGE_REPLACED`：应用更新会杀掉进程并清掉它排的闹钟，而系统剪贴板里的内容还在，
 * 靠这一次拉起把闹钟重新排上（否则要等用户下次打字才恢复）。
 */
class ClipboardExpiryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        runCatching { ClipboardExpiry.refreshFromAlarm() }
    }
}
