package com.maodouchat.ui.screen.chatlist

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.maodouchat.R

/**
 * D9：搜索无结果时必须带上当前筛选条件——只筛「图片」而一条都没有时，
 * 旧文案「未找到相关消息」与「页面空白/卡死」在用户眼里无法区分。
 * 单独成文件是为了不撑大已冻结行数上限的 GlobalSearchScreen.kt。
 */
@Composable
internal fun globalSearchEmptyResultsText(filterType: SearchFilterType): String =
    if (filterType == SearchFilterType.ALL) {
        stringResource(R.string.global_search_empty_results)
    } else {
        stringResource(R.string.global_search_empty_results_filtered, stringResource(filterType.labelRes))
    }
