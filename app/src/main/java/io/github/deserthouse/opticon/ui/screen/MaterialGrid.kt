package io.github.deserthouse.opticon.ui.screen

import androidx.compose.ui.graphics.vector.ImageVector
import io.github.deserthouse.opticon.R
import io.github.deserthouse.opticon.engine.IconCategory
import io.github.deserthouse.opticon.engine.IconEntry
import io.github.deserthouse.opticon.engine.MaterialIconRenderer

/** Material 选择器网格的一行：类别标题（占满整行）或一个图标格。key 在整个网格里唯一。 */
sealed class MaterialGridRow(val key: String) {
    class Header(val category: IconCategory, val titleRes: Int, val first: Boolean) : MaterialGridRow("cat_$category")
    class Cell(val category: IconCategory, val name: String, val icon: ImageVector) : MaterialGridRow("$category-$name")
}

/**
 * 类别 → 标题的字符串资源。批 W W5：类别名本地化——此前标题直接显示写死的英文键
 * （「Communication」在中文界面上也照样是英文，还被压进 72dp 的单列里断成「Communicat / ion」）。
 */
fun materialCategoryTitleRes(category: IconCategory): Int = when (category) {
    "Communication" -> R.string.material_cat_communication
    "Social" -> R.string.material_cat_social
    "Tools" -> R.string.material_cat_tools
    "Gaming" -> R.string.material_cat_gaming
    "Media" -> R.string.material_cat_media
    "System" -> R.string.material_cat_system
    "Shopping" -> R.string.material_cat_shopping
    "Travel" -> R.string.material_cat_travel
    else -> R.string.material_cat_other
}

/**
 * 图标名 → 读屏时念的名字（OI26-04，2027-01-01）。图标名是写进配置的标识（「ThumbUp」「LocalOffer」），
 * 直接念出来没人听得懂；名字交给图标自己的说明，格子可点的那一层合并后一格只念一遍。
 * 没有登记的名字返回 0，调用方退回念原名。
 */
fun materialIconLabelRes(name: String): Int = when (name) {
    "Chat" -> R.string.material_icon_chat
    "Email" -> R.string.material_icon_email
    "Call" -> R.string.material_icon_call
    "Message" -> R.string.material_icon_message
    "Contacts" -> R.string.material_icon_contacts
    "Phone" -> R.string.material_icon_phone
    "MailOutline" -> R.string.material_icon_mail_outline
    "AlternateEmail" -> R.string.material_icon_alternate_email
    "People" -> R.string.material_icon_people
    "Person" -> R.string.material_icon_person
    "Group" -> R.string.material_icon_group
    "Share" -> R.string.material_icon_share
    "ThumbUp" -> R.string.material_icon_thumb_up
    "Favorite" -> R.string.material_icon_favorite
    "Forum" -> R.string.material_icon_forum
    "Public" -> R.string.material_icon_public
    "Settings" -> R.string.material_icon_settings
    "Build" -> R.string.material_icon_build
    "Search" -> R.string.material_icon_search
    "Extension" -> R.string.material_icon_extension
    "Code" -> R.string.material_icon_code
    "BugReport" -> R.string.material_icon_bug_report
    "Security" -> R.string.material_icon_security
    "Lock" -> R.string.material_icon_lock
    "SportsEsports" -> R.string.material_icon_sports_esports
    "VideogameAsset" -> R.string.material_icon_videogame_asset
    "Star" -> R.string.material_icon_star
    "Casino" -> R.string.material_icon_casino
    "EmojiEvents" -> R.string.material_icon_emoji_events
    "Rocket" -> R.string.material_icon_rocket
    "RocketLaunch" -> R.string.material_icon_rocket_launch
    "PlayArrow" -> R.string.material_icon_play_arrow
    "MusicNote" -> R.string.material_icon_music_note
    "Headphones" -> R.string.material_icon_headphones
    "Camera" -> R.string.material_icon_camera
    "Photo" -> R.string.material_icon_photo
    "Movie" -> R.string.material_icon_movie
    "Palette" -> R.string.material_icon_palette
    "Mic" -> R.string.material_icon_mic
    "Notifications" -> R.string.material_icon_notifications
    "Info" -> R.string.material_icon_info
    "Warning" -> R.string.material_icon_warning
    "CheckCircle" -> R.string.material_icon_check_circle
    "Cloud" -> R.string.material_icon_cloud
    "Sync" -> R.string.material_icon_sync
    "Update" -> R.string.material_icon_update
    "PowerSettingsNew" -> R.string.material_icon_power_settings_new
    "ShoppingCart" -> R.string.material_icon_shopping_cart
    "Store" -> R.string.material_icon_store
    "ShoppingBag" -> R.string.material_icon_shopping_bag
    "CreditCard" -> R.string.material_icon_credit_card
    "LocalOffer" -> R.string.material_icon_local_offer
    "Redeem" -> R.string.material_icon_redeem
    "DirectionsCar" -> R.string.material_icon_directions_car
    "DirectionsBus" -> R.string.material_icon_directions_bus
    "Flight" -> R.string.material_icon_flight
    "Map" -> R.string.material_icon_map
    "Navigation" -> R.string.material_icon_navigation
    "LocationOn" -> R.string.material_icon_location_on
    else -> 0
}

/**
 * 把「类别 → 图标」摊平成网格的行：每个类别先一行标题、再是它的图标。第一个类别的标题上方留白小一些
 * （它紧贴着网格顶部），其余类别的标题上方留白大一些——分组靠留白，不加分隔线。
 */
fun materialGridRows(
    categories: List<Pair<IconCategory, List<IconEntry>>> = MaterialIconRenderer.categories
): List<MaterialGridRow> = buildList {
    categories.forEachIndexed { index, (category, entries) ->
        add(MaterialGridRow.Header(category, materialCategoryTitleRes(category), first = index == 0))
        entries.forEach { (name, icon) -> add(MaterialGridRow.Cell(category, name, icon)) }
    }
}
