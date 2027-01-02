package com.whale.ime.engine

/**
 * 当前输入框是否处于「隐私输入」（密码框 / 宿主声明不参与个性化学习）。
 *
 * 由 `ImeService` 的输入会话生命周期在 `onStartInput` / `onStartInputView` /
 * `onFinishInput` 同步；两条学习通路（app 侧用户词库 [com.whale.ime.userword.UserWordManager]
 * 与 librime 的 `private_mode` option）都以它为唯一判据。
 */
object PrivateInput {

    @Volatile
    var active: Boolean = false
        private set

    fun setActive(value: Boolean) {
        active = value
    }
}
