package io.github.lovkem1.okk.core.compat

import android.content.Context
import android.util.Log
import io.github.lovkem1.okk.core.xposed.XposedBridge
import org.luckypray.dexkit.DexKitBridge

/**
 * 基于可配置规则 + DexKit 类名识别的解析器。
 *
 * 识别顺序：共享缓存 → DexKit 特征字符串命中的类（按配置候选名打分）→ 配置候选名反射兜底。
 * 识别结果按微信 versionCode 写入 [DexKitCache]，与其他功能共享同一份缓存与 bridge，
 * 不新增 DexKit 扫描，也不把任何单一混淆类名写死为唯一路径。
 */
object DexClassNameResolver {
    private const val TAG = "OKK-ClassResolve"

    /** 供 [WeChatClassNames] 在纯静态上下文（无 Context）读取最近一次识别结果。 */
    @Volatile private var lastResolved: Map<String, String> = emptyMap()

    fun resolve(
        context: Context,
        classLoader: ClassLoader,
        key: String,
        bridge: DexKitBridge? = null
    ): Class<*>? {
        val cfg = AdaptationConfig.load(context)
        val rule = cfg.rule(key) ?: return null
        val ver = WeChatVersion.resolve(context)
        val cacheKey = "clsRule:${ver.versionCode}:$key"

        DexKitCache.get(context, cacheKey)?.let { cached ->
            if (cached == "NULL") return null
            ReflectCompat.findClass(cached, classLoader)?.let { return it }
        }

        val found = resolveWithBridge(context, classLoader, rule, bridge)
            ?: rule.hints.asSequence()
                .mapNotNull { ReflectCompat.findClass(it, classLoader) }
                .firstOrNull { matchesRequireFields(it, rule) }

        val name = found?.name
        if (name != null) {
            DexKitCache.putNullable(context, cacheKey, name)
            lastResolved = lastResolved + (key to name)
        }
        return found
    }

    fun resolveName(context: Context, classLoader: ClassLoader, key: String): String? =
        resolve(context, classLoader, key)?.name

    /**
     * Hook 期轻量解析：复用共享缓存中已由 DexKit 识别出的类名，
     * 未命中时仅按配置有序候选 + 字段校验，不触发新的 DexKit 扫描。
     */
    fun resolve(classLoader: ClassLoader, key: String): Class<*>? {
        val context = DexKitSupport.appContext
        val rule = AdaptationConfig.load(context).rule(key) ?: return null
        val ver = WeChatVersion.current()
        val cacheKey = if (ver != null) "clsRule:${ver.versionCode}:$key" else null
        if (context != null && cacheKey != null) {
            DexKitCache.get(context, cacheKey)?.let { cached ->
                if (cached != "NULL") ReflectCompat.findClass(cached, classLoader)?.let { return it }
            }
        }
        val found = rule.hints.asSequence()
            .mapNotNull { ReflectCompat.findClass(it, classLoader) }
            .firstOrNull { matchesRequireFields(it, rule) }
        if (found != null) {
            lastResolved = lastResolved + (key to found.name)
            if (context != null && cacheKey != null) DexKitCache.putNullable(context, cacheKey, found.name)
        }
        return found
    }

    /** 探针阶段复用已持有的 bridge，避免重复获取；无 bridge 时仍可用配置候选名兜底。 */
    fun resolveFromProbe(ctx: ProbeContext, key: String): Class<*>? =
        resolve(ctx.appContext, ctx.classLoader, key, ctx.bridge)

    /** 最近一次按 DexKit 规则识别出的类名（供 WeChatClassNames 静态属性优先读取）。 */
    fun recognized(key: String): String? = lastResolved[key]

    private fun resolveWithBridge(
        context: Context,
        classLoader: ClassLoader,
        rule: ClassIdentifyRule,
        bridge: DexKitBridge?
    ): Class<*>? {
        val b = bridge ?: DexKitSupport.withBridge(context, classLoader, null) { it } ?: return null
        val candidates = LinkedHashSet<String>()
        for (s in rule.strings) {
            val hits = runCatching {
                b.findClass { matcher { usingStrings(s) } }.mapNotNull { it.name }
            }.getOrDefault(emptyList())
            candidates.addAll(hits)
        }
        for (s in rule.methodStrings) {
            val hits = runCatching {
                b.findMethod { matcher { usingStrings(s) } }.mapNotNull { it.className }
            }.getOrDefault(emptyList())
            candidates.addAll(hits)
        }
        if (candidates.isEmpty()) return null
        val normalized = candidates.mapNotNull { normalize(it) }.distinct()
        // 配置候选名只用于给 DexKit 命中的类排序；strictHints=true 时避免锚点被多类共用而误选
        val exact = normalized.filter { n -> rule.hints.any { h -> n.equals(h, true) } }
        val simple = normalized.filter { n -> rule.hints.any { h -> n.endsWith(h.substringAfterLast('.'), true) } }
        val ordered = (exact + simple + if (rule.strictHints) emptyList() else normalized).distinct()
        for (n in ordered) {
            val c = ReflectCompat.findClass(n, classLoader) ?: continue
            if (matchesRequireFields(c, rule)) return c
        }
        return null
    }

    private fun matchesRequireFields(c: Class<*>, rule: ClassIdentifyRule): Boolean {
        if (rule.requireFields.isEmpty()) return true
        return rule.requireFields.all { name ->
            ReflectCompat.hierarchy(c).any { k ->
                runCatching { k.getDeclaredField(name) }.isSuccess
            }
        }
    }

    private fun normalize(raw: String): String? {
        val name = raw.removePrefix("L").removeSuffix(";").replace('/', '.')
        return name.takeIf { it.contains('.') && !it.contains('$') }
    }

    private fun xlog(msg: String) {
        Log.i(TAG, msg)
        runCatching { XposedBridge.log("[$TAG] $msg") }
    }
}
