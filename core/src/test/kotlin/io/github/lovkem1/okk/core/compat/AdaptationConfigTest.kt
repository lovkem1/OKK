package io.github.lovkem1.okk.core.compat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptationConfigTest {

    @Test
    fun defaults_cover_79_and_81() {
        val cfg = AdaptationConfig.default()
        assertTrue(cfg.isPrimary(8, 0, 79))
        assertTrue(cfg.isPrimary(8, 0, 81))
        assertFalse(cfg.isPrimary(8, 0, 80))
        assertEquals("CN", cfg.versionCodeChannels[3240L])
        assertTrue(cfg.primaryLabel().contains("8.0.81"))
    }

    @Test
    fun channel_mapping_is_config_driven() {
        val cfg = AdaptationConfig.default()
        assertEquals(WeChatVersion.Channel.CN, cfg.channelForCode(3240L))
        assertEquals(WeChatVersion.Channel.PLAY, cfg.channelForCode(3022L))
        assertNull(cfg.channelForCode(99999L))
        assertTrue(cfg.isPlayDexMarker("foo/com/android/billingclient/bar"))
        assertFalse(cfg.isPlayDexMarker("com.tencent.mm.ui.LauncherUI"))
    }

    @Test
    fun class_rules_are_configurable_and_extensible() {
        val json = """
            {
              "primaryVersions": ["8.0.79", "8.0.81", "8.0.82"],
              "versionCodeChannels": {"3300": "CN"},
              "classRules": {
                "LAUNCHER_UI": {
                  "strings": ["MicroMsg.NewLauncherTag"],
                  "hints": ["com.example.NewLauncher"]
                }
              }
            }
        """.trimIndent()
        val cfg = AdaptationConfig.parse(json)
        assertTrue(cfg.isPrimary(8, 0, 82))
        assertEquals("CN", cfg.versionCodeChannels[3300L])
        assertEquals(listOf("MicroMsg.NewLauncherTag"), cfg.rule("LAUNCHER_UI")?.strings)
        assertEquals(listOf("com.example.NewLauncher"), cfg.rule("LAUNCHER_UI")?.hints)
        assertNotNull(cfg.rule("CHAT_FOOTER"))
    }

    @Test
    fun primary_label_comes_from_config() {
        val cfg = AdaptationConfig.parse("""{"primaryVersions":["8.0.81","8.0.82"]}""")
        assertEquals("微信 8.0.81 / 8.0.82（国服 / Play）", cfg.primaryLabel())
    }
}
