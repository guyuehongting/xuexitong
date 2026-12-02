package com.example.homeworkreminder.data

/**
 * 本机多账号槽位：只存展示所需的打码信息与会话 Cookie，不落密码。
 *
 * 编码沿用本目录「手写分隔符 + 转义」的落盘习惯（见 [AccountSlot.encode]），
 * 不引入 JSON 库；值里的分隔符、分号、等号、换行都转义，保证 encode/decode 往返稳定。
 */
internal data class AccountSlot(
    /** 学习通 `_uid`，仅用于本机区分账号，不对外展示完整值。 */
    val uid: String,
    /** 原始手机号或站点已打码的值，展示前一律再过一遍 [maskPhone]。 */
    val phone: String?,
    val name: String?,
    val school: String?,
    /** url -> "a=1; b=2" 的 Cookie 快照。 */
    val cookies: Map<String, String>,
    val savedAtMillis: Long,
) {
    fun encode(): String = listOf(
        escape(uid),
        escape(phone.orEmpty()),
        escape(name.orEmpty()),
        escape(school.orEmpty()),
        savedAtMillis.toString(),
        encodeCookies(cookies),
    ).joinToString(FIELD.toString())

    companion object {
        /** 单条槽位解码；null/空/字段数不符/时间戳非法都返回 null，绝不抛异常。 */
        fun decode(value: String?): AccountSlot? {
            val raw = value ?: return null
            if (raw.isEmpty()) return null
            val parts = splitKeepingEmpty(raw, FIELD)
            if (parts.size != 6) return null
            val uid = unescape(parts[0])?.takeIf { it.isNotBlank() } ?: return null
            val savedAt = parts[4].toLongOrNull() ?: return null
            val cookies = decodeCookies(parts[5]) ?: return null
            return AccountSlot(
                uid = uid,
                phone = unescape(parts[1])?.takeIf { it.isNotBlank() },
                name = unescape(parts[2])?.takeIf { it.isNotBlank() },
                school = unescape(parts[3])?.takeIf { it.isNotBlank() },
                cookies = cookies,
                savedAtMillis = savedAt,
            )
        }

        fun encodeSlots(slots: List<AccountSlot>): String =
            slots.joinToString(RECORD.toString()) { it.encode() }

        fun decodeSlots(value: String?): List<AccountSlot> {
            val raw = value ?: return emptyList()
            if (raw.isEmpty()) return emptyList()
            return splitKeepingEmpty(raw, RECORD).mapNotNull { decode(it) }
        }

        private fun encodeCookies(cookies: Map<String, String>): String =
            cookies.entries.joinToString(COOKIE_ENTRY.toString()) { (url, cookie) ->
                escape(url) + COOKIE_PAIR + escape(cookie)
            }

        private fun decodeCookies(raw: String): Map<String, String>? {
            if (raw.isEmpty()) return emptyMap()
            val result = LinkedHashMap<String, String>()
            for (entry in splitKeepingEmpty(raw, COOKIE_ENTRY)) {
                if (entry.isEmpty()) continue
                val index = entry.indexOf(COOKIE_PAIR)
                if (index < 0) return null
                val url = unescape(entry.substring(0, index)) ?: return null
                val cookie = unescape(entry.substring(index + 1)) ?: return null
                if (url.isBlank()) return null
                result[url] = cookie
            }
            return result
        }

        private fun escape(value: String): String {
            val special = value.any {
                it == '\\' || it == FIELD || it == RECORD || it == COOKIE_ENTRY || it == COOKIE_PAIR ||
                    it == '\n' || it == '\r'
            }
            if (!special) return value
            val sb = StringBuilder(value.length + 8)
            for (c in value) when (c) {
                '\\' -> sb.append("\\\\")
                FIELD -> sb.append("\\f")
                RECORD -> sb.append("\\e")
                COOKIE_ENTRY -> sb.append("\\d")
                COOKIE_PAIR -> sb.append("\\c")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                else -> sb.append(c)
            }
            return sb.toString()
        }

        /** 反解转义；末尾孤立反斜杠视为损坏，返回 null。未知转义按原字符容忍。 */
        private fun unescape(value: String): String? {
            if ('\\' !in value) return value
            val sb = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c != '\\') {
                    sb.append(c)
                    i += 1
                    continue
                }
                if (i + 1 >= value.length) return null
                when (value[i + 1]) {
                    '\\' -> sb.append('\\')
                    'f' -> sb.append(FIELD)
                    'e' -> sb.append(RECORD)
                    'd' -> sb.append(COOKIE_ENTRY)
                    'c' -> sb.append(COOKIE_PAIR)
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> sb.append(value[i + 1])
                }
                i += 2
            }
            return sb.toString()
        }

        /** 保留末尾空字段的分割（Kotlin 的 split 会丢掉尾部空串，这里不能丢）。 */
        private fun splitKeepingEmpty(text: String, separator: Char): List<String> {
            val out = ArrayList<String>()
            var start = 0
            for (i in text.indices) {
                if (text[i] == separator) {
                    out.add(text.substring(start, i))
                    start = i + 1
                }
            }
            out.add(text.substring(start))
            return out
        }

        private const val FIELD = '\u001F'
        private const val RECORD = '\u001E'
        private const val COOKIE_ENTRY = '\u001D'
        private const val COOKIE_PAIR = '\u001C'
    }
}

/**
 * 手机号打码，永不返回完整号码：
 * - 已含 `*` 的站点打码值原样返回；
 * - 11 位按「前 3 后 4」→ `138****8000`；
 * - 其它长度按「前 1/3 后 1/3」保守打码；
 * - 不足 7 位或含非数字返回 null。
 */
internal fun maskPhone(raw: String?): String? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null
    if ('*' in value) return value
    if (value.length < 7) return null
    if (!value.all { it.isDigit() }) return null
    if (value.length == 11) {
        return value.substring(0, 3) + "****" + value.substring(7)
    }
    val head = value.length / 3
    val tail = value.length / 3
    val stars = "*".repeat(value.length - head - tail)
    return value.substring(0, head) + stars + value.substring(value.length - tail)
}

/**
 * 账号展示名，优先级：打码手机号 → 姓名 → `账号 …` + uid 末 4 位。
 * 永不返回完整手机号或完整 uid；uid 不足 5 位时只显示「账号」。
 */
internal fun accountLabel(phone: String?, name: String?, uid: String?): String {
    maskPhone(phone)?.let { return it }
    name?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val id = uid?.trim().orEmpty()
    return if (id.length >= 5) "账号 …" + id.takeLast(4) else "账号"
}
