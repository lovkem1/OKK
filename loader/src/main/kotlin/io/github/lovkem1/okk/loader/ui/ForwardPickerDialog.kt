package io.github.lovkem1.okk.loader.ui

import android.app.Activity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Close
import io.github.lovkem1.okk.core.hooks.ChatTargetDirectory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 转发目标选择面板（模块 Compose 风格，与设置页共用 Card / Miuix 主题）。
 *
 * 由 core 的 `ForwardPickerBridge` 注入调用；数据来自 `ChatTargetDirectory`
 * （微信主库 rconversation 只读查询），查询在 IO 线程执行，不阻塞点击。
 */
object ForwardPickerDialog {
    fun show(activity: Activity, onPicked: (String) -> Unit) {
        ModuleComposeDialog.show(activity) { dismiss ->
            ForwardPickerContent(
                onPicked = { username ->
                    runCatching { dismiss() }
                    onPicked(username)
                },
                onDismiss = { runCatching { dismiss() } }
            )
        }
    }
}

@Composable
private fun ForwardPickerContent(
    onPicked: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var keyword by remember { mutableStateOf("") }
    var targets by remember { mutableStateOf<List<ChatTargetDirectory.Target>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        targets = withContext(Dispatchers.IO) {
            runCatching { ChatTargetDirectory.recent(80) }.getOrDefault(emptyList())
        }
        loading = false
    }

    val filtered = remember(keyword, targets) {
        val kw = keyword.trim()
        if (kw.isEmpty()) targets
        else targets.filter {
            it.title.contains(kw, ignoreCase = true) || it.username.contains(kw, ignoreCase = true)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 580.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "选择转发目标",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = MiuixTheme.colorScheme.onSurface
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = MaterialSymbols.Outlined.Close,
                            contentDescription = "关闭",
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                TextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))

                Text(
                    text = when {
                        loading -> "正在读取最近会话…"
                        filtered.isEmpty() && targets.isEmpty() -> "没有可选会话"
                        filtered.isEmpty() -> "没有匹配的会话"
                        else -> "共 ${filtered.size} 个会话"
                    },
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
                Spacer(Modifier.height(6.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                ) {
                    items(filtered, key = { it.username }) { target ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPicked(target.username) }
                                .padding(vertical = 10.dp, horizontal = 2.dp)
                        ) {
                            Text(
                                text = target.title,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MiuixTheme.colorScheme.onSurface
                            )
                            Text(
                                text = target.username,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                            )
                        }
                    }
                }
            }
        }
    }
}
