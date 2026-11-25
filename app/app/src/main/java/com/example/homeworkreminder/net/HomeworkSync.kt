package com.example.homeworkreminder.net

import com.example.homeworkreminder.data.HomeworkCache
import java.io.IOException

internal class HomeworkSync(
    private val load: () -> HomeworkCache?,
    private val save: suspend (HomeworkCache) -> Boolean,
) {
    sealed interface Result {
        data class Success(val cache: HomeworkCache) : Result
        data class Partial(val diagnostic: SyncDiagnostic) : Result
        enum class Failure : Result { LOGIN_EXPIRED, UNRECOGNIZED, NETWORK, STORAGE }
    }

    // With no WebView session (for example after an offline cold start), show the last local list.
    fun restore(account: String?): HomeworkCache? = load()?.takeIf { account == null || it.matches(account) }

    suspend fun refresh(
        account: String,
        stillCurrent: () -> Boolean,
        fetch: suspend () -> ChaoxingApi.Snapshot,
    ): Result {
        val snapshot = try {
            fetch()
        } catch (_: LoginRequired) {
            return Result.Failure.LOGIN_EXPIRED
        } catch (error: PartialSync) {
            return Result.Partial(error.diagnostic)
        } catch (_: UnrecognizedPage) {
            return Result.Failure.UNRECOGNIZED
        } catch (_: IOException) {
            return Result.Failure.NETWORK
        }
        if (!stillCurrent()) return Result.Failure.LOGIN_EXPIRED
        val updated = HomeworkCache.from(account, snapshot)
        return if (save(updated)) Result.Success(updated) else Result.Failure.STORAGE
    }
}
