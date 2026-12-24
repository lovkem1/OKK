package io.github.lovkem1.okk.core.hooks

import android.database.Cursor

/**
 * 转发目标会话目录：给「自建转发选择面板」提供最近会话列表。
 *
 * 数据直接来自微信主库 `rconversation`（会话表）联 `rcontact`（联系人表）取备注/昵称，
 * 与 `CloseFriendStore` 已有的 JOIN 写法保持一致，不新增 DexKit 扫描、也不依赖 UI 层。
 * 查询只读，失败时返回空列表（面板显示「没有可选会话」，不影响其它功能）。
 */
object ChatTargetDirectory {
    private const val TAG = "OKK-ChatTargets"

    /** 不适合作为转发目标的系统会话（文件传输助手 filehelper 保留，用户会用它测试）。 */
    private val EXCLUDED = setOf(
        "officialaccounts", "brandsessionholder", "fmessage", "medianote",
        "floatbottle", "newsapp", "notifymessage", "weibo", "qqmail",
        "tmessage", "qmessage", "weixin", "mphelper", "voicevoipapp",
        "voipapp", "exmail_tool", "shakeapp", "blogapp", "masssendapp",
        "feedsapp", "helper_entry", "opencustomservice"
    )

    data class Target(val username: String, val title: String)

    fun recent(limit: Int = 60): List<Target> {
        val db = runCatching { ContactDisplayNames.getCurrentMainDb() }.getOrNull() ?: return emptyList()
        val lim = limit.coerceIn(1, 200)
        val sql = "SELECT c.username AS username, " +
            "IFNULL(NULLIF(r.conRemark,''), IFNULL(NULLIF(r.nickname,''), c.username)) AS title, " +
            "IFNULL(c.conversationTime,0) AS t " +
            "FROM rconversation c LEFT JOIN rcontact r ON c.username = r.username " +
            "ORDER BY IFNULL(c.conversationTime,0) DESC LIMIT $lim"
        val cursor = runCatching { rawQuery(db, sql) }.getOrNull() as? Cursor ?: return emptyList()
        val out = ArrayList<Target>(lim)
        try {
            val iUser = cursor.getColumnIndex("username")
            val iTitle = cursor.getColumnIndex("title")
            if (iUser < 0) return emptyList()
            while (cursor.moveToNext()) {
                val user = runCatching { cursor.getString(iUser) }.getOrNull()?.trim().orEmpty()
                if (user.isEmpty() || user in EXCLUDED || user.startsWith("gh_")) continue
                if (out.any { it.username == user }) continue
                val title = if (iTitle >= 0) {
                    runCatching { cursor.getString(iTitle) }.getOrNull()?.trim().orEmpty()
                } else ""
                out.add(Target(user, title.ifEmpty { displayFallback(user) }))
            }
        } catch (t: Throwable) {
            ModuleLog.e("[$TAG] read failed: ${t.message}")
        } finally {
            runCatching { cursor.close() }
        }
        return out
    }

    /** 没有备注/昵称时退化成可读名字：群聊显示「群聊 xxxx」，其余直接用 username。 */
    private fun displayFallback(username: String): String = when {
        username.endsWith("@chatroom") -> "群聊 ${username.substringBefore('@').take(6)}"
        username == "filehelper" -> "文件传输助手"
        username.startsWith("wxid_") -> "微信联系人 ${username.takeLast(4)}"
        else -> username
    }

    /** 反射调用 db 的 rawQuery（WCDB 的 Cursor 兼容 android.database.Cursor）。 */
    private fun rawQuery(db: Any, sql: String, args: Array<String> = emptyArray()): Any? {
        val methods = db.javaClass.methods
            .filter { it.name == "rawQuery" }
            .sortedBy { it.parameterTypes.size }
        for (m in methods) {
            val ok = runCatching {
                m.isAccessible = true
                when (m.parameterTypes.size) {
                    2 -> m.invoke(db, sql, args)
                    else -> m.invoke(db, sql, args, null)
                }
            }.getOrNull() ?: continue
            return ok
        }
        return null
    }

    /**
     * 会话在微信消息表里的 `talkerId`（= rcontact.rowid）。
     *
     * 模块自己构造消息写入时如果 `field_talkerId` 留 0，消息虽然进了 message 表，
     * 但微信按 talkerId 查会话消息，打开目标会话就看不到这条「转发」过去的消息。
     */
    fun talkerId(username: String): Long {
        if (username.isBlank()) return 0L
        val db = runCatching { ContactDisplayNames.getCurrentMainDb() }.getOrNull() ?: return 0L
        val cursor = runCatching {
            rawQuery(db, "SELECT rowid FROM rcontact WHERE username = ?", arrayOf(username))
        }.getOrNull() as? Cursor ?: return 0L
        return try {
            if (cursor.moveToFirst()) runCatching { cursor.getLong(0) }.getOrDefault(0L) else 0L
        } catch (t: Throwable) {
            0L
        } finally {
            runCatching { cursor.close() }
        }
    }

    /** 校验写入结果：目标会话里是否真的存在这条消息（诊断用）。 */
    fun messageExists(talker: String, msgId: Long): Boolean {
        if (talker.isBlank() || msgId <= 0L) return false
        val db = runCatching { ContactDisplayNames.getCurrentMainDb() }.getOrNull() ?: return false
        val cursor = runCatching {
            rawQuery(
                db,
                "SELECT count(*) FROM message WHERE talker = ? AND msgId = ?",
                arrayOf(talker, msgId.toString())
            )
        }.getOrNull() as? Cursor ?: return false
        return try {
            cursor.moveToFirst() && runCatching { cursor.getInt(0) }.getOrDefault(0) > 0
        } catch (t: Throwable) {
            false
        } finally {
            runCatching { cursor.close() }
        }
    }

    /**
     * 诊断：把刚写入的那一行微信实际会读到的关键列打出来（type/status/isSend/lvbuffer 长度）。
     * 微信消息的「能不能显示」和 lvbuffer 强相关，留这条日志便于下次定位。
     */
    fun rowDiag(talker: String, msgId: Long): String {
        if (talker.isBlank() || msgId <= 0L) return "n/a"
        val db = runCatching { ContactDisplayNames.getCurrentMainDb() }.getOrNull() ?: return "no-db"
        val sql = "SELECT type, status, isSend, createTime, length(lvbuffer), talkerId " +
            "FROM message WHERE talker = ? AND msgId = ? LIMIT 1"
        val cursor = runCatching { rawQuery(db, sql, arrayOf(talker, msgId.toString())) }
            .getOrNull() as? Cursor ?: return "query-fail"
        return try {
            if (!cursor.moveToFirst()) "missing"
            else buildString {
                append("type=").append(cursor.getInt(0))
                append(" status=").append(cursor.getInt(1))
                append(" isSend=").append(cursor.getInt(2))
                append(" createTime=").append(cursor.getLong(3))
                append(" lvbufferLen=").append(cursor.getInt(4))
                append(" talkerId=").append(cursor.getLong(5))
            }
        } catch (t: Throwable) {
            "read-fail:${t.message}"
        } finally {
            runCatching { cursor.close() }
        }
    }
}
