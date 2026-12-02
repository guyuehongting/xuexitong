package com.example.homeworkreminder.ui

internal fun shouldAutoSyncOnLaunch(
    enabled: Boolean,
    signedIn: Boolean,
    loginExpired: Boolean,
    syncing: Boolean,
    accountBusy: Boolean,
    scheduleEditing: Boolean,
    alreadySynced: Boolean,
): Boolean = enabled && signedIn && !loginExpired && !syncing &&
    !accountBusy && !scheduleEditing && !alreadySynced
