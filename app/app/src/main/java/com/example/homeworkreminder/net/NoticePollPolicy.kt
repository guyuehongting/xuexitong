package com.example.homeworkreminder.net

fun nextPollDelayMillis(
    hasEnabledSources: Boolean,
    signedIn: Boolean,
    remindersOn: Boolean,
    noticeAppEnabled: Boolean,
): Long? = if (hasEnabledSources && signedIn && remindersOn && noticeAppEnabled) 5 * 60_000L else null
