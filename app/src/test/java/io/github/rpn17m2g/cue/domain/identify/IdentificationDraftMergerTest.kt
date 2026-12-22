package io.github.rpn17m2g.cue.domain.identify

import io.github.rpn17m2g.cue.domain.metadata.TagField
import io.github.rpn17m2g.cue.domain.model.Artwork
import io.github.rpn17m2g.cue.domain.model.IdentificationSource
import io.github.rpn17m2g.cue.domain.model.MetadataMatch
import io.github.rpn17m2g.cue.domain.model.TagDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The draft on screen and the identification result are merged here, which is
 * where an explicit re-search, fingerprint, or OCR re-run used to find the
 * correct song without applying it.
 */
class IdentificationDraftMergerTest {

    @Test
    fun `searching again with a corrected artist applies the accepted match`() {
        val current = TagDraft(
            title = "Get Lucky",
            artist = "Daft Punkk",
            album = "Wrong Album",
        )
        val outcome = outcome(
            tag = TagDraft(
                title = "Get Lucky",
                artist = "Daft Punk",
                album = "Random Access Memories",
            ),
            score = 0.9,
        )

        val result = merge(
            current = current,
            outcome = outcome,
            editedFields = setOf(TagField.ARTIST, TagField.ALBUM),
            intent = IdentificationIntent.SEARCH_AGAIN,
        )

        assertEquals("Daft Punk", result.tag.artist)
        assertEquals("Random Access Memories", result.tag.album)
        assertEquals(IdentificationSource.ITUNES, result.sources[TagField.ARTIST])
        assertEquals(setOf(TagField.ARTIST, TagField.ALBUM), result.replacedEditedFields)
        assertFalse(result.matchAwaitingConfirmation)
        assertTrue(result.flaggedFields.isEmpty())
    }

    @Test
    fun `a low confidence fingerprint waits for Apply instead of replacing edits`() {
        val current = TagDraft(title = "My Title", artist = "My Artist")
        val outcome = outcome(
            tag = TagDraft(
                title = "My Title",
                artist = "My Artist",
                album = "Random Access Memories",
                year = "2013",
            ),
            score = 0.65,
            source = IdentificationSource.FINGERPRINT,
        )

        val result = merge(
            current = current,
            outcome = outcome,
            editedFields = setOf(TagField.TITLE, TagField.ARTIST),
            intent = IdentificationIntent.FINGERPRINT,
        )

        assertEquals("My Title", result.tag.title)
        assertEquals("My Artist", result.tag.artist)
        assertEquals("Random Access Memories", result.tag.album)
        assertTrue(result.matchAwaitingConfirmation)
        assertEquals(setOf(TagField.ALBUM, TagField.YEAR), result.flaggedFields)
        assertTrue(result.replacedEditedFields.isEmpty())
    }

    @Test
    fun `re-running OCR with no match shows what the frames say`() {
        val current = TagDraft(title = "Edited Title", artist = "Edited Artist")
        val outcome = IdentificationOutcome(
            tag = TagDraft(title = "Get Lucky", artist = "Daft Punk"),
            sources = mapOf(
                TagField.TITLE to IdentificationSource.OCR_LATIN,
                TagField.ARTIST to IdentificationSource.OCR_LATIN,
            ),
            alternatives = emptyList(),
            rawOcrLines = listOf("Get Lucky", "Daft Punk"),
            usedFingerprint = false,
            usedEmbeddedTags = false,
        )

        val result = merge(
            current = current,
            outcome = outcome,
            editedFields = setOf(TagField.TITLE, TagField.ARTIST),
            intent = IdentificationIntent.RERUN_OCR,
        )

        assertEquals("Get Lucky", result.tag.title)
        assertEquals("Daft Punk", result.tag.artist)
        assertEquals(setOf(TagField.TITLE, TagField.ARTIST), result.replacedEditedFields)
        assertFalse(result.matchAwaitingConfirmation)
    }

    @Test
    fun `searching again with no match preserves the corrected text`() {
        val current = TagDraft(title = "My Title", artist = "My Artist")
        val outcome = IdentificationOutcome(
            tag = current,
            sources = mapOf(
                TagField.TITLE to IdentificationSource.MANUAL,
                TagField.ARTIST to IdentificationSource.MANUAL,
            ),
            alternatives = emptyList(),
            rawOcrLines = emptyList(),
            usedFingerprint = false,
            usedEmbeddedTags = false,
        )

        val result = merge(
            current = current,
            outcome = outcome,
            editedFields = setOf(TagField.TITLE, TagField.ARTIST),
            intent = IdentificationIntent.SEARCH_AGAIN,
        )

        assertEquals(current, result.tag)
        assertTrue(result.appliedFields.isEmpty())
        assertTrue(result.replacedEditedFields.isEmpty())
        assertFalse(result.matchAwaitingConfirmation)
    }

    @Test
    fun `the initial run does not overwrite typing already in progress`() {
        val current = TagDraft(title = "Typing This", artist = "Daft Punk")
        val outcome = outcome(
            tag = TagDraft(
                title = "Get Lucky",
                artist = "Daft Punk",
                album = "Random Access Memories",
            ),
            score = 0.9,
        )

        val result = merge(
            current = current,
            outcome = outcome,
            editedFields = setOf(TagField.TITLE),
            intent = IdentificationIntent.INITIAL,
        )

        assertEquals("Typing This", result.tag.title)
        assertEquals("Random Access Memories", result.tag.album)
        assertTrue(result.replacedEditedFields.isEmpty())
    }

    @Test
    fun `an accepted explicit result keeps a chosen cover and edited lyrics`() {
        val chosenCover = Artwork(byteArrayOf(1, 2, 3))
        val current = TagDraft(
            title = "Wrong Title",
            artist = "Daft Punk",
            artwork = chosenCover,
            lyrics = "Words the user typed",
        )
        val outcome = outcome(
            tag = TagDraft(
                title = "Get Lucky",
                artist = "Daft Punk",
                artwork = Artwork(byteArrayOf(9, 9, 9)),
                lyrics = "Provider words",
            ),
            score = 0.9,
        )

        val result = merge(
            current = current,
            outcome = outcome,
            editedFields = setOf(TagField.TITLE, TagField.ARTWORK, TagField.LYRICS),
            artworkChosenByUser = true,
            intent = IdentificationIntent.FINGERPRINT,
        )

        assertEquals("Get Lucky", result.tag.title)
        assertEquals(chosenCover, result.tag.artwork)
        assertEquals("Words the user typed", result.tag.lyrics)
    }

    private fun merge(
        current: TagDraft,
        outcome: IdentificationOutcome,
        editedFields: Set<TagField>,
        artworkChosenByUser: Boolean = false,
        intent: IdentificationIntent,
    ): IdentificationDraftResult = IdentificationDraftMerger.merge(
        current = current,
        currentSources = editedFields.associateWith { IdentificationSource.MANUAL },
        outcome = outcome,
        editedFields = editedFields,
        artworkChosenByUser = artworkChosenByUser,
        intent = intent,
    )

    private fun outcome(
        tag: TagDraft,
        score: Double,
        source: IdentificationSource = IdentificationSource.ITUNES,
    ): IdentificationOutcome = IdentificationOutcome(
        tag = tag,
        sources = mapOf(
            TagField.TITLE to source,
            TagField.ARTIST to source,
            TagField.ALBUM to source,
            TagField.YEAR to source,
            TagField.ARTWORK to source,
            TagField.LYRICS to IdentificationSource.LRCLIB,
        ),
        alternatives = emptyList(),
        rawOcrLines = emptyList(),
        usedFingerprint = source == IdentificationSource.FINGERPRINT,
        usedEmbeddedTags = false,
        bestMatch = MetadataMatch(
            title = "Get Lucky",
            artist = "Daft Punk",
            album = "Random Access Memories",
            source = source,
            score = score,
        ),
    )
}
