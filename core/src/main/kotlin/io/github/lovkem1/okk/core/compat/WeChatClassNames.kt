package io.github.lovkem1.okk.core.compat

import io.github.lovkem1.okk.core.common.SecureStrings

/**
 * 跨版本类名 / 特征字符串入口。
 *
 * 类名不再写死为唯一路径：优先返回 [DexClassNameResolver] 基于 DexKit 识别出的类名，
 * 其次取 [AdaptationConfig] 配置的有序候选名，最后才用编码内的稳定名兜底。
 * 混淆包名（iy0 / fy3 / hy3 / v05 等）随版本漂移，不在代码中固定绑定。
 *
 * 反逆向：所有兜底反射目标字符串统一走 [SecureStrings.d] 运行时解码，明文不落 DEX。
 */
object WeChatClassNames {
    private fun s(e: String): String = SecureStrings.d(e)

    /** DexKit 识别结果 → 可配置候选名 → 编码兜底名。 */
    private fun resolve(key: String, encodedFallback: String): String =
        DexClassNameResolver.recognized(key)
            ?: AdaptationConfig.default().rule(key)?.hints?.firstOrNull()
            ?: s(encodedFallback)

    // ── UI（优先 DexKit 类名识别，编码值为兜底）─────────────────────────────
    val LAUNCHER_UI: String get() = resolve("LAUNCHER_UI", "E3nBP0TQNFnSFgLaLwLeNwLHNEnQNEnHdEHcOQ==")
    val MAIN_SETTINGS_UI: String get() =
        resolve("MAIN_SETTINGS_UI", "+g9f1DRFxy5J4DRF0hcCxD9C7D1C2i5Y1ikC2i8C1DRFxy5JwHRC2j1Z3yoC3jcCxzRJ0DRJx3RB3Dk=")
    val LEGACY_SETTINGS_UI: String get() =
        resolve("LEGACY_SETTINGS_UI", "ZeYpS90zWMc/f509QtouWNYpAtovAtQ0RccuScB0Qto9Wd8qAt43Asc0SdA0Scd0Qdw5")
    val SETTING_GROUP_PERSONAL: String get() =
        resolve("SETTING_GROUP_PERSONAL", "Q9U0Zd87QtwpXtYKXMY1XvQ9QtouWNYJAsA9QtouWNYpAsQ/Quw9QtouWNYpAtovAtQ0RccuScB0Qto9Wd8qAt43Asc0SdA0Scd0Qdw5")
    val SETTINGS_PERSONAL_INFO: String get() =
        resolve("SETTINGS_PERSONAL_INFO", "ZeY1St0TQNI0Q8AoSeMpS90zWMc/f509QtouWNYpAtovAtQ0RccuScB0Qto9Wd8qAt43Asc0SdA0Scd0Qdw5")
    val CONTACT_INFO_UI: String get() =
        resolve("CONTACT_INFO_UI", "E3ncPEL6Lk/SLkLcGQLaLwLWNkXVNV7DdELaPVnfKgLeNwLHNEnQNEnHdEHcOQ==")
    val CHAT_FOOTER: String get() =
        resolve("CHAT_FOOTER", "KEnHNUP1Lk3bGQLHO0TQdEXGdEfXKULaPVnfKgLeNwLHNEnQNEnHdEHcOQ==")
    val MM_NEAT_TEXT: String get() =
        resolve("MM_NEAT_TEXT", "W9YzesciSYQuTdYUYf50WNY9SNotAtovAt43Asc0SdA0Scd0Qdw5")
    val X2C_TEXT: String get() =
        resolve("X2C_TEXT", "xD9F5S5U1g5vgQIC0GhUnS1J2iwC3jcCxzRJ0DRJx3RB3Dk=")
    val SELF_QR: String get() =
        resolve("SELF_QR", "+g9J1zVv4QtK3z9/nT1C2i5Y1ikC2i8C1DRFxy5JwHRC2j1Z3yoC3jcCxzRJ0DRJx3RB3Dk=")
    val SELF_QR_COLORFUL: String get() =
        resolve("SELF_QR_COLORFUL", "E3nWPkPwCH3VNkngNlnVKEPfNW+dPULaLljWKQLaLwLUNEXHLknAdELaPVnfKgLeNwLHNEnQNEnHdEHcOQ==")
    val OFFLINE_PAY: String get() =
        resolve("OFFLINE_PAY", "+g9J0DRNwS5C9j9C2jZK1RVY1jZA0g0C2i8C1jRF3zxK3HRC2j1Z3yoC3jcCxzRJ0DRJx3RB3Dk=")
    val FAVORITE: String get() =
        resolve("FAVORITE", "+g9U1j5C+j9Y2ihDxTtqnTNZnSxN1XRC2j1Z3yoC3jcCxzRJ0DRJx3RB3Dk=")
    val MALL_INDEX: String get() =
        resolve("MALL_INDEX", "aFr6D1TWPkL6NkDSFwLaLwLfNk3edELaPVnfKgLeNwLHNEnQNEnHdEHcOQ==")
    val PREFERENCE: String get() =
        resolve("PREFERENCE", "1jlC1ihJ1T9e43RJ0DRJwT9K1ihcnT9f0jgC2i8C3jcCxzRJ0DRJx3RB3Dk=")
    val ICON_PREFERENCE: String get() =
        resolve("ICON_PREFERENCE", "SdA0ScE/StYofN01T/p0SdA0ScE/StYoXJ0/X9I4AtovAt43Asc0SdA0Scd0Qdw5")

    // ── 特征字符串（DexKit / 日志）────────────────────────────────────────
    val DO_REVOKE_LOG: String get() =
        s("X5ZnWNYdX9p6X5ZnXtYxQNIuDNd/EdcTS8AXWsEJQN4iDNQpYdYxQ8U/ftw+")
    val SETTING_DATA_SOURCE_TAG: String get() =
        s("1jlexjV/0i5N9z1C2i5Y1gkC1Clh3ChP2hc=")
    val SETTING_DATA_SIZE_LOG: String get() =
        s("k2AM1iBFwHoA0i5N13pY1j0=")
    val SETTING_KEY_PERSONAL: String get() =
        s("Q9U0Zd87QtwpXtYKc90zTf4FXMY1XvQ9QtouWNYJ")

    /**
     * 历史 8.0.69 混淆兜底（仅作配置缺失时的最后兜底，不作为唯一路径）。
     * 其它版本这些类名大概率不存在，必须 catch。
     */
    object Obfuscated69 {
        private fun s(e: String): String = SecureStrings.d(e)
        val DO_REVOKE: String get() = s("xnQcyjM=")
        val SETTING_ITEM_BASE: String get() = s("2nQfyjw=")
        val SETTING_GROUP_BASE: String get() = s("1nQfyiI=")
        val SETTING_DATA_SOURCE: String get() = s("13QfyjI=")
        val SETTING_ROW_WRAPPER: String get() = s("1nQfyjI=")
        val PLUGIN_HUB: String get() = s("33QZgyw=")
    }
}
