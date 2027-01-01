package io.github.deserthouse.opticon.ui.session

import io.github.deserthouse.opticon.ui.state.FilterMode

/** 首页列表为空时是哪一种空（OI26-10，2027-01-01）：空态要说清是搜索没匹配、筛选筛空了，还是应用本来就少。 */
internal enum class EmptyKind { SEARCH, SEARCH_AND_FILTER, FILTER, FEW_APPS, NO_APPS }

/**
 * 判断顺序：先看输入词——有词没结果就是搜索无匹配，这时筛选还开着，两个重置入口都给（[EmptyKind.SEARCH_AND_FILTER]）；
 * 没有词而筛选不为空，是筛选筛空的（[EmptyKind.FILTER]）；两者都没有才轮到应用本身。
 *
 * 可见的应用很少（[fewVisibleApps]：Q17 的启发式，0~2 个）只说明「能看到的应用少」，不说成已确认的系统拦截——
 * 这个数来自排除了本应用与没有通知能力的系统应用之后的列表，0~2 个候选证明不了被拦截（审查 OI26-10）。
 */
internal fun emptyKind(query: String, filter: FilterMode, fewVisibleApps: Boolean): EmptyKind = when {
    query.isNotBlank() -> if (filter == FilterMode.ALL) EmptyKind.SEARCH else EmptyKind.SEARCH_AND_FILTER
    filter != FilterMode.ALL -> EmptyKind.FILTER
    fewVisibleApps -> EmptyKind.FEW_APPS
    else -> EmptyKind.NO_APPS
}

/** 筛选筛空时的标题按筛选条件各说各的；[FilterMode.ALL] 不会走到这里（没有筛选可筛空），退回通用的那一句。 */
internal fun emptyFilterTitleRes(filter: FilterMode): Int = when (filter) {
    FilterMode.MODIFIED -> io.github.deserthouse.opticon.R.string.empty_filter_modified_title
    FilterMode.ANIA_ADAPTED -> io.github.deserthouse.opticon.R.string.empty_filter_ania_title
    FilterMode.PICP_ADAPTED -> io.github.deserthouse.opticon.R.string.empty_filter_picp_title
    FilterMode.HAS_ADAPTIVE -> io.github.deserthouse.opticon.R.string.empty_filter_adaptive_title
    FilterMode.ALL -> io.github.deserthouse.opticon.R.string.empty_no_apps_title
}
