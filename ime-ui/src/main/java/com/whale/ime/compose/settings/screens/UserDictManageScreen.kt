package com.whale.ime.compose.settings.screens

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.whale.ime.compose.settings.SettingsDest
import com.whale.ime.compose.settings.rememberPreferenceValue
import com.whale.ime.compose.settings.string
import com.whale.ime.compose.settings.ui.SettingsChip
import com.whale.ime.compose.settings.ui.SettingsDims
import com.whale.ime.compose.settings.ui.SettingsScaffold
import com.whale.ime.preference.AppPrefs
import com.whale.ime.storage.entity.StagedWord
import com.whale.ime.storage.entity.UserWord
import com.whale.ime.ui.R
import com.whale.ime.userword.NormalWordLearningManager
import com.whale.ime.userword.UserWordCodec
import com.whale.ime.userword.UserWordManager
import com.whale.ime.vendor.pinyin4j.PinyinHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 管理用户词库：搜索 / 来源筛选 / 分页列表 / 增删改 / 清空。
 *
 * 与设置页拆开：搜索框与筛选固定在列表上方（`pinnedHeader`），列表里只有词条，
 * 翻页时 `scrollToItem(0)` 落在本页第一条词上，不会再跳回设置页顶部。
 * 分页由底部常驻操作条控制（上万条时比无限下滑更容易跳转），点中间页码可直接跳页。
 *
 * 数据写操作一律走 [UserWordManager] / [NormalWordLearningManager]，
 * 修改完立即对输入生效。
 */
@Composable
fun UserDictManageScreen(onBack: () -> Unit, onBackup: () -> Unit) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val inputPrefs = remember { AppPrefs.getInstance().input }
    val promoteHits = rememberPreferenceValue(inputPrefs.userDictLearnPromoteHits)

    var keyword by remember { mutableStateOf("") }
    var source by remember { mutableIntStateOf(FILTER_ALL) }
    var items by remember { mutableStateOf<List<UserWord>>(emptyList()) }
    var stagedItems by remember { mutableStateOf<List<StagedWord>>(emptyList()) }
    var total by remember { mutableIntStateOf(0) }
    var pageIndex by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var generation by remember { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<UserWord?>(null) }
    var editingStaged by remember { mutableStateOf<StagedWord?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var showStagedDialog by remember { mutableStateOf(false) }
    var pendingClear by remember { mutableStateOf<Int?>(null) }
    var pendingDelete by remember { mutableStateOf<UserWord?>(null) }
    var showJumpDialog by remember { mutableStateOf(false) }

    val pageCount = ((total + PAGE_SIZE - 1) / PAGE_SIZE).coerceAtLeast(1)

    /**
     * 载入第 [target] 页。总数一起取回来，用于算页数并在删到空页时把页码收回来。
     * 每次载入递增 [generation]，先发起后返回的旧请求会被丢弃。
     * [scrollToTop] 只在翻页/换筛选时为 true；编辑保存后原地刷新不改变滚动位置。
     */
    fun load(target: Int, scrollToTop: Boolean) {
        generation++
        val gen = generation
        loading = true
        val currentSource = source
        val currentKeyword = keyword
        scope.launch {
            val count = withContext(Dispatchers.IO) {
                if (currentSource == FILTER_STAGED) {
                    NormalWordLearningManager.stageCount(currentKeyword)
                } else {
                    UserWordManager.count(currentKeyword, currentSource)
                }
            }
            val lastPage = if (count <= 0) 0 else (count - 1) / PAGE_SIZE
            val safePage = target.coerceIn(0, lastPage)
            val offset = safePage * PAGE_SIZE
            val page = withContext(Dispatchers.IO) {
                if (currentSource == FILTER_STAGED) emptyList()
                else UserWordManager.page(currentKeyword, currentSource, PAGE_SIZE, offset)
            }
            val stagedPage = withContext(Dispatchers.IO) {
                if (currentSource == FILTER_STAGED) {
                    NormalWordLearningManager.stagePage(currentKeyword, PAGE_SIZE, offset)
                } else {
                    emptyList()
                }
            }
            if (gen != generation) return@launch
            val pageChanged = safePage != pageIndex
            total = count
            pageIndex = safePage
            items = page
            stagedItems = stagedPage
            loading = false
            // 列表里只有词条，回到 0 就是本页第一条，不会再跳到设置页开头
            if (scrollToTop || pageChanged) listState.scrollToItem(0)
        }
    }

    // 搜索/筛选变化：回到第一页重新取数。
    // 输入框防抖，避免每敲一个字都查库；点筛选标签则立即查询（不再先等 250ms）。
    // 两者都在查询开始前就进入 loading 态，避免防抖期间把当前筛选的空结果误显示成
    // 「还没有自定义的词 / 没有匹配的词条 / 待学习缓存为空」。
    var lastSource by remember { mutableIntStateOf(source) }
    LaunchedEffect(keyword, source) {
        val sourceChanged = source != lastSource
        lastSource = source
        generation++
        loading = true
        if (sourceChanged) {
            items = emptyList()
            stagedItems = emptyList()
        }
        if (!sourceChanged) delay(SEARCH_DEBOUNCE_MS)
        load(0, scrollToTop = true)
    }

    SettingsScaffold(
        title = string(SettingsDest.UserDictManage.title),
        onBack = onBack,
        listState = listState,
        actions = {
            TextButton(onClick = {
                editing = null
                showEditor = true
            }) { Text(string(R.string.user_dict_add)) }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_menu_more_horiz),
                        contentDescription = string(R.string.user_dict_more_actions),
                    )
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(string(R.string.user_dict_import_export)) },
                        onClick = {
                            menuOpen = false
                            onBackup()
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text(string(R.string.user_dict_clear_learned)) },
                        onClick = {
                            menuOpen = false
                            pendingClear = CLEAR_LEARNED
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(string(R.string.user_dict_clear_staged)) },
                        onClick = {
                            menuOpen = false
                            pendingClear = CLEAR_STAGED
                        },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = string(R.string.user_dict_clear_all),
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            menuOpen = false
                            pendingClear = CLEAR_ALL
                        },
                    )
                }
            }
        },
        pinnedHeader = {
            DictSearchHeader(
                keyword = keyword,
                onKeywordChange = { raw ->
                    val next = raw.trim()
                    // trim 后没变化时不改 key，否则 LaunchedEffect 不重启、loading 会卡住
                    if (next != keyword) {
                        keyword = next
                        // 同帧进入加载态，避免下一帧用空列表短暂渲染出「没有匹配」
                        generation++
                        loading = true
                    }
                },
                source = source,
                onSourceChange = { value ->
                    if (source != value) {
                        source = value
                        // 先清掉上一个来源的列表并立即进入加载态，避免展示错位或空态文字
                        generation++
                        loading = true
                        items = emptyList()
                        stagedItems = emptyList()
                    }
                },
                loading = loading,
            )
        },
        bottomBar = {
            UserDictPager(
                pageIndex = pageIndex,
                pageCount = pageCount,
                total = total,
                enabled = !loading,
                onPrev = { load(pageIndex - 1, scrollToTop = true) },
                onNext = { load(pageIndex + 1, scrollToTop = true) },
                onJump = { showJumpDialog = true },
            )
        },
    ) {
        val isEmptyList = if (source == FILTER_STAGED) stagedItems.isEmpty() else items.isEmpty()
        if (isEmptyList) {
            item(key = "empty") {
                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    EmptyDictView(
                        message = string(
                            when {
                                keyword.isEmpty() && source == FILTER_ALL ->
                                    R.string.user_dict_empty
                                keyword.isEmpty() && source == FILTER_STAGED ->
                                    R.string.user_dict_staged_empty
                                else -> R.string.user_dict_no_match
                            }
                        ),
                        hint = string(
                            when {
                                keyword.isNotEmpty() -> R.string.user_dict_no_match_hint
                                source == FILTER_ALL -> R.string.user_dict_empty_hint
                                source == FILTER_STAGED -> R.string.user_dict_staged_empty_hint
                                else -> R.string.user_dict_filter_empty_hint
                            }
                        ),
                    )
                }
            }
        } else if (source == FILTER_STAGED) {
            items(stagedItems, key = { it.word }) { staged ->
                StagedWordRow(
                    entry = staged,
                    promoteHits = promoteHits,
                    onClick = {
                        editingStaged = staged
                        showStagedDialog = true
                    },
                )
            }
        } else {
            items(items, key = { "${it.word}|${it.code}" }) { word ->
                UserWordRow(
                    word = word,
                    onClick = {
                        editing = word
                        showEditor = true
                    },
                    onDelete = { pendingDelete = word },
                )
            }
        }
    }

    if (showEditor) {
        UserWordEditorDialog(
            origin = editing,
            onDismiss = { showEditor = false },
            onSaved = {
                showEditor = false
                load(pageIndex, scrollToTop = false)
            },
        )
    }

    if (showStagedDialog) {
        editingStaged?.let { staged ->
            StagedWordDialog(
                entry = staged,
                promoteHits = promoteHits,
                onDismiss = { showStagedDialog = false },
                onPromote = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            NormalWordLearningManager.promoteNow(staged.word)
                        }
                        showStagedDialog = false
                        load(pageIndex, scrollToTop = false)
                    }
                },
                onDelete = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            NormalWordLearningManager.deleteStaged(staged.word)
                        }
                        showStagedDialog = false
                        load(pageIndex, scrollToTop = false)
                    }
                },
            )
        }
    }

    pendingDelete?.let { word ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(string(R.string.user_dict_delete)) },
            text = { Text(string(R.string.user_dict_delete_confirm).format(word.word)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            UserWordManager.delete(word.word, word.code)
                        }
                        load(pageIndex, scrollToTop = false)
                    }
                }) { Text(string(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(string(R.string.cancel)) }
            },
        )
    }

    if (showJumpDialog) {
        JumpPageDialog(
            pageCount = pageCount,
            currentPage = pageIndex + 1,
            onDismiss = { showJumpDialog = false },
            onJump = { page ->
                showJumpDialog = false
                load(page - 1, scrollToTop = true)
            },
        )
    }

    pendingClear?.let { mode ->
        AlertDialog(
            onDismissRequest = { pendingClear = null },
            title = { Text(string(R.string.user_dict)) },
            text = {
                Text(
                    string(
                        when (mode) {
                            CLEAR_LEARNED -> R.string.user_dict_clear_learned_confirm
                            CLEAR_STAGED -> R.string.user_dict_clear_staged_confirm
                            else -> R.string.user_dict_clear_all_confirm_staged
                        }
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingClear = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            when (mode) {
                                CLEAR_LEARNED -> UserWordManager.clearLearned()
                                CLEAR_STAGED -> NormalWordLearningManager.clearStaged()
                                else -> {
                                    UserWordManager.clearAll()
                                    NormalWordLearningManager.clearStaged()
                                }
                            }
                        }
                        load(0, scrollToTop = true)
                    }
                }) { Text(string(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingClear = null }) { Text(string(R.string.cancel)) }
            },
        )
    }
}

/** 固定在列表上方的搜索 + 来源筛选 + 细进度条 */
@Composable
private fun DictSearchHeader(
    keyword: String,
    onKeywordChange: (String) -> Unit,
    source: Int,
    onSourceChange: (Int) -> Unit,
    loading: Boolean,
) {
    Column(modifier = Modifier.padding(top = 4.dp, bottom = 4.dp)) {
        OutlinedTextField(
            value = keyword,
            onValueChange = onKeywordChange,
            singleLine = true,
            placeholder = { Text(string(R.string.user_dict_search_hint)) },
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_search_24),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon = if (keyword.isNotEmpty()) {
                {
                    IconButton(onClick = { onKeywordChange("") }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_menu_close),
                            contentDescription = string(R.string.user_dict_clear_search),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            } else {
                null
            },
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                R.string.user_dict_filter_all to FILTER_ALL,
                R.string.user_dict_filter_manual to UserWord.SOURCE_MANUAL,
                R.string.user_dict_filter_learned to UserWord.SOURCE_LEARNED,
                R.string.user_dict_filter_staged to FILTER_STAGED,
            ).forEach { (label, value) ->
                SettingsChip(
                    label = string(label),
                    selected = source == value,
                    onClick = { onSourceChange(value) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        // 固定 2dp 槽位：加载时只亮进度条，不推动列表
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp),
        ) {
            if (loading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                )
            }
        }
    }
}

/** 空状态：图标 + 说明 + 下一步提示 */
@Composable
private fun EmptyDictView(message: String, hint: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ui_dict),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = message,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = hint,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 底部常驻分页条：上一页 / 页码 / 下一页。
 *
 * 放在 Scaffold 的 bottomBar 里而不是列表末尾 —— 列表可能很长，
 * 但翻页控件必须一直可见；底条自己吃掉导航栏 inset。
 * 页码区域可点，打开跳页对话框，上万条时不用一页页翻。
 */
@Composable
private fun UserDictPager(
    pageIndex: Int,
    pageCount: Int,
    total: Int,
    enabled: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onJump: () -> Unit,
) {
    val canJump = enabled && pageCount > 1
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = SettingsDims.ContentMaxWidth)
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onPrev,
                    enabled = enabled && pageIndex > 0,
                ) { Text(string(R.string.user_dict_prev_page)) }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .then(
                            if (canJump) {
                                Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable(onClick = onJump)
                            } else {
                                Modifier
                            }
                        )
                        .padding(vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = string(R.string.user_dict_page_of)
                                .format(pageIndex + 1, pageCount),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (canJump) {
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                painter = painterResource(R.drawable.ic_expand_more_24),
                                contentDescription = string(R.string.user_dict_jump_page),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    Text(
                        text = string(R.string.user_dict_count).format(total),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    )
                }

                TextButton(
                    onClick = onNext,
                    enabled = enabled && pageIndex < pageCount - 1,
                ) { Text(string(R.string.user_dict_next_page)) }
            }
        }
    }
}

/** 跳页对话框：输入目标页码，范围校验通过才允许跳转 */
@Composable
private fun JumpPageDialog(
    pageCount: Int,
    currentPage: Int,
    onDismiss: () -> Unit,
    onJump: (Int) -> Unit,
) {
    var input by remember { mutableStateOf(currentPage.toString()) }
    val parsed = input.toIntOrNull()
    val valid = parsed != null && parsed in 1..pageCount

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(string(R.string.user_dict_jump_page)) },
        text = {
            Column {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.filter { c -> c.isDigit() }.take(6) },
                    singleLine = true,
                    label = { Text(string(R.string.user_dict_jump_page_label).format(pageCount)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                if (input.isNotEmpty() && !valid) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = string(R.string.user_dict_jump_page_invalid).format(pageCount),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (parsed != null && valid) onJump(parsed) },
                enabled = valid,
            ) { Text(string(R.string.user_dict_jump_page_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(string(R.string.cancel)) }
        },
    )
}

/** 编码小标签 */
@Composable
private fun CodeBadge(code: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.widthIn(max = 140.dp),
    ) {
        Text(
            text = code,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 来源标签：手动 / 学习用不同容器色区分 */
@Composable
private fun SourceBadge(manual: Boolean) {
    val container = if (manual) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.tertiaryContainer
    }
    val content = if (manual) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onTertiaryContainer
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = container,
    ) {
        Text(
            text = string(
                if (manual) R.string.user_dict_source_manual
                else R.string.user_dict_source_learned
            ),
            fontSize = 10.sp,
            color = content,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 待学习缓存行：词 + 编码 + 窗口内命中进度 + 最近命中时间 */
@Composable
private fun StagedWordRow(
    entry: StagedWord,
    promoteHits: Int,
    onClick: () -> Unit,
) {
    val ratio = (entry.hits.toFloat() / promoteHits.coerceAtLeast(1)).coerceIn(0f, 1f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = entry.word,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = string(R.string.user_dict_staged_hits)
                    .format(entry.hits.coerceAtMost(promoteHits), promoteHits),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            CodeBadge(entry.code)
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${string(R.string.user_dict_staged_last_seen)} " +
                    formatStageTime(entry.lastSeenAt),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { ratio },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
    }
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

@Composable
private fun StagedWordDialog(
    entry: StagedWord,
    promoteHits: Int,
    onDismiss: () -> Unit,
    onPromote: () -> Unit,
    onDelete: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(string(R.string.user_dict_filter_staged)) },
        text = {
            Column {
                Text(
                    text = entry.word,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${string(R.string.user_dict_code)}: ${entry.code}",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${string(R.string.user_dict_learn_promote_hits)}: " +
                        string(R.string.user_dict_staged_hits)
                            .format(entry.hits.coerceAtMost(promoteHits), promoteHits),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${string(R.string.user_dict_staged_last_seen)} " +
                        formatStageTime(entry.lastSeenAt),
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onPromote) { Text(string(R.string.user_dict_staged_promote)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Text(string(R.string.user_dict_delete)) }
                TextButton(onClick = onDismiss) { Text(string(R.string.cancel)) }
            }
        },
    )
}

private fun formatStageTime(timeMs: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timeMs))

/** 词条行：词语 + 来源标签 / 编码 + 命中次数与权重，点击编辑，行尾删除 */
@Composable
private fun UserWordRow(
    word: UserWord,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = word.word,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            SourceBadge(manual = word.source == UserWord.SOURCE_MANUAL)
            IconButton(onClick = onDelete) {
                Icon(
                    painter = painterResource(R.drawable.ic_menu_delete),
                    contentDescription = string(R.string.user_dict_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Row(
            modifier = Modifier.padding(top = 2.dp, end = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CodeBadge(word.code)
            Spacer(Modifier.width(8.dp))
            Text(
                text = string(R.string.user_dict_item_meta).format(word.hits, word.weight),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    )
}

@Composable
private fun UserWordEditorDialog(
    origin: UserWord?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    var word by remember { mutableStateOf(origin?.word ?: "") }
    var code by remember { mutableStateOf(origin?.code ?: "") }
    var weight by remember { mutableStateOf((origin?.weight ?: 0).toString()) }
    var codeTouched by remember { mutableStateOf(origin != null) }

    fun toast(resId: Int) = Toast.makeText(context, resId, Toast.LENGTH_SHORT).show()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(string(if (origin == null) R.string.user_dict_add else R.string.user_dict_edit))
        },
        text = {
            Column {
                OutlinedTextField(
                    value = word,
                    onValueChange = { value ->
                        word = value
                        // 编码未手动改过时，用首字母自动填充
                        if (!codeTouched) {
                            code = PinyinHelper.getPinYinHeadChar(value).lowercase()
                                .take(UserWordCodec.MAX_CODE_LENGTH)
                        }
                    },
                    singleLine = true,
                    label = { Text(string(R.string.user_dict_word)) },
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        codeTouched = true
                    },
                    singleLine = true,
                    label = { Text(string(R.string.user_dict_code)) },
                    supportingText = { Text(string(R.string.user_dict_code_tips)) },
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = weight,
                    onValueChange = { weight = it.filter { c -> c.isDigit() || c == '-' } },
                    singleLine = true,
                    label = { Text(string(R.string.user_dict_weight)) },
                    supportingText = { Text(string(R.string.user_dict_weight_tips)) },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val w = weight.toIntOrNull() ?: 0
                val result = if (origin == null) {
                    UserWordManager.add(word, code, w)
                } else {
                    UserWordManager.update(origin.word, origin.code, word, code, w)
                }
                when (result) {
                    UserWordManager.SaveResult.OK -> onSaved()
                    UserWordManager.SaveResult.EMPTY_WORD -> toast(R.string.user_dict_word_empty)
                    UserWordManager.SaveResult.INVALID_CODE -> toast(R.string.user_dict_code_invalid)
                    UserWordManager.SaveResult.DUPLICATE -> toast(R.string.user_dict_duplicate)
                }
            }) { Text(string(R.string.user_dict_save)) }
        },
        dismissButton = {
            Row {
                if (origin != null) {
                    TextButton(onClick = {
                        UserWordManager.delete(origin.word, origin.code)
                        onSaved()
                    }) { Text(string(R.string.user_dict_delete)) }
                }
                TextButton(onClick = onDismiss) { Text(string(R.string.cancel)) }
            }
        },
    )
}

private const val FILTER_ALL = -1
private const val FILTER_STAGED = -2

private const val CLEAR_LEARNED = 0
private const val CLEAR_STAGED = 1
private const val CLEAR_ALL = 2

/** 每页条数：一屏约能显示十几条，50 条足够翻两屏，又不至于把整库读进内存 */
private const val PAGE_SIZE = 50
private const val SEARCH_DEBOUNCE_MS = 250L
