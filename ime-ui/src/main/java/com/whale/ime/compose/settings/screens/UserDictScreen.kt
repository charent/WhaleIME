package com.whale.ime.compose.settings.screens

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.whale.ime.compose.settings.SettingsDest
import com.whale.ime.compose.settings.rememberPreferenceValue
import com.whale.ime.compose.settings.string
import com.whale.ime.compose.settings.ui.SettingNavRow
import com.whale.ime.compose.settings.ui.SettingSliderRow
import com.whale.ime.compose.settings.ui.SettingSwitchRow
import com.whale.ime.compose.settings.ui.SettingsDims
import com.whale.ime.compose.settings.ui.SettingsGroup
import com.whale.ime.compose.settings.ui.SettingsScaffold
import com.whale.ime.preference.AppPrefs
import com.whale.ime.preference.USER_DICT_LEARN_DAYS_MAX
import com.whale.ime.preference.USER_DICT_LEARN_DAYS_MIN
import com.whale.ime.preference.USER_DICT_LEARN_HITS_MAX
import com.whale.ime.preference.USER_DICT_LEARN_HITS_MIN
import com.whale.ime.preference.USER_DICT_LEARN_MAX_WORDS_MAX
import com.whale.ime.preference.USER_DICT_LEARN_MAX_WORDS_MIN
import com.whale.ime.preference.USER_DICT_LEARN_MAX_WORDS_STEP
import com.whale.ime.ui.R
import com.whale.ime.userword.UserWordManager

/**
 * 用户词库设置：策略开关 + 「管理用户词库」入口。
 *
 * 词条搜索 / 筛选 / 翻页 / 增删改会随词库变大变得很重，已拆到
 * [UserDictManageScreen]；这里只保留与学习策略相关的偏好，避免翻页时
 * 还要滑过整页开关才能看到词条。
 */
@Composable
fun UserDictScreen(onBack: () -> Unit, onManage: () -> Unit) {
    val inputPrefs = remember { AppPrefs.getInstance().input }
    val enableDict = rememberPreferenceValue(inputPrefs.userDictEnable)
    val autoLearn = rememberPreferenceValue(inputPrefs.userDictAutoLearn)
    val normalLearn = rememberPreferenceValue(inputPrefs.userDictNormalLearn)
    val windowDays = rememberPreferenceValue(inputPrefs.userDictLearnWindowDays)
    val promoteHits = rememberPreferenceValue(inputPrefs.userDictLearnPromoteHits)
    val maxWords = rememberPreferenceValue(inputPrefs.userDictLearnMaxWords)

    var totalWords by remember { mutableIntStateOf(UserWordManager.count()) }
    // 从管理页返回时本页不会重组，回到前台用 resume 事件把数量重新取一遍
    var statusTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) statusTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(statusTick) {
        totalWords = runCatching { UserWordManager.count() }.getOrDefault(0)
    }

    SettingsScaffold(
        title = string(SettingsDest.UserDict.title),
        onBack = onBack,
    ) {
        item {
            SettingsGroup {
                SettingNavRow(
                    title = string(R.string.user_dict_manage),
                    summary = string(R.string.user_dict_manage_summary),
                    value = string(R.string.user_dict_count).format(totalWords),
                    onClick = onManage,
                )
            }
        }

        item {
            SettingsGroup(modifier = Modifier.padding(top = SettingsDims.SectionTitleTop)) {
                SettingSwitchRow(
                    title = string(R.string.user_dict_enable),
                    summary = string(R.string.user_dict_enable_summary),
                    checked = enableDict,
                    onCheckedChange = { inputPrefs.userDictEnable.setValue(it) },
                )
                SettingSwitchRow(
                    title = string(R.string.user_dict_auto_learn),
                    summary = string(R.string.user_dict_auto_learn_summary),
                    checked = autoLearn,
                    onCheckedChange = { inputPrefs.userDictAutoLearn.setValue(it) },
                )
                SettingSwitchRow(
                    title = string(R.string.user_dict_normal_learn),
                    summary = string(R.string.user_dict_normal_learn_summary),
                    checked = normalLearn,
                    enabled = enableDict,
                    onCheckedChange = { inputPrefs.userDictNormalLearn.setValue(it) },
                )
                val tuningEnabled = enableDict && normalLearn
                SettingSliderRow(
                    title = string(R.string.user_dict_learn_window_days),
                    summary = string(R.string.user_dict_learn_window_days_summary),
                    value = windowDays,
                    min = USER_DICT_LEARN_DAYS_MIN,
                    max = USER_DICT_LEARN_DAYS_MAX,
                    step = 1,
                    unit = "天",
                    enabled = tuningEnabled,
                    onValueChange = { inputPrefs.userDictLearnWindowDays.setValue(it) },
                )
                SettingSliderRow(
                    title = string(R.string.user_dict_learn_promote_hits),
                    summary = string(R.string.user_dict_learn_promote_hits_summary),
                    value = promoteHits,
                    min = USER_DICT_LEARN_HITS_MIN,
                    max = USER_DICT_LEARN_HITS_MAX,
                    step = 1,
                    unit = "次",
                    enabled = tuningEnabled,
                    onValueChange = { inputPrefs.userDictLearnPromoteHits.setValue(it) },
                )
                SettingSliderRow(
                    title = string(R.string.user_dict_learn_max_words),
                    summary = string(R.string.user_dict_learn_max_words_summary),
                    value = maxWords,
                    min = USER_DICT_LEARN_MAX_WORDS_MIN,
                    max = USER_DICT_LEARN_MAX_WORDS_MAX,
                    step = USER_DICT_LEARN_MAX_WORDS_STEP,
                    unit = "条",
                    enabled = tuningEnabled,
                    onValueChange = { inputPrefs.userDictLearnMaxWords.setValue(it) },
                )
            }
        }
    }
}
