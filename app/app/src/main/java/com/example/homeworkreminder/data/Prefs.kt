package com.example.homeworkreminder.data

import android.content.Context
import android.content.SharedPreferences
import com.example.homeworkreminder.net.AccountProfile

/** 本机作业摘要。登录会话由 WebView 管理。 */
class Prefs private constructor(context: Context) {

    private val sp: SharedPreferences =
        context.getSharedPreferences("hw_prefs", Context.MODE_PRIVATE)

    private fun submittedMarksKey(owner: String) = "hw_submitted_marks_v1_$owner"

    internal fun submittedMarks(owner: String): List<SubmittedMark> =
        SubmittedMarkTable.decode(sp.getString(submittedMarksKey(owner), null))
            ?.takeIf { it.owner == owner }?.marks.orEmpty()

    internal fun saveSubmittedMarks(table: SubmittedMarkTable): Boolean =
        sp.edit().putString(submittedMarksKey(table.owner), table.encode()).commit()

    init {
        // 删除旧回退路径可能留下的字段，不读出或迁移它。
        if (sp.contains(LEGACY_COOKIE_KEY)) sp.edit().remove(LEGACY_COOKIE_KEY).apply()
    }

    @Synchronized
    internal fun homeworkCache(): HomeworkCache? =
        HomeworkCache.decode(sp.getString(KEY_HTML_HOMEWORK_CACHE, null))
            ?: HomeworkCache.decode(sp.getString(KEY_HOMEWORK_CACHE, null))

    @Synchronized
    internal fun saveHtmlHomeworkCache(cache: HomeworkCache, stillCurrent: () -> Boolean): Boolean =
        saveSnapshot(KEY_HTML_HOMEWORK_CACHE, cache.encode(), stillCurrent)

    private fun noticeKey(owner: String, source: String) = "notice_inbox_v1_${owner}_$source"

    @Synchronized
    internal fun noticeSnapshot(owner: String, source: String): NoticeSnapshot? =
        NoticeSnapshot.decode(sp.getString(noticeKey(owner, source), null))

    @Synchronized
    internal fun demoNoticeReadKeys(): Set<String> = sp.getStringSet(KEY_DEMO_NOTICE_READ, null).orEmpty().toSet()

    @Synchronized
    internal fun markDemoNoticeRead(key: String): Boolean {
        val previous = demoNoticeReadKeys()
        if (sp.edit().putStringSet(KEY_DEMO_NOTICE_READ, previous + key).commit()) return true
        sp.edit().putStringSet(KEY_DEMO_NOTICE_READ, previous).commit()
        return false
    }

    @Synchronized
    internal fun saveNoticeSnapshot(
        owner: String, source: String, snapshot: NoticeSnapshot, stillCurrent: () -> Boolean,
    ): Boolean = saveSnapshot(noticeKey(owner, source), snapshot.encode(), stillCurrent)

    @Synchronized
    internal fun clearNoticeSnapshots(owner: String): Boolean {
        val editor = sp.edit()
        for (key in sp.all.keys.filter { it.startsWith(noticeKey(owner, "")) }) editor.remove(key)
        return editor.commit()
    }

    private fun saveSnapshot(key: String, updated: String, stillCurrent: () -> Boolean): Boolean {
        val previous = sp.getString(key, null)
        if (!stillCurrent()) return false
        if (sp.edit().putString(key, updated).commit() && stillCurrent()) return true
        // Also undo the in-memory write after a failed commit or an invalidated session.
        sp.edit().putString(key, previous).commit()
        return false
    }

    @Synchronized
    internal fun homeworkDotEnabled(): Boolean = sp.getBoolean(KEY_HOMEWORK_DOT, false)

    @Synchronized
    internal fun setHomeworkDotEnabled(enabled: Boolean): Boolean {
        val previous = homeworkDotEnabled()
        if (sp.edit().putBoolean(KEY_HOMEWORK_DOT, enabled).commit()) return true
        sp.edit().putBoolean(KEY_HOMEWORK_DOT, previous).commit()
        return false
    }

    @Synchronized
    internal fun autoSyncOnLaunch(): Boolean = sp.getBoolean(KEY_AUTO_SYNC_ON_LAUNCH, true)

    @Synchronized
    internal fun setAutoSyncOnLaunch(enabled: Boolean): Boolean {
        val previous = autoSyncOnLaunch()
        if (sp.edit().putBoolean(KEY_AUTO_SYNC_ON_LAUNCH, enabled).commit()) return true
        sp.edit().putBoolean(KEY_AUTO_SYNC_ON_LAUNCH, previous).commit()
        return false
    }

    @Synchronized
    internal fun motionEnabled(): Boolean = sp.getBoolean(KEY_MOTION_ENABLED, true)

    @Synchronized
    internal fun noticeAlertsEnabled(): Boolean = sp.getBoolean("notice_alerts_enabled", true)

    @Synchronized
    internal fun setNoticeAlertsEnabled(enabled: Boolean): Boolean {
        val previous = noticeAlertsEnabled()
        if (sp.edit().putBoolean("notice_alerts_enabled", enabled).commit()) return true
        sp.edit().putBoolean("notice_alerts_enabled", previous).commit()
        return false
    }

    // 系统授权框对同一个应用只弹一次：问过之后再 launch 不会有任何界面，只能改走设置引导。
    @Synchronized
    internal fun notificationPromptRequested(): Boolean = sp.getBoolean(KEY_NOTIFICATION_PROMPT_REQUESTED, false)

    @Synchronized
    internal fun setNotificationPromptRequested(requested: Boolean): Boolean {
        val previous = notificationPromptRequested()
        if (sp.edit().putBoolean(KEY_NOTIFICATION_PROMPT_REQUESTED, requested).commit()) return true
        sp.edit().putBoolean(KEY_NOTIFICATION_PROMPT_REQUESTED, previous).commit()
        return false
    }

    internal fun widgetShowClasses(): Boolean = sp.getBoolean("widget_show_classes", true)
    internal fun setWidgetShowClasses(enabled: Boolean) = sp.edit().putBoolean("widget_show_classes", enabled).apply()

    internal fun widgetShowHomework(): Boolean = sp.getBoolean("widget_show_homework", true)
    internal fun setWidgetShowHomework(enabled: Boolean) = sp.edit().putBoolean("widget_show_homework", enabled).apply()

    internal fun widgetShowNotice(): Boolean = sp.getBoolean("widget_show_notice", true)
    internal fun setWidgetShowNotice(enabled: Boolean) = sp.edit().putBoolean("widget_show_notice", enabled).apply()

    internal fun widgetShowExam(): Boolean = sp.getBoolean("widget_show_exam", true)
    internal fun setWidgetShowExam(enabled: Boolean) = sp.edit().putBoolean("widget_show_exam", enabled).apply()

    @Synchronized
    internal fun liveUpdateEnabled(): Boolean = sp.getBoolean("live_update_enabled", false)

    @Synchronized
    internal fun setLiveUpdateEnabled(enabled: Boolean): Boolean {
        val previous = liveUpdateEnabled()
        if (sp.edit().putBoolean("live_update_enabled", enabled).commit()) return true
        sp.edit().putBoolean("live_update_enabled", previous).commit()
        return false
    }

    @Synchronized
    internal fun setMotionEnabled(enabled: Boolean): Boolean {
        val previous = motionEnabled()
        if (sp.edit().putBoolean(KEY_MOTION_ENABLED, enabled).commit()) return true
        sp.edit().putBoolean(KEY_MOTION_ENABLED, previous).commit()
        return false
    }

    @Synchronized
    internal fun clickedHomeworkDots(account: String): Set<String> =
        HomeworkDot.storedKeys(sp.getStringSet(HomeworkDot.storageKey(account), null).orEmpty())

    @Synchronized
    internal fun markHomeworkDotsClicked(
        account: String, clicked: Map<String, Long>, now: Long, stillCurrent: () -> Boolean,
    ): Boolean {
        val key = HomeworkDot.storageKey(account)
        val previous = sp.getStringSet(key, null)?.toSet()
        if (!stillCurrent()) return false
        // Recover deadlines for old hash-only records when the matching snapshot still has them.
        val legacy = previous.orEmpty().filterNot { ':' in it }.toSet()
        val legacyDeadlines = if (legacy.isEmpty()) emptyMap() else
            homeworkCache()?.takeIf { it.matches(account) }?.tasks.orEmpty().mapNotNull { task ->
                val id = task.reminderId ?: return@mapNotNull null
                val hash = HomeworkDot.clickedKey(account, id, task.deadline)
                if (hash in legacy) hash to task.deadline else null
            }.toMap()
        val updated = HomeworkDot.updateRecords(previous.orEmpty(), clicked, now, legacyDeadlines)
        if (sp.edit().putStringSet(key, updated).commit() && stillCurrent()) return true
        sp.edit().putStringSet(key, previous).commit()
        return false
    }

    /** 本机保存的账号槽位，按写入顺序返回；无记录或数据损坏时为空列表。 */
    @Synchronized
    internal fun accountSlots(): List<AccountSlot> =
        AccountSlot.decodeSlots(sp.getString(KEY_ACCOUNT_SLOTS, null))

    /** 新增或按 uid 覆盖一条槽位；commit 失败或不满足 stillCurrent 时回滚并返回 false。 */
    @Synchronized
    internal fun saveAccountSlot(slot: AccountSlot, stillCurrent: () -> Boolean): Boolean {
        val previous = sp.getString(KEY_ACCOUNT_SLOTS, null)
        val existing = AccountSlot.decodeSlots(previous)
        val index = existing.indexOfFirst { it.uid == slot.uid }
        val updated = if (index >= 0) existing.toMutableList().also { it[index] = slot } else existing + slot
        return saveSlots(AccountSlot.encodeSlots(updated), previous, stillCurrent)
    }

    /** 按 uid 删除一条槽位；uid 不存在时视为已达成目标（幂等成功）。 */
    @Synchronized
    internal fun removeAccountSlot(uid: String): Boolean {
        val previous = sp.getString(KEY_ACCOUNT_SLOTS, null)
        val existing = AccountSlot.decodeSlots(previous)
        if (existing.none { it.uid == uid }) return true
        val updated = existing.filterNot { it.uid == uid }
        return saveSlots(AccountSlot.encodeSlots(updated), previous) { true }
    }

    private fun saveSlots(encoded: String, previous: String?, stillCurrent: () -> Boolean): Boolean {
        if (!stillCurrent()) return false
        if (sp.edit().putString(KEY_ACCOUNT_SLOTS, encoded).commit() && stillCurrent()) return true
        sp.edit().putString(KEY_ACCOUNT_SLOTS, previous).commit()
        return false
    }

    @Synchronized
    internal fun clearHomeworkCache(): Boolean {
        val html = sp.getString(KEY_HTML_HOMEWORK_CACHE, null)
        val legacy = sp.getString(KEY_HOMEWORK_CACHE, null)
        if (sp.edit().remove(KEY_HTML_HOMEWORK_CACHE).remove(KEY_HOMEWORK_CACHE).commit()) return true
        sp.edit().putString(KEY_HTML_HOMEWORK_CACHE, html).putString(KEY_HOMEWORK_CACHE, legacy).commit()
        return false
    }

    @Synchronized
    internal fun clearClickedHomeworkDots(account: String): Boolean {
        val key = HomeworkDot.storageKey(account)
        val previous = sp.getStringSet(key, null)?.toSet()
        if (sp.edit().remove(key).commit()) return true
        sp.edit().putStringSet(key, previous).commit()
        return false
    }

    private fun profileKey(uid: String) = "account_profile_${HomeworkCache.ownerKey(uid)}"

    @Synchronized
    internal fun cachedAccountProfile(uid: String): AccountProfile? =
        AccountSlot.decode(sp.getString(profileKey(uid), null))?.let { AccountProfile(it.phone, it.name, it.school) }

    @Synchronized
    internal fun saveAccountProfile(slot: AccountSlot): Boolean {
        val key = profileKey(slot.uid)
        val previous = sp.getString(key, null)
        if (sp.edit().putString(key, slot.copy(cookies = emptyMap()).encode()).commit()) return true
        sp.edit().putString(key, previous).commit()
        return false
    }

    @Synchronized
    internal fun clearAccountProfile(uid: String): Boolean {
        val key = profileKey(uid)
        val previous = sp.getString(key, null)
        if (sp.edit().remove(key).commit()) return true
        sp.edit().putString(key, previous).commit()
        return false
    }

    companion object {
        private const val KEY_AUTO_SYNC_ON_LAUNCH = "auto_sync_on_launch"
        private const val KEY_HOMEWORK_DOT = "homework_dot_enabled"
        private const val KEY_MOTION_ENABLED = "motion_enabled"
        private const val KEY_NOTIFICATION_PROMPT_REQUESTED = "notification_prompt_requested"
        private const val LEGACY_COOKIE_KEY = "cookie"
        private const val KEY_HOMEWORK_CACHE = "homework_snapshot"
        private const val KEY_HTML_HOMEWORK_CACHE = "homework_snapshot_html_v1"
        private const val KEY_ACCOUNT_SLOTS = "account_slots_v1"
        private const val KEY_DEMO_NOTICE_READ = "demo_notice_read"

        @Volatile
        private var instance: Prefs? = null

        fun get(context: Context): Prefs =
            instance ?: synchronized(this) {
                instance ?: Prefs(context.applicationContext).also { instance = it }
            }
    }
}
