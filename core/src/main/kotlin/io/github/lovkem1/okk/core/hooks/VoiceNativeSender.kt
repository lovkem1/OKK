package io.github.lovkem1.okk.core.hooks

import android.content.Context
import android.util.Log
import java.io.File
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * 语音原生发送：把已有的语音文件交回微信自己的「录音完成 → 发送」链路，
 * 由微信负责写库、上传、刷新会话列表，模块不再手写消息行。
 *
 * 为什么要换掉手写行：构造 `e9` + 走消息库 insert 的路子在真机上会留下一整行全 0
 * （列没有真正落库），目标会话按列查不到这条语音，用户看到的就是「转发没反应」。
 * 原生链路是微信自己发语音时走的那条路，不存在这个问题。
 *
 * 步骤：
 *  1. 用微信自己的短名生成器按「目标会话 + amr_ 前缀」算语音短名——短名里带目标信息，
 *     模块自己编时间戳短名会让微信把语音算到别的会话目录下；
 *  2. 按短名取微信算出的 voice2 完整路径，把源语音文件拷过去；
 *  3. `VoiceLogic.setVoice(短名, 时长ms, 0, null)` 登记待发语音；
 *  4. 取 `SceneVoiceService` 实例并调 `run()`：它在服务自己的 looper 线程上派发发送任务。
 *     不能直接调 `startRecvAndSend`——在没有 Looper 的线程上它会因构造 Handler
 *     抛 `looper and serial is null!`，发送卡死转圈，只能重启微信。
 *
 * 目标成员按微信日志锚点解析（`MicroMsg.VoiceLogic` / `MicroMsg.SceneVoiceService`），
 * 不写死当前版本的混淆名；解析结果按 ClassLoader 缓存，失败不重复扫描。
 */
object VoiceNativeSender {
    private const val TAG = "OKK-VoiceNative"
    private const val NAME_PREFIX = "amr_"
    private const val MIN_FILE_SIZE = 32L
    private const val MAX_DURATION_MS = 60_000

    data class Outcome(val ok: Boolean, val reason: String, val shortName: String = "")

    private class Pipeline(
        val nameGen: Method,
        val setVoice: Method,
        val serviceGetter: Method?,
        val run: Method?,
        val startRecvAndSend: Method?,
        val amrFullPath: Method?
    )

    @Volatile
    private var pipeline: Pipeline? = null

    @Volatile
    private var pipelineLoader: ClassLoader? = null

    @Volatile
    private var resolveFailedFor: ClassLoader? = null

    /** 把 [src] 这条语音以微信原生方式发给 [target]。同步返回，实际上传由微信服务异步完成。 */
    fun send(
        context: Context,
        classLoader: ClassLoader,
        target: String,
        src: File,
        durationMs: Long
    ): Outcome {
        if (!src.isFile || src.length() < MIN_FILE_SIZE) {
            return Outcome(false, "语音文件不可读（${src.length()} 字节）")
        }
        val p = pipeline(context, classLoader)
            ?: return Outcome(false, "微信语音发送入口不可用（当前版本未适配）")

        val shortName = runCatching {
            p.nameGen.invoke(null, target, NAME_PREFIX) as? String
        }.onFailure { xlog("nameGen fail: ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()
        if (shortName.isNullOrBlank()) return Outcome(false, "语音短名生成失败")

        val dest = VoiceForwardController.expectedVoicePath(classLoader, shortName)
            ?: pathViaAmrMethod(p, shortName)
            ?: derivedVoicePath(context, shortName)
            ?: return Outcome(false, "无法定位微信语音目录")
        val copied = copyVoice(src, dest)
        if (!copied) return Outcome(false, "语音文件写入失败：${dest.name}")

        val duration = durationMs.coerceIn(1L, MAX_DURATION_MS.toLong()).toInt()
        val registered = invokeSetVoice(p.setVoice, shortName, duration)
        xlog("setVoice=$registered short=$shortName dur=${duration}ms dest=${dest.absolutePath}")

        val dispatched = dispatch(p)
        if (!dispatched) {
            return Outcome(false, "语音发送服务未启动", shortName)
        }
        if (!registered) {
            // setVoice 返回 false 时微信仍可能把已登记的语音发出去，不据此判失败，只留日志
            xlog("setVoice returned false but service dispatched short=$shortName")
        }
        return Outcome(true, "已发送语音", shortName)
    }

    // ── 自检 ────────────────────────────────────────────────────────────────

    /**
     * 启动时只解析一次管线并写日志，不再真发语音。
     *
     * 历史版本用 /sdcard/Download/okk_voice_send_test 标记触发真发验收：
     * 双开 user 999 与标记属主 user 0 不同，delete() 跨用户失败只返回 false，
     * 标记永久残留 → 每次微信进程启动都自动发一条语音到 filehelper（2026-12-22 现场）。
     * 现在标记仅作残留告警并尝试清理，绝不触发发送；真发只由用户点按转发触发。
     */
    fun selfTest(context: Context, classLoader: ClassLoader) {
        val p = pipeline(context, classLoader)
        if (p == null) {
            xlog("selfTest pipeline=UNRESOLVED")
            return
        }
        xlog("selfTest pipeline=ok setVoice=${p.setVoice.declaringClass.name} run=${p.run?.name} " +
            "serviceGetter=${p.serviceGetter?.name}")
        val flag = File(DEBUG_SEND_FLAG)
        if (!flag.isFile) return
        xlog("selfTest debug flag present (ignored): $flag")
        runCatching {
            // delete() 失败只返回 false、不抛异常；跨用户或权限不足时两条失败路径都要留日志。
            if (!flag.delete() && flag.exists()) {
                xlog("selfTest delete flag fail: path=$flag still exists (permission or cross-user)")
            }
        }.onFailure { xlog("selfTest delete flag fail: ${it.javaClass.simpleName}: ${it.message}") }
    }

    private const val DEBUG_SEND_FLAG = "/sdcard/Download/okk_voice_send_test"

    // ── 解析 ────────────────────────────────────────────────────────────────

    private fun pipeline(context: Context, classLoader: ClassLoader): Pipeline? {
        pipeline?.let { if (pipelineLoader === classLoader) return it }
        if (resolveFailedFor === classLoader) return null
        return runCatching { resolve(context, classLoader) }.onFailure {
            xlog("resolve fail: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull()?.also {
            pipeline = it
            pipelineLoader = classLoader
            resolveFailedFor = null
            xlog(
                "resolved setVoice=${it.setVoice.declaringClass.name}.${it.setVoice.name}/${it.setVoice.parameterTypes.size} " +
                    "nameGen=${it.nameGen.declaringClass.name}.${it.nameGen.name} " +
                    "run=${it.run?.name} startRecvAndSend=${it.startRecvAndSend?.name} " +
                    "serviceGetter=${it.serviceGetter?.name} amr=${it.amrFullPath?.name}"
            )
        } ?: run {
            resolveFailedFor = classLoader
            null
        }
    }

    private fun resolve(context: Context, classLoader: ClassLoader): Pipeline? {
        val support = io.github.lovkem1.okk.core.compat.DexKitSupport

        val voiceLogic = support.findClassByStrings(
            context, classLoader, null,
            "MicroMsg.VoiceLogic", "startRecord insert voicestg success"
        ) ?: return null

        val nameGen = voiceLogic.declaredMethods.firstOrNull { m ->
            Modifier.isStatic(m.modifiers) &&
                m.returnType == String::class.java &&
                m.parameterTypes.size == 2 &&
                m.parameterTypes.all { it == String::class.java }
        } ?: return null

        val setVoice = voiceLogic.declaredMethods.firstOrNull { m ->
            Modifier.isStatic(m.modifiers) &&
                m.returnType == Boolean::class.javaPrimitiveType &&
                m.parameterTypes.size in 4..5 &&
                m.parameterTypes[0] == String::class.java &&
                m.parameterTypes[1] == Int::class.javaPrimitiveType &&
                m.parameterTypes[2] == Int::class.javaPrimitiveType &&
                (m.parameterTypes.size == 4 || m.parameterTypes[4] == String::class.java)
        } ?: return null

        val startRecvAndSend = support.findMethodByStrings(
            context, classLoader, null,
            "MicroMsg.SceneVoiceService", "Start Recv[%s] :%s", "Start Send :"
        )
        val serviceClass = support.findClassByStrings(
            context, classLoader, null,
            "MicroMsg.SceneVoiceService", "//voicetrymore", "getVoiceService %s"
        )
        if (startRecvAndSend == null && serviceClass == null) return null

        val serviceType = startRecvAndSend?.declaringClass
        val serviceGetter = serviceClass?.declaredMethods?.firstOrNull { m ->
            Modifier.isStatic(m.modifiers) &&
                m.parameterTypes.isEmpty() &&
                (serviceType == null || m.returnType == serviceType)
        }
        val run = support.findMethodByStrings(
            context, classLoader, null,
            "MicroMsg.SceneVoiceService", "run() %s"
        )?.takeIf { it.parameterTypes.isEmpty() }

        if (serviceGetter == null && run == null) return null
        val amrFullPath = support.findMethodByStrings(
            context, classLoader, null,
            "getAmrFullPath cost: "
        )
        nameGen.isAccessible = true
        setVoice.isAccessible = true
        serviceGetter?.isAccessible = true
        run?.isAccessible = true
        startRecvAndSend?.isAccessible = true
        amrFullPath?.isAccessible = true
        return Pipeline(nameGen, setVoice, serviceGetter, run, startRecvAndSend, amrFullPath)
    }

    // ── 执行 ────────────────────────────────────────────────────────────────

    private fun invokeSetVoice(setVoice: Method, shortName: String, durationMs: Int): Boolean {
        return runCatching {
            val args = if (setVoice.parameterTypes.size == 5) {
                arrayOf<Any?>(shortName, durationMs, 0, null, "")
            } else {
                arrayOf<Any?>(shortName, durationMs, 0, null)
            }
            setVoice.invoke(null, *args) as? Boolean ?: false
        }.onFailure {
            xlog("setVoice fail: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(false)
    }

    private fun dispatch(p: Pipeline): Boolean {
        val service = p.serviceGetter?.let { getter ->
            runCatching { getter.invoke(null) }.onFailure {
                xlog("serviceGetter fail: ${it.javaClass.simpleName}: ${it.message}")
            }.getOrNull()
        }
        if (p.run != null && service != null) {
            return runCatching { p.run.invoke(service); true }.onFailure {
                xlog("run fail: ${it.javaClass.simpleName}: ${it.message}")
            }.getOrDefault(false)
        }
        val start = p.startRecvAndSend ?: return false
        val receiver = if (Modifier.isStatic(start.modifiers)) null else service
        if (receiver == null && !Modifier.isStatic(start.modifiers)) return false
        return runCatching { start.invoke(receiver, service); true }.onFailure {
            xlog("startRecvAndSend fail: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(false)
    }

    /**
     * 兜底：按微信 voice2 目录规则自算路径。
     * 规则已在真机 8 个样本上验证：目录 = MD5(短名) 前两个字节的小写十六进制，
     * 文件名 = "msg_" + 短名 + ".amr"（短名含 amr_ 前缀，不带 msg_）。
     */
    private fun derivedVoicePath(context: Context, shortName: String): File? {
        val digest = runCatching {
            java.security.MessageDigest.getInstance("MD5").digest(shortName.toByteArray())
        }.getOrNull() ?: return null
        val d1 = String.format("%02x", digest[0])
        val d2 = String.format("%02x", digest[1])
        val roots = listOfNotNull(
            runCatching { context.dataDir }.getOrNull(),
            runCatching { context.filesDir }.getOrNull()
        ).distinctBy { it.absolutePath }
        for (root in roots) {
            val voice2 = VoiceForwardController.findVoice2DirForTest(root) ?: continue
            val dest = File(voice2, "$d1/$d2/msg_$shortName.amr")
            xlog("derivedVoicePath=${dest.absolutePath} short=$shortName")
            return dest
        }
        xlog("derivedVoicePath miss: no voice2 dir under dataDir")
        return null
    }

    /** 短名→完整路径兜底：微信自己的 getAmrFullPath（(receiver, null, short, true) -> String）。 */
    private fun pathViaAmrMethod(p: Pipeline, short: String): File? {
        val m = p.amrFullPath ?: return null
        val isStatic = Modifier.isStatic(m.modifiers)
        val receiver = if (isStatic) {
            null
        } else {
            // 接收者必须是声明类自己的实例（SceneVoiceService 的 getter 返回别的类型会抛
            // IllegalArgumentException），所以只认声明类的静态无参 getter
            runCatching {
                val decl = m.declaringClass
                val g = decl.declaredMethods.firstOrNull { c ->
                    Modifier.isStatic(c.modifiers) && c.parameterTypes.isEmpty() && c.returnType == decl
                }
                if (g == null) {
                    xlog("amrFullPath decl=${decl.name} has no static getter: " +
                        decl.declaredMethods.filter { Modifier.isStatic(it.modifiers) && it.parameterTypes.isEmpty() }
                            .joinToString { "${it.name}->${it.returnType.name}" })
                    null
                } else {
                    g.isAccessible = true
                    g.invoke(null)
                }
            }.onFailure {
                xlog("amrFullPath receiver fail: ${it.javaClass.simpleName}: ${it.message}")
            }.getOrNull()
        }
        if (receiver == null && !isStatic) {
            xlog("amrFullPath no receiver decl=${m.declaringClass.name} params=${m.parameterTypes.size}")
            return null
        }
        return runCatching {
            val v = m.invoke(receiver, null, short, true) as? String
            xlog("amrFullPath=${v.orEmpty()} short=$short receiver=${receiver?.javaClass?.name ?: "static"}")
            if (v != null && (v.contains("voice2") || v.endsWith(".amr"))) File(v) else null
        }.onFailure {
            xlog("amrFullPath fail: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull()
    }

    private fun copyVoice(src: File, dest: File): Boolean {
        return runCatching {
            dest.parentFile?.mkdirs()
            src.inputStream().use { input -> dest.outputStream().use { output -> input.copyTo(output) } }
            dest.isFile && dest.length() >= MIN_FILE_SIZE
        }.onFailure {
            xlog("copy fail: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(false)
    }

    private fun xlog(msg: String) {
        Log.i(TAG, msg)
        runCatching {
            io.github.lovkem1.okk.core.xposed.XposedBridge.log("[$TAG] $msg")
        }
    }
}
