package io.github.deserthouse.opticon.util

import android.content.Context
import io.github.deserthouse.opticon.R

/**
 * 源在界面上叫什么：内置源按资源名，自定义源用它自己的名字。
 * 设置页的行与同步发起时给看板上的归属定格（非组合环境）共用这一处映射——放在 util，免得 ViewModel 反过来依赖界面层。
 */
fun sourceDisplayName(ctx: Context, source: PreferenceManager.SubscriptionSource): String = when (source.id) {
    "ania_raw" -> ctx.getString(R.string.source_ania_raw)
    "picp_github" -> ctx.getString(R.string.source_picp_github)
    else -> source.name
}
