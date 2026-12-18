// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0

package com.yosra.vpn.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnnouncementStoreTest {

    @Test
    fun parsesACompleteAnnouncement() {
        val parsed = AnnouncementLogic.parse(
            """{"id":"note-1","title_fa":"عنوان","title_en":"Title","body_fa":"متن","body_en":"Body"}""",
        )
        assertEquals(Announcement("note-1", "عنوان", "Title", "متن", "Body"), parsed)
    }

    @Test
    fun missingLanguageFallsBackToTheOtherOne() {
        val parsed = AnnouncementLogic.parse(
            """{"id":"fa-only","title_fa":"عنوان","body_fa":"متن"}""",
        )
        assertEquals(Announcement("fa-only", "عنوان", "عنوان", "متن", "متن"), parsed)
    }

    @Test
    fun rejectsUnusableDocuments() {
        assertNull(AnnouncementLogic.parse(null))
        assertNull(AnnouncementLogic.parse(""))
        assertNull(AnnouncementLogic.parse("not json"))
        assertNull(AnnouncementLogic.parse("""[]"""))
        assertNull(AnnouncementLogic.parse("""{"title_en":"T","body_en":"B"}"""))
        assertNull(AnnouncementLogic.parse("""{"id":"  ","title_en":"T","body_en":"B"}"""))
        assertNull(AnnouncementLogic.parse("""{"id":"x","body_en":"B"}"""))
        assertNull(AnnouncementLogic.parse("""{"id":"x","title_en":"T"}"""))
        assertNull(AnnouncementLogic.parse("""{"id":"${"x".repeat(65)}","title_en":"T","body_en":"B"}"""))
    }

    @Test
    fun trimsAndCapsLongText() {
        val parsed = AnnouncementLogic.parse(
            """{"id":"  spaced  ","title_en":"  ${"t".repeat(200)}  ","body_en":"${"b".repeat(2_000)}"}""",
        )
        assertEquals("spaced", parsed?.id)
        assertEquals(120, parsed?.titleEn?.length)
        assertEquals(1_000, parsed?.bodyEn?.length)
    }

    @Test
    fun showsOnlyWhenEnabledConnectedAndNotDismissed() {
        val announcement = AnnouncementLogic.DEFAULT
        assertTrue(AnnouncementLogic.shouldShow(announcement, emptySet(), enabled = true, connected = true))
        assertFalse(AnnouncementLogic.shouldShow(announcement, emptySet(), enabled = false, connected = true))
        assertFalse(AnnouncementLogic.shouldShow(announcement, emptySet(), enabled = true, connected = false))
        assertFalse(
            AnnouncementLogic.shouldShow(
                announcement,
                setOf(announcement.id),
                enabled = true,
                connected = true,
            ),
        )
        assertFalse(AnnouncementLogic.shouldShow(null, emptySet(), enabled = true, connected = true))
    }

    @Test
    fun dismissingOneAnnouncementStillShowsTheNext() {
        val dismissed = AnnouncementLogic.afterDismiss(emptySet(), "note-1")
        assertEquals(setOf("note-1"), dismissed)
        val next = Announcement("note-2", "عنوان", "Title", "متن", "Body")
        assertTrue(AnnouncementLogic.shouldShow(next, dismissed, enabled = true, connected = true))
        val old = Announcement("note-1", "عنوان", "Title", "متن", "Body")
        assertFalse(AnnouncementLogic.shouldShow(old, dismissed, enabled = true, connected = true))
        // Dismissing again is a no-op, and a blank id changes nothing.
        assertEquals(dismissed, AnnouncementLogic.afterDismiss(dismissed, "note-1"))
        assertEquals(dismissed, AnnouncementLogic.afterDismiss(dismissed, "  "))
    }

    @Test
    fun dismissedIdsStayCapped() {
        var dismissed = emptySet<String>()
        repeat(80) { index -> dismissed = AnnouncementLogic.afterDismiss(dismissed, "note-$index") }
        assertEquals(50, dismissed.size)
        assertTrue("note-79" in dismissed)
    }

    @Test
    fun defaultAnnouncementIsCompleteAndLinkFree() {
        val default = AnnouncementLogic.DEFAULT
        assertTrue(default.id.isNotBlank())
        assertTrue(default.titleFa.isNotBlank() && default.titleEn.isNotBlank())
        assertTrue(default.bodyFa.isNotBlank() && default.bodyEn.isNotBlank())
        val allText = listOf(default.titleFa, default.titleEn, default.bodyFa, default.bodyEn).joinToString(" ")
        assertFalse(allText.contains("http://") || allText.contains("https://"))
    }
}
