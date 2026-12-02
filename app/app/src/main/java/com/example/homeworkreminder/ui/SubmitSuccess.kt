package com.example.homeworkreminder.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal class SubmitOutcomeGate {
    private var completed = false

    fun consume(message: String, token: String): SubmitOutcome? {
        if (completed) return null
        return when (message) {
            "PROFER_PROBE:SUBMIT_FAIL:$token" -> SubmitOutcome.FAILURE
            "PROFER_PROBE:SUBMIT_OK:$token" -> SubmitOutcome.SUCCESS.also { completed = true }
            else -> null
        }
    }
}

internal enum class SubmitOutcome { SUCCESS, FAILURE }

internal object SubmitSuccessSignal {
    private val pending = mutableStateOf(false)
    val visible: Boolean get() = pending.value
    private var submitted: Pair<String, HomeworkPage.DetailIds>? = null
    fun publish(url: String?, account: String?): Boolean {
        val ids = HomeworkPage.detailIds(url)
        submitted = if (account != null && ids != null) account to ids else null
        pending.value = true
        return submitted != null
    }
    fun consume(): Pair<String, HomeworkPage.DetailIds>? = submitted.also { submitted = null }
    fun dismiss() { pending.value = false }
}

// Mount as the last child of the main screen's full-size Box.
@Composable
internal fun SubmitSuccessOverlay(resumed: Boolean) {
    if (!resumed || !SubmitSuccessSignal.visible) return
    LaunchedEffect(Unit) {
        delay(1_000)
        SubmitSuccessSignal.dismiss()
    }
    Box(Modifier.fillMaxSize().clickable(onClick = SubmitSuccessSignal::dismiss),
        contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface) {
            Text("\u63d0\u4ea4\u6210\u529f", Modifier.padding(horizontal = 24.dp, vertical = 14.dp))
        }
    }
}
