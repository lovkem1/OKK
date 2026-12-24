package io.github.lovkem1.okk.loader.ui

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import io.github.lovkem1.okk.core.hooks.ModuleLog
import io.github.lovkem1.okk.loader.ui.theme.OKKTheme

/**
 * 把一段 Compose 内容挂到一个独立的宿主 Dialog 上（微信 Activity 不是 androidx 的
 * LifecycleOwner / OnBackPressedDispatcherOwner，需要自己补 ViewTree 五件套）。
 *
 * 与 `OKKSettingsDialog` 用的是同一套做法，抽出来给「转发目标选择」等轻量弹层复用，
 * 保证新面板的视觉、主题（OKKTheme / Miuix）与模块设置页一致。
 */
object ModuleComposeDialog {

    fun show(
        activity: Activity,
        dismissOnOutside: Boolean = true,
        content: @Composable (dismiss: () -> Unit) -> Unit
    ): Dialog? {
        if (activity.isFinishing) return null
        val owner = ModuleDialogOwner {}
        lateinit var dialog: Dialog

        val root = ComposeView(activity).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setViewTreeOwners(this, owner)
            setContent {
                CompositionLocalProvider(
                    LocalOnBackPressedDispatcherOwner provides owner
                ) {
                    OKKTheme {
                        content { runCatching { dialog.dismiss() } }
                    }
                }
            }
        }

        dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar).apply {
            setContentView(root)
            setCanceledOnTouchOutside(dismissOnOutside)
            setOnDismissListener {
                runCatching { owner.destroy() }
                runCatching { (root.parent as? android.view.ViewGroup)?.removeView(root) }
            }
        }
        dialog.window?.let { w ->
            w.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            w.setDimAmount(0.35f)
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
        return runCatching {
            dialog.show()
            dialog
        }.onFailure {
            ModuleLog.e("[OKK-ComposeDialog] show failed: ${it.javaClass.simpleName}: ${it.message}")
            runCatching { owner.destroy() }
        }.getOrNull()
    }

    private fun setViewTreeOwners(view: View, owner: ModuleDialogOwner) {
        runCatching {
            Class.forName("androidx.savedstate.ViewTreeSavedStateRegistryOwner")
                .getMethod("set", View::class.java, SavedStateRegistryOwner::class.java)
                .invoke(null, view, owner)
        }
        runCatching {
            Class.forName("androidx.lifecycle.ViewTreeLifecycleOwner")
                .getMethod("set", View::class.java, LifecycleOwner::class.java)
                .invoke(null, view, owner)
        }
        runCatching {
            Class.forName("androidx.lifecycle.ViewTreeViewModelStoreOwner")
                .getMethod("set", View::class.java, ViewModelStoreOwner::class.java)
                .invoke(null, view, owner)
        }
        runCatching {
            Class.forName("androidx.activity.ViewTreeOnBackPressedDispatcherOwner")
                .getMethod("set", View::class.java, OnBackPressedDispatcherOwner::class.java)
                .invoke(null, view, owner)
        }
    }

    private class ModuleDialogOwner(
        onFallbackBack: () -> Unit
    ) : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner, OnBackPressedDispatcherOwner {
        private val controller = SavedStateRegistryController.create(this)
        private val registry = LifecycleRegistry(this)
        private val store = ViewModelStore()
        private val backDispatcher = OnBackPressedDispatcher { onFallbackBack() }

        init {
            controller.performAttach()
            controller.performRestore(null as Bundle?)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        override val lifecycle: Lifecycle get() = registry
        override val viewModelStore: ViewModelStore get() = store
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry
        override val onBackPressedDispatcher: OnBackPressedDispatcher get() = backDispatcher

        fun destroy() {
            runCatching {
                registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
                store.clear()
            }
        }
    }
}
