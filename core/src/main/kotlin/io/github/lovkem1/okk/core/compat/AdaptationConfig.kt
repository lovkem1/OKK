package io.github.lovkem1.okk.core.compat

import android.content.Context
import android.util.Log
import io.github.lovkem1.okk.core.xposed.XposedBridge
import com.alibaba.fastjson2.JSON
import com.alibaba.fastjson2.JSONObject
import java.io.File

/**
 * 可配置适配规则。
 *
 * 版本范围、渠道映射、DexKit 类名识别锚点全部来自配置（assets 或外部覆盖文件），
 * 代码里不再写死某个 patch 号、versionCode 表或唯一混淆类名。
 * 适配新微信版本只需在配置中追加版本与识别规则，无需改动判断逻辑。
 */
data class ClassIdentifyRule(
    val strings: List<String> = emptyList(),
    val methodStrings: List<String> = emptyList(),
    val hints: List<String> = emptyList(),
    /** 候选类必须声明的字段（用于从多个 DexKit 命中中筛选目标类）。 */
    val requireFields: List<String> = emptyList(),
    /** true 时仅接受命中配置候选名的类，避免锚点被多个类共用时误选。 */
    val strictHints: Boolean = false
)

data class AdaptationConfig(
    val primaryVersions: List<String> = DEFAULT_PRIMARY_VERSIONS,
    val versionCodeChannels: Map<Long, String> = DEFAULT_CHANNELS,
    val playDexMarkers: List<String> = DEFAULT_PLAY_MARKERS,
    val storageHolders: List<String> = DEFAULT_STORAGE_HOLDERS,
    val classRules: Map<String, ClassIdentifyRule> = defaultClassRules()
) {
    fun isPrimary(major: Int, minor: Int, patch: Int): Boolean =
        primaryVersions.any { v ->
            val p = WeChatVersion.parseName(v)
            p.first == major && p.second == minor && p.third == patch
        }

    fun primaryLabel(): String = buildString {
        append("微信 ")
        append(primaryVersions.joinToString(" / "))
        append("（国服 / Play）")
    }

    fun channelForCode(code: Long): WeChatVersion.Channel? = when (versionCodeChannels[code]?.uppercase()) {
        "CN" -> WeChatVersion.Channel.CN
        "PLAY" -> WeChatVersion.Channel.PLAY
        else -> null
    }

    fun isPlayDexMarker(raw: String): Boolean =
        playDexMarkers.any { raw.contains(it, ignoreCase = true) }

    fun rule(key: String): ClassIdentifyRule? = classRules[key]

    companion object {
        private const val TAG = "OKK-AdaptCfg"
        private const val ASSET_NAME = "okk_adaptation.json"
        private const val OVERRIDE_NAME = "adaptation_config.json"

        val DEFAULT_PRIMARY_VERSIONS: List<String> = listOf("8.0.79", "8.0.81")

        /** 已知版本码→渠道；新增版本在配置中追加，不进代码分支。 */
        val DEFAULT_CHANNELS: Map<Long, String> = mapOf(
            3022L to "PLAY", 3083L to "PLAY", 3084L to "PLAY",
            3060L to "CN", 3100L to "CN", 3120L to "CN",
            3140L to "CN", 3141L to "CN", 3200L to "CN",
            3220L to "CN", 3240L to "CN"
        )

        val DEFAULT_PLAY_MARKERS: List<String> = listOf(
            "com/android/billingclient", "com/android/vending/billing"
        )

        /** 持有 MsgInfoStorage 单例的宿主类；随版本变化，可在配置中增补。 */
        val DEFAULT_STORAGE_HOLDERS: List<String> = listOf(
            "com.tencent.mm.kernel.a", "com.tencent.mm.kernel.b",
            "com.tencent.mm.model.c", "com.tencent.mm.model.bg",
            "com.tencent.mm.plugin.messenger.foundation.a1"
        )

        /** 逻辑类名 → DexKit 识别锚点 + 有序候选名（候选只是兜底，不是唯一路径）。 */
        fun defaultClassRules(): Map<String, ClassIdentifyRule> = mapOf(
            "LAUNCHER_UI" to ClassIdentifyRule(
                strings = listOf("MicroMsg.LauncherUI"),
                hints = listOf("com.tencent.mm.ui.LauncherUI")
            ),
            "MAIN_SETTINGS_UI" to ClassIdentifyRule(
                strings = listOf("MicroMsg.SettingDataSource", "SettingGroup_Main_PersonalInfo"),
                hints = listOf(
                    "com.tencent.mm.plugin.setting.ui.setting_new.MainSettingsUI",
                    "com.tencent.mm.plugin.setting.ui.setting.SettingsUI"
                )
            ),
            "LEGACY_SETTINGS_UI" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.plugin.setting.ui.setting.SettingsUI")
            ),
            "SETTING_GROUP_PERSONAL" to ClassIdentifyRule(
                strings = listOf("SettingGroup_Main_PersonalInfo"),
                hints = listOf("com.tencent.mm.plugin.setting.ui.setting_new.settings.SettingGroupPersonalInfo")
            ),
            "CONTACT_INFO_UI" to ClassIdentifyRule(
                strings = listOf("MicroMsg.ContactInfoUI"),
                hints = listOf("com.tencent.mm.plugin.profile.ui.ContactInfoUI")
            ),
            "CHAT_FOOTER" to ClassIdentifyRule(
                strings = listOf("MicroMsg.ChatFooter"),
                hints = listOf("com.tencent.mm.pluginsdk.ui.chat.ChatFooter")
            ),
            "MM_NEAT_TEXT" to ClassIdentifyRule(
                strings = listOf("MicroMsg.MMNeat7extView", "MicroMsg.MMNeatTextView"),
                hints = listOf(
                    "com.tencent.mm.ui.widget.MMNeat7extView",
                    "com.tencent.mm.ui.widget.MMNeatTextView"
                )
            ),
            "X2C_TEXT" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.view.x2c.X2CTextView")
            ),
            "BOTTOM_TAB_VIEW" to ClassIdentifyRule(
                strings = listOf("MicroMsg.LauncherUITabView", "MicroMsg.LauncherUIBottomTabView"),
                hints = listOf("com.tencent.mm.ui.LauncherUIBottomTabView")
            ),
            "MAIN_TAB_UI" to ClassIdentifyRule(
                strings = listOf("MicroMsg.LauncherUI.MainTabUI", "MicroMsg.MainUI"),
                hints = listOf("com.tencent.mm.ui.MainTabUI")
            ),
            "TINKER_INTERNALS" to ClassIdentifyRule(
                strings = listOf("Tinker.TinkerInternals"),
                hints = listOf("com.tencent.tinker.loader.shareutil.ShareTinkerInternals")
            ),
            "EXT_DEVICE_LOGIN_UI" to ClassIdentifyRule(
                hints = listOf(
                    "com.tencent.mm.plugin.webwx.ui.ExtDeviceWXLoginUI",
                    "com.tencent.mm.plugin.webwx.ui.ExtDeviceWXLoginUI2"
                )
            ),
            "VOIP_MGR" to ClassIdentifyRule(
                strings = listOf("MicroMsg.Voip"),
                hints = listOf("com.tencent.mm.plugin.voip.model.VoipMgr")
            ),
            "SNS_AUTO_PLAY" to ClassIdentifyRule(
                strings = listOf("checkAutoPlay", "SnsAutoPlayUtil"),
                hints = listOf(
                    "com.tencent.mm.plugin.sns.util.SnsAutoPlayUtil",
                    "com.tencent.mm.plugin.sns.ui.improve.util.ImproveAutoPlayManager"
                )
            ),
            "SIGNALLING_COMPONENT" to ClassIdentifyRule(
                strings = listOf("MicroMsg.SignallingComponent"),
                hints = listOf("com.tencent.mm.ui.chatting.component.SignallingComponent")
            ),
            "MM_TYPING_SEND" to ClassIdentifyRule(
                strings = listOf("MicroMsg.MMTypingSend", "MicroMsg.SignallingComponent"),
                hints = emptyList()
            ),
            "SETTINGS_PERSONAL_INFO" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.plugin.setting.ui.setting.SettingsPersonalInfoUI")
            ),
            "SELF_QR" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.plugin.setting.ui.setting.SelfQRCodeUI")
            ),
            "SELF_QR_COLORFUL" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.plugin.setting.ui.setting.ColorfulSelfQRCodeUI")
            ),
            "OFFLINE_PAY" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.plugin.offline.ui.WalletOfflineEntranceUI")
            ),
            "FAVORITE" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.plugin.fav.ui.FavoriteIndexUI")
            ),
            "MALL_INDEX" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.plugin.mall.ui.MallIndexUIv2")
            ),
            "PREFERENCE" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.ui.base.preference.Preference")
            ),
            "ICON_PREFERENCE" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.ui.base.preference.IconPreference")
            ),
            "DO_REVOKE" to ClassIdentifyRule(
                strings = listOf("doRevokeMsg xmlSrvMsgId=%d talker=%s isGet=%s"),
                hints = listOf("l41.t", "o61.u")
            ),
            "REVOKE_SOURCE" to ClassIdentifyRule(
                strings = listOf("doRevokeMsg xmlSrvMsgId="),
                hints = listOf("l41.t", "o61.u")
            ),
            "MSG_STORAGE" to ClassIdentifyRule(
                strings = listOf("MicroMsg.MsgInfoStorage"),
                hints = listOf("com.tencent.mm.storage.f9", "com.tencent.mm.storage.j9"),
                strictHints = true
            ),
            "MSG_INFO" to ClassIdentifyRule(
                hints = listOf("com.tencent.mm.storage.e9", "im.c8"),
                requireFields = listOf("field_msgId", "field_type", "field_content", "field_imgPath")
            ),
            "VOICE_PATH" to ClassIdentifyRule(
                strings = listOf("voice2/"),
                hints = listOf("f71.d1", "m22.j", "w42.w0", "fw.p0"),
                strictHints = true
            )
        )

        @Volatile private var cached: AdaptationConfig? = null

        /** 默认配置：不依赖 Context，纯 JVM 单测可直接调用。 */
        fun default(): AdaptationConfig = cached ?: AdaptationConfig().also { cached = it }

        /**
         * 加载配置：外部可编辑覆盖 → assets → 内置默认。
         * 外部文件可用于现场增补版本/锚点，无需重新发版。
         */
        fun load(context: Context?): AdaptationConfig {
            if (context == null) return default()
            cached?.let { return it }
            val override = File("/storage/emulated/0/Android/media/com.tencent.mm/OKK", OVERRIDE_NAME)
            val raw = runCatching {
                when {
                    override.isFile -> override.readText()
                    else -> context.assets.open(ASSET_NAME).bufferedReader().use { it.readText() }
                }
            }.getOrNull()
            val parsed = raw?.let { runCatching { parse(it) }.getOrNull() }
            val result = parsed ?: default()
            cached = result
            if (parsed == null && raw != null) xlog("parse fail, using defaults")
            xlog("loaded primary=${result.primaryVersions} rules=${result.classRules.size}")
            return result
        }

        fun reload(context: Context?): AdaptationConfig {
            cached = null
            return load(context)
        }

        fun parse(json: String): AdaptationConfig {
            val root: Map<*, *> = JSON.parseObject(json, JSONObject::class.java)
            val versions = root["primaryVersions"].asStringList()
                .takeIf { it.isNotEmpty() } ?: DEFAULT_PRIMARY_VERSIONS
            val channels = mutableMapOf<Long, String>()
            (root["versionCodeChannels"] as? Map<*, *>)?.forEach { (k, v) ->
                k.toString().toLongOrNull()?.let { channels[it] = v.toString() }
            }
            val markers = root["playDexMarkers"].asStringList()
                .takeIf { it.isNotEmpty() } ?: DEFAULT_PLAY_MARKERS
            val rules = defaultClassRules().toMutableMap()
            (root["classRules"] as? Map<*, *>)?.forEach { (key, value) ->
                val item = value as? Map<*, *> ?: return@forEach
                rules[key.toString()] = ClassIdentifyRule(
                    strings = item["strings"].asStringList(),
                    methodStrings = item["methodStrings"].asStringList(),
                    hints = item["hints"].asStringList(),
                    requireFields = item["requireFields"].asStringList(),
                    strictHints = item["strictHints"] as? Boolean ?: false
                )
            }
            val holders = root["storageHolders"].asStringList()
                .takeIf { it.isNotEmpty() } ?: DEFAULT_STORAGE_HOLDERS
            return AdaptationConfig(
                primaryVersions = versions,
                versionCodeChannels = channels.ifEmpty { DEFAULT_CHANNELS },
                playDexMarkers = markers,
                storageHolders = holders,
                classRules = rules
            )
        }

        private fun Any?.asStringList(): List<String> = (this as? List<*>)
            ?.mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }
            ?: emptyList()

        private fun xlog(msg: String) {
            Log.i(TAG, msg)
            runCatching { XposedBridge.log("[$TAG] $msg") }
        }
    }
}
