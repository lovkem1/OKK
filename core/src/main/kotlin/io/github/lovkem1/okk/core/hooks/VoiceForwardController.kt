package io.github.lovkem1.okk.core.hooks

import android.content.ContentValues
import android.content.Context
import android.util.Log
import java.io.File

/**
 * 语音转发：模块自行读取语音数据并构造写入一条新的语音消息，不调用微信原生转发。
 *
 * 覆盖会话内语音与收藏/接收语音（content 为 voicemsg XML）。
 * 写入走共享的 [MessageStorageBridge]（f9.Nb 会 doNotify → 列表重新 bind → 气泡样式重新应用）。
 * 文件失效、复制失败、目标会话无效都返回明确结果，不抛异常到宿主。
 */
object VoiceForwardController {
    private const val TAG = "OKK-VoiceForward"
    private const val VOICE_TYPE = 34
    private const val MIN_FILE_SIZE = 32L

    data class VoiceData(
        val shortName: String,
        val file: File?,
        val durationMs: Long,
        val msgType: Int,
        val content: String,
        val fromFavorite: Boolean,
        val talker: String
    )

    data class Result(val ok: Boolean, val reason: String)

    private val voiceLengthAttr = Regex("""voicelength\s*=\s*["'](\d+)["']""", RegexOption.IGNORE_CASE)
    private val plainVoiceContent = Regex("""^[^:]+:(\d+):\d+$""")

    /** 读取语音消息的路径/URI、时长、类型等数据。 */
    fun capture(context: Context, msg: Any?, talker: String): VoiceData? {
        if (msg == null) return null
        val type = (MessageStorageBridge.getField(msg, "field_type") as? Number)?.toInt()
            ?: runCatching {
                (msg.javaClass.methods.firstOrNull { it.name == "getType" && it.parameterTypes.isEmpty() }
                    ?.invoke(msg) as? Number)?.toInt()
            }.getOrNull() ?: return null
        val content = (MessageStorageBridge.getField(msg, "field_content") as? String)
            ?: strGetter(msg, "j")
        val imgPath = (MessageStorageBridge.getField(msg, "field_imgPath") as? String)
            ?: strGetter(msg, "u0")
        if (content.isBlank() && imgPath.isBlank()) return null
        val favorite = content.contains("voicemsg", ignoreCase = true) ||
            content.contains("<msg", ignoreCase = true) ||
            content.contains("voicelength", ignoreCase = true)
        // 会话内语音是 type=34；收藏/卡片语音可能落在 appmsg(49) 里，按 voicemsg 特征放行
        val voiceLike = type and 0xFFFF == VOICE_TYPE ||
            (favorite && voiceLengthAttr.containsMatchIn(content))
        if (!voiceLike) return null
        val durationMs = parseDurationMs(content)

        val short = normalizeShortName(imgPath)
        val file = if (short.isNotBlank()) locateVoiceFile(context, imgPath, short) else null
        return VoiceData(
            shortName = short,
            file = file,
            durationMs = durationMs,
            msgType = type and 0xFFFF,
            content = content,
            fromFavorite = favorite,
            talker = talker
        )
    }

    /** 会话内 / 收藏语音统一走：读数据 → 交给微信原生语音发送链路发给目标会话。 */
    fun forward(
        context: Context,
        classLoader: ClassLoader,
        target: String,
        data: VoiceData
    ): Result {
        if (!validTarget(target)) return Result(false, "目标会话无效")
        val src = data.file
            ?: return Result(false, "语音文件已失效（未找到本地文件或 URI 不可读）")
        if (!src.isFile || src.length() < MIN_FILE_SIZE) {
            return Result(false, "语音文件已失效（大小为 ${src.length()}）")
        }

        // 交给微信自己的「录音完成 → 发送」链路：短名由微信按目标会话生成，文件拷到微信
        // 算出的 voice2 路径，再由语音服务派发上传。模块不再手写消息行（见 VoiceNativeSender）。
        val durationMs = data.durationMs.coerceAtLeast(1000L).coerceAtMost(60_000L)
        xlog("forward start target=$target src=${src.name}/${src.length()}B dur=${durationMs}ms " +
            "short=${data.shortName} favorite=${data.fromFavorite}")
        val outcome = VoiceNativeSender.send(context, classLoader, target, src, durationMs)
        xlog("forward done ok=${outcome.ok} reason=${outcome.reason} target=$target " +
            "short=${outcome.shortName.ifBlank { data.shortName }} dur=${durationMs}ms")
        return Result(outcome.ok, if (outcome.ok) "已发送语音" else outcome.reason)

    }

    // ── 数据读取 ────────────────────────────────────────────────────────────

    private fun normalizeShortName(raw: String): String {
        val t = raw.trim()
        if (t.isBlank() || t.startsWith("content://", true)) return ""
        if (t.contains('/') || t.contains('\\')) return ""
        return t.removePrefix("msg_").removeSuffix(".amr")
    }

    /** 语音短名 → 本地文件；支持 content:// URI 与微信 voice2 目录。 */
    private fun locateVoiceFile(context: Context, raw: String, short: String): File? {
        if (raw.startsWith("content://", true)) {
            return runCatching {
                val out = File(context.cacheDir, "okk_voice_$short.amr")
                context.contentResolver.openInputStream(android.net.Uri.parse(raw))?.use { input ->
                    out.outputStream().use { output -> input.copyTo(output) }
                } ?: return null
                out.takeIf { it.isFile && it.length() >= MIN_FILE_SIZE }
            }.getOrNull()
        }
        val direct = File(raw)
        if (direct.isFile && direct.length() >= MIN_FILE_SIZE) return direct

        val candidates = listOf("msg_$short.amr", "$short.amr")
        val roots = listOfNotNull(
            runCatching { context.dataDir }.getOrNull(),
            runCatching { context.filesDir }.getOrNull(),
            File("/storage/emulated/0/Android/media/com.tencent.mm")
        ).distinctBy { it.absolutePath }
        for (root in roots) {
            val voice2 = findVoice2Dir(root) ?: continue
            val hit = findFile(voice2, candidates)
            if (hit != null) return hit
        }
        return null
    }

    internal fun findVoice2DirForTest(root: File): File? = findVoice2Dir(root)

    private fun findVoice2Dir(root: File): File? {
        if (!root.isDirectory) return null
        if (root.name == "voice2") return root
        val stack = ArrayDeque<File>()
        stack.add(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < 4000) {
            val dir = stack.removeFirst()
            visited++
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (c in children) {
                if (!c.isDirectory) continue
                if (c.name == "voice2") return c
                if (c.name.startsWith(".")) continue
                stack.addLast(c)
            }
        }
        return null
    }

    private fun findFile(root: File, names: List<String>): File? {
        val stack = ArrayDeque<File>()
        stack.add(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < 6000) {
            val dir = stack.removeFirst()
            visited++
            val children = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (c in children) {
                if (c.isFile && c.name in names && c.length() >= MIN_FILE_SIZE) return c
                if (c.isDirectory) stack.addLast(c)
            }
        }
        return null
    }

    /** 微信按短名计算出的语音完整路径（f71.d1 的 static (String)->info，info 的 String 字段含 voice2）。 */
    internal fun expectedVoicePath(classLoader: ClassLoader, short: String): File? {
        return runCatching {
            val d1 = io.github.lovkem1.okk.core.compat.DexClassNameResolver
                .resolve(classLoader, "VOICE_PATH") ?: return@runCatching null
            // 混淆名每版都变：候选 = 所有 static (String)->对象 的方法，优先旧锚点名 k
            val candidates = d1.declaredMethods.filter {
                java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0] == String::class.java &&
                    it.returnType != String::class.java &&
                    it.returnType != Void::class.javaPrimitiveType
            }.sortedBy { if (it.name == "k") 0 else 1 }
            for (m in candidates) {
                m.isAccessible = true
                val info = runCatching { m.invoke(null, short) }
                    .onFailure { xlog("expectedVoicePath invoke ${m.name} fail: ${it.message}") }
                    .getOrNull()
                if (info == null) {
                    xlog("expectedVoicePath ${m.name} -> null")
                    continue
                }
                val hit = extractVoice2Path(info)
                if (hit != null) return@runCatching hit
                xlog("expectedVoicePath ${m.name} fields=${dumpFields(info)}")
            }
            // 某些版本直接返回路径字符串
            for (m in d1.declaredMethods.filter {
                java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0] == String::class.java &&
                    it.returnType == String::class.java
            }) {
                m.isAccessible = true
                val v = runCatching { m.invoke(null, short) as? String }.getOrNull() ?: continue
                if (v.contains("voice2") && (v.contains('/') || v.contains('\\'))) {
                    return@runCatching File(v)
                }
            }
            xlog(
                "expectedVoicePath miss short=$short statics=" +
                    d1.declaredMethods.filter {
                        it.parameterTypes.size == 1 && it.parameterTypes[0] == String::class.java &&
                            java.lang.reflect.Modifier.isStatic(it.modifiers)
                    }.joinToString { "${it.name}->${it.returnType.simpleName}" }
            )
            null
        }.getOrNull()
    }

    private fun extractVoice2Path(info: Any?): File? {
        var c: Class<*>? = info?.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                f.isAccessible = true
                val v = runCatching { f.get(info) }.getOrNull()
                val path = when (v) {
                    is String -> v
                    is File -> v.absolutePath
                    else -> continue
                }
                if (path.contains("voice2") || path.endsWith(".amr")) {
                    return File(path)
                }
            }
            c = c.superclass
        }
        // 路径也可能是 c1 的无参 getter 现算的
        val cls = info?.javaClass ?: return null
        for (m in cls.declaredMethods.filter {
            it.parameterTypes.isEmpty() &&
                !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                (it.returnType == String::class.java || it.returnType == File::class.java)
        }) {
            m.isAccessible = true
            val v = runCatching { m.invoke(info) }.getOrNull()
            val mpath = when (v) {
                is String -> v
                is File -> v.absolutePath
                else -> continue
            }
            if (mpath.contains("voice2") || mpath.endsWith(".amr")) {
                return File(mpath)
            }
        }
        return null
    }

    private fun dumpFields(info: Any): String {
        val sb = StringBuilder()
        var c: Class<*>? = info.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (f.type != String::class.java && f.type != File::class.java) continue
                f.isAccessible = true
                val v = runCatching { f.get(info) }.getOrNull()?.toString().orEmpty()
                sb.append(f.name).append(':').append(f.type.simpleName).append('=')
                    .append(v.take(90)).append(' ')
            }
            c = c.superclass
        }
        return sb.toString()
    }

    private fun parseDurationMs(content: String): Long {
        plainVoiceContent.find(content)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { raw ->
            return if (raw > 120L) raw else raw * 1000L
        }
        voiceLengthAttr.find(content)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { raw ->
            return if (raw > 120L) raw else raw * 1000L
        }
        return 1000L
    }

    private fun validTarget(target: String): Boolean {
        val t = target.trim()
        if (t.isEmpty() || t.length > 128) return false
        if (t.equals("notifymessage", true)) return false
        if (t.startsWith("content://") || t.contains('/')) return false
        // 文件传输助手是用户指定的测试目标，明确放行
        if (t.equals("filehelper", true)) return true
        return t.endsWith("@chatroom") || t.endsWith("@im.chatroom") ||
            t.startsWith("wxid_") || t.matches(Regex("[a-zA-Z][\\w@.\\-]{2,80}"))
    }

    private fun strGetter(msg: Any, name: String): String = runCatching {
        val m = msg.javaClass.methods.firstOrNull {
            it.name == name && it.parameterTypes.isEmpty() && it.returnType == String::class.java
        } ?: return@runCatching ""
        (m.invoke(msg) as? String).orEmpty()
    }.getOrDefault("")

    private fun xlog(msg: String) {
        Log.i(TAG, msg)
        runCatching {
            io.github.lovkem1.okk.core.xposed.XposedBridge.log("[$TAG] $msg")
        }
    }
}
