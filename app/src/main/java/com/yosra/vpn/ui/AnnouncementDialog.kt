// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0

package com.yosra.vpn.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yosra.vpn.settings.Announcement
import com.yosra.vpn.settings.AnnouncementLogic
import com.yosra.vpn.settings.AnnouncementStore

/**
 * Shows the maintainer announcement once, after the VPN connects.
 *
 * Drop this next to the other home dialogs and pass the live connection
 * state; everything else (fetching the configured source through the
 * tunnel, remembering dismissals, the on/off setting) is handled here and
 * in [AnnouncementStore]. The announcement is loaded at most once per
 * source URL per process, and only while connected.
 */
@Composable
internal fun AnnouncementDialogHost(connected: Boolean) {
    val context = LocalContext.current
    val store = remember(context) { AnnouncementStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    var announcement by remember { mutableStateOf<Announcement?>(null) }
    var loadedSourceUrl by remember { mutableStateOf<String?>(null) }
    // Hides the dialog instantly on tap, without waiting for the store flow.
    var locallyDismissedId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(connected, settings.enabled, settings.sourceUrl) {
        if (connected && settings.enabled && loadedSourceUrl != settings.sourceUrl) {
            loadedSourceUrl = settings.sourceUrl
            announcement = store.loadAnnouncement()
        }
    }

    val current = announcement
    val visible = AnnouncementLogic.shouldShow(
        announcement = current,
        dismissedIds = settings.dismissedIds,
        enabled = settings.enabled,
        connected = connected,
    ) && current?.id != locallyDismissedId
    if (!visible || current == null) return

    AnnouncementDialog(
        announcement = current,
        onDismiss = {
            locallyDismissedId = current.id
            store.dismiss(current.id)
        },
        onDisableAnnouncements = {
            locallyDismissedId = current.id
            store.dismiss(current.id)
            store.setEnabled(false)
        },
    )
}

@Composable
internal fun AnnouncementDialog(
    announcement: Announcement,
    onDismiss: () -> Unit,
    onDisableAnnouncements: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(homeText(announcement.titleEn, announcement.titleFa)) },
        text = { Text(homeText(announcement.bodyEn, announcement.bodyFa)) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(homeText("Got it", "متوجه شدم"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDisableAnnouncements) {
                Text(homeText("Turn off announcements", "خاموش کردن اعلان‌ها"))
            }
        },
    )
}
