package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.ui.HomeworkPage
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import java.io.IOException
import kotlin.coroutines.coroutineContext

internal class HomeworkSync(
    private val load: () -> HomeworkCache?,
    private val save: suspend (HomeworkCache, () -> Boolean) -> Boolean,
) {
    sealed interface Result {
        class Success(val cache: HomeworkCache, val details: HomeworkDetails) : Result
        data class Partial(val diagnostic: SyncDiagnostic) : Result
        enum class Failure : Result { LOGIN_EXPIRED, SESSION_CHANGED, ACCESS_RESTRICTED, UNRECOGNIZED, NETWORK, STORAGE }
    }

    // With no WebView session (for example after an offline cold start), show the last local list.
    fun restore(account: String?): HomeworkCache? = load()?.takeIf { account == null || it.matches(account) }

    suspend fun refresh(
        account: String,
        stillCurrent: () -> Boolean,
        fetch: suspend () -> ChaoxingApi.Snapshot,
    ): Result {
        val context = coroutineContext
        context.ensureActive()
        if (!stillCurrent()) return Result.Failure.SESSION_CHANGED
        val snapshot = try {
            fetch()
        } catch (_: LoginRequired) {
            context.ensureActive()
            return if (stillCurrent()) Result.Failure.LOGIN_EXPIRED else Result.Failure.SESSION_CHANGED
        } catch (error: PartialSync) {
            context.ensureActive()
            return if (stillCurrent()) Result.Partial(error.diagnostic) else Result.Failure.SESSION_CHANGED
        } catch (error: HttpStatusFailure) {
            context.ensureActive()
            return when {
                !stillCurrent() -> Result.Failure.SESSION_CHANGED
                error.code == 403 || error.code == 429 -> Result.Failure.ACCESS_RESTRICTED
                else -> Result.Failure.NETWORK
            }
        } catch (_: UnrecognizedPage) {
            context.ensureActive()
            return if (stillCurrent()) Result.Failure.UNRECOGNIZED else Result.Failure.SESSION_CHANGED
        } catch (_: IOException) {
            context.ensureActive()
            return if (stillCurrent()) Result.Failure.NETWORK else Result.Failure.SESSION_CHANGED
        }
        context.ensureActive()
        if (!stillCurrent()) return Result.Failure.SESSION_CHANGED
        val updated = HomeworkCache.from(account, snapshot)
        val saved = save(updated) { context.isActive && stillCurrent() }
        context.ensureActive()
        if (!stillCurrent()) return Result.Failure.SESSION_CHANGED
        return if (saved) Result.Success(updated, HomeworkDetails.from(account, updated, snapshot)) else Result.Failure.STORAGE
    }
}

internal class HomeworkDetails private constructor(
    private val cache: HomeworkCache,
    private val targets: Map<String, String>,
    private val answers: Map<String, String>,
) {
    fun targetsFor(displayed: HomeworkCache?): Map<String, String> =
        if (displayed === cache) targets else emptyMap()

    fun answersFor(displayed: HomeworkCache?): Map<String, String> =
        if (displayed === cache) answers else emptyMap()

    /** 当前作业在内存中的答题页地址（站点自己给出）；随同一快照失效。 */
    fun answerFor(displayed: HomeworkCache?, id: String): String? =
        answersFor(displayed)[id]

    companion object {
        fun from(account: String, cache: HomeworkCache, snapshot: ChaoxingApi.Snapshot): HomeworkDetails {
            if (!cache.matches(account)) return HomeworkDetails(cache, emptyMap(), emptyMap())
            val ids = cache.tasks.mapNotNull { it.reminderId }.toSet()
            val live = snapshot.tasks.mapNotNull { task ->
                val id = HomeworkCache.reminderKey(account, task.key)
                val target = HomeworkPage.detailTarget(task.url)
                if (id in ids && target != null) Triple(id, target, task.answerUrl) else null
            }
            val targets = live.associate { (id, target, _) -> id to target }
            val answers = live.mapNotNull { (id, _, answer) ->
                answer.takeIf(HomeworkPage::isAnswerPage)?.let { id to it }
            }.toMap()
            return HomeworkDetails(cache, targets, answers)
        }
    }
}
