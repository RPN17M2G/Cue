package io.github.rpn17m2g.cue.ui.screens

import io.github.rpn17m2g.cue.domain.metadata.TagField
import io.github.rpn17m2g.cue.domain.model.IdentificationSource
import io.github.rpn17m2g.cue.domain.model.TagDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewDraftPolicyTest {

    @Test
    fun `automatic pass never releases user edits`() {
        val released = ReviewDraftPolicy.locksToRelease(
            locksAtStart = setOf(TagField.TITLE, TagField.ARTIST),
            openEditors = emptySet(),
            hasMatch = true,
            release = ReviewDraftPolicy.EditRelease.KEEP,
        )

        assertTrue(released.isEmpty())
    }

    @Test
    fun `search again releases edits only when a match was found`() {
        val locks = setOf(TagField.TITLE, TagField.ARTIST)

        val withoutMatch = ReviewDraftPolicy.locksToRelease(
            locksAtStart = locks,
            openEditors = emptySet(),
            hasMatch = false,
            release = ReviewDraftPolicy.EditRelease.ON_MATCH,
        )
        val withMatch = ReviewDraftPolicy.locksToRelease(
            locksAtStart = locks,
            openEditors = emptySet(),
            hasMatch = true,
            release = ReviewDraftPolicy.EditRelease.ON_MATCH,
        )

        assertTrue(withoutMatch.isEmpty())
        assertEquals(locks, withMatch)
    }

    @Test
    fun `rerun OCR releases edits but keeps open editors cover and lyrics`() {
        val released = ReviewDraftPolicy.locksToRelease(
            locksAtStart = setOf(
                TagField.TITLE,
                TagField.ARTIST,
                TagField.ALBUM,
                TagField.ARTWORK,
                TagField.LYRICS,
            ),
            openEditors = setOf(TagField.ARTIST),
            hasMatch = false,
            release = ReviewDraftPolicy.EditRelease.ALWAYS,
        )

        assertEquals(
            setOf(TagField.TITLE, TagField.ALBUM),
            released,
        )
    }

    @Test
    fun `edits typed during a run are not in the release snapshot`() {
        val snapshot = setOf(TagField.TITLE)
        // The user typed in the artist field after the run started, so the
        // artist lock is newer than the snapshot and stays put.
        val released = ReviewDraftPolicy.locksToRelease(
            locksAtStart = snapshot,
            openEditors = emptySet(),
            hasMatch = true,
            release = ReviewDraftPolicy.EditRelease.ALWAYS,
        )

        assertEquals(setOf(TagField.TITLE), released)
    }

    @Test
    fun `manual query is built only when title or artist was edited`() {
        val draft = TagDraft(title = "Get Lucky", artist = "Daft Punk")

        assertNull(
            ReviewDraftPolicy.manualQuery(
                current = draft,
                editedFields = setOf(TagField.ALBUM),
                durationMs = 1_000,
            ),
        )
        val query = ReviewDraftPolicy.manualQuery(
            current = draft.copy(artist = "Daft Punk "),
            editedFields = setOf(TagField.TITLE),
            durationMs = 1_000,
        )
        assertEquals("Get Lucky", query?.title)
        assertEquals("Daft Punk", query?.artist)
        assertEquals(1_000L, query?.durationMs)
    }

    @Test
    fun `merge identified applies fields after their edit locks are released`() {
        val current = TagDraft(
            title = "Wrong Title",
            artist = "Wrong Artist",
            album = "Old Album",
            year = "1999",
        )
        val identified = TagDraft(
            title = "Get Lucky",
            artist = "Daft Punk",
            album = "Random Access Memories",
            year = "2013",
        )
        val sources = mutableMapOf<TagField, IdentificationSource>()
        val applied = mutableSetOf<TagField>()

        val merged = ReviewDraftPolicy.mergeIdentified(
            current = current,
            identified = identified,
            identifiedSources = mapOf(
                TagField.TITLE to IdentificationSource.ITUNES,
                TagField.ARTIST to IdentificationSource.ITUNES,
                TagField.ALBUM to IdentificationSource.ITUNES,
                TagField.YEAR to IdentificationSource.ITUNES,
            ),
            lockedFields = setOf(TagField.ARTWORK),
            sources = sources,
            applied = applied,
        )

        assertEquals("Get Lucky", merged.title)
        assertEquals("Daft Punk", merged.artist)
        assertEquals("Random Access Memories", merged.album)
        assertEquals("2013", merged.year)
        assertEquals(
            setOf(TagField.TITLE, TagField.ARTIST, TagField.ALBUM, TagField.YEAR),
            applied,
        )
        assertEquals(IdentificationSource.ITUNES, sources[TagField.TITLE])
    }

    @Test
    fun `merge identified still keeps a locked field`() {
        val sources = mutableMapOf<TagField, IdentificationSource>()
        val applied = mutableSetOf<TagField>()

        val merged = ReviewDraftPolicy.mergeIdentified(
            current = TagDraft(title = "My Title", artist = "Old Artist"),
            identified = TagDraft(title = "Provider Title", artist = "Provider Artist"),
            identifiedSources = mapOf(
                TagField.TITLE to IdentificationSource.ITUNES,
                TagField.ARTIST to IdentificationSource.ITUNES,
            ),
            lockedFields = setOf(TagField.TITLE),
            sources = sources,
            applied = applied,
        )

        assertEquals("My Title", merged.title)
        assertEquals("Provider Artist", merged.artist)
        assertEquals(setOf(TagField.ARTIST), applied)
        assertEquals(null, sources[TagField.TITLE])
    }
}
