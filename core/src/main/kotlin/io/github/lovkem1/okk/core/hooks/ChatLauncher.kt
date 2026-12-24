package io.github.lovkem1.okk.core.hooks

import android.app.Activity
import android.os.Bundle

/**
 * 从模块内部打开指定会话（用于「转发到其它会话」后把界面带到目标会话）。
 *
 * 微信 8.0.79 的入口是 `LauncherUI.startChatting(String, Bundle, boolean)`；
 * 只做反射调用，拿不到 LauncherUI 时返回 false，不影响主流程。
 */
object ChatLauncher {
    fun openTalker(talker: String): Boolean {
        if (talker.isBlank()) return false
        val act = runCatching {
            io.github.lovkem1.okk.core.hooks.plugins.ActivityUtils.getTopMostActivity(false)
        }.getOrNull() as? Activity ?: return false
        if (!act.javaClass.name.contains("LauncherUI")) return false
        val method = act.javaClass.methods.firstOrNull {
            it.name == "startChatting" &&
                it.parameterTypes.size == 3 &&
                it.parameterTypes[0] == String::class.java
        } ?: return false
        return runCatching {
            method.isAccessible = true
            method.invoke(act, talker, Bundle(), false)
            true
        }.getOrElse {
            ModuleLog.e("[OKK-ChatLauncher] open fail: ${it.javaClass.simpleName}: ${it.message}")
            false
        }
    }
}
