package io.github.lovkem1.okk.core.hooks

import android.app.Activity

/**
 * core → loader 的单向桥：弹出「转发目标选择面板」。
 *
 * core 不依赖 loader（也不带 Compose / 对话框基础设施），所以这里只留一个回调，
 * 由 loader 在功能安装时注入具体实现（与 `HomeDrawerBridge.openSettings` 同一套模式）。
 * 未注入时 [request] 返回 false，调用方回退到「转发到当前会话」的旧行为。
 */
object ForwardPickerBridge {
    /**
     * `(宿主 Activity, 选中回调) -> Unit`。回调参数是目标会话的 username
     * （如 `filehelper`、`12345678@chatroom`、`wxid_xxx`）。
     */
    @Volatile
    var showPicker: ((Activity, (String) -> Unit) -> Unit)? = null

    fun available(): Boolean = showPicker != null

    /** @return true 表示面板已弹出，会通过回调返回选择结果。 */
    fun request(activity: Activity, onPicked: (String) -> Unit): Boolean {
        val impl = showPicker ?: return false
        return runCatching {
            impl(activity, onPicked)
            true
        }.getOrElse {
            ModuleLog.e("[OKK-ForwardPicker] show failed: ${it.javaClass.simpleName}: ${it.message}")
            false
        }
    }
}
