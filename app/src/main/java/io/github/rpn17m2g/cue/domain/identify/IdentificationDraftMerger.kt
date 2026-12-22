package io.github.rpn17m2g.cue.domain.identify

import io.github.rpn17m2g.cue.domain.metadata.TagField
import io.github.rpn17m2g.cue.domain.model.IdentificationSource
import io.github.rpn17m2g.cue.domain.model.TagDraft

/** Why an identification run happened, which decides what it may overwrite. */
enum class IdentificationIntent {
    /** The run that starts when the review screen opens. */
    INITIAL,

    /** The user corrected the title or artist and asked to search again. */
    SEARCH_AGAIN,

    /** The user asked to re-read the frames, ignoring the text on screen. */
    RERUN_OCR,

    /** The user asked to identify the song by its audio fingerprint. */
    FINGERPRINT,
}

data class IdentificationDraftResult(
    val tag: TagDraft,
    val sources: Map<TagField, IdentificationSource>,
    val appliedFields: Set<TagField>,
    val flaggedFields: Set<TagField>,
    /** A low-confidence match is on screen and waiting for the user to Apply it. */
    val matchAwaitingConfirmation: Boolean,
    /** Edited fields this result legitimately replaced, so they are no longer edits. */
    val replacedEditedFields: Set<TagField>,
)

/**
 * Merges an identification outcome into the draft already on screen.
 *
 * Edited fields are protected from a run the user did not ask for, so typing
 * while identification is in flight is never overwritten. An explicit run is
 * different: searching again with a corrected title, re-running OCR, or
 * fingerprinting is the user asking for a new answer, so an accepted match
 * replaces the fields it supplies — the correction was a search seed, not a
 * value to keep verbatim. A low-confidence match does not replace edited
 * fields; it waits for Apply. A run that finds nothing preserves the edits,
 * except a re-run OCR, whose whole point is to show what the frames say.
 *
 * A cover the user chose and lyrics the user edited are theirs: no
 * identification result replaces them.
 */
object IdentificationDraftMerger {

    private val IDENTITY_FIELDS = setOf(TagField.TITLE, TagField.ARTIST)

    private val REPLACEABLE_FIELDS = setOf(
        TagField.TITLE,
        TagField.ARTIST,
        TagField.ALBUM,
        TagField.ALBUM_ARTIST,
        TagField.YEAR,
        TagField.GENRE,
        TagField.TRACK_NUMBER,
        TagField.BPM,
        TagField.ISRC,
        TagField.LABEL,
        TagField.MUSICBRAINZ,
        TagField.REPLAY_GAIN,
    )

    private val CHECKABLE_FIELDS = setOf(
        TagField.TITLE,
        TagField.ARTIST,
        TagField.ALBUM,
        TagField.YEAR,
    )

    fun merge(
        current: TagDraft,
        currentSources: Map<TagField, IdentificationSource>,
        outcome: IdentificationOutcome,
        editedFields: Set<TagField>,
        artworkChosenByUser: Boolean,
        intent: IdentificationIntent,
    ): IdentificationDraftResult {
        val best = outcome.bestMatch
            ?.takeIf { Confidence.tier(it.score) != ConfidenceTier.IGNORED }
        val accepted = best != null && Confidence.tier(best.score) == ConfidenceTier.ACCEPTED
        val replaceEdited = accepted && intent != IdentificationIntent.INITIAL
        val rerunOcrIdentity = intent == IdentificationIntent.RERUN_OCR && best == null

        fun isProtected(field: TagField): Boolean {
            if (field == TagField.ARTWORK) return artworkChosenByUser
            if (field !in editedFields) return false
            if (replaceEdited && field in REPLACEABLE_FIELDS) return false
            if (rerunOcrIdentity && field in IDENTITY_FIELDS) return false
            return true
        }

        val sources = currentSources.toMutableMap()
        val appliedFields = mutableSetOf<TagField>()
        val identified = outcome.tag

        fun recordApplied(field: TagField) {
            appliedFields += field
            outcome.sources[field]?.let { sources[field] = it }
        }

        fun <T> choose(field: TagField, currentValue: T, identifiedValue: T, isBlank: (T) -> Boolean): T {
            if (isProtected(field) || isBlank(identifiedValue)) return currentValue
            // A seed value echoed back in the outcome is not a result. Only a
            // value that actually came from a provider, OCR, or enrichment
            // counts as applied when it happens to equal what is on screen.
            if (identifiedValue == currentValue && outcome.sources[field] !in APPLYING_SOURCES) {
                return currentValue
            }
            recordApplied(field)
            return identifiedValue
        }

        val lyrics = choose(TagField.LYRICS, current.lyrics, identified.lyrics) { it.isNullOrBlank() }
        val tag = current.copy(
            title = choose(TagField.TITLE, current.title, identified.title) { it.isBlank() },
            artist = choose(TagField.ARTIST, current.artist, identified.artist) { it.isBlank() },
            album = choose(TagField.ALBUM, current.album, identified.album) { it.isBlank() },
            albumArtist = choose(
                TagField.ALBUM_ARTIST,
                current.albumArtist,
                identified.albumArtist,
            ) { it.isBlank() },
            year = choose(TagField.YEAR, current.year, identified.year) { it.isNullOrBlank() },
            genre = choose(TagField.GENRE, current.genre, identified.genre) { it.isNullOrBlank() },
            trackNumber = choose(
                TagField.TRACK_NUMBER,
                current.trackNumber,
                identified.trackNumber,
            ) { it == null },
            artwork = choose(TagField.ARTWORK, current.artwork, identified.artwork) { it == null },
            lyrics = lyrics,
            syncedLyrics = if (TagField.LYRICS in appliedFields) {
                identified.syncedLyrics
            } else {
                current.syncedLyrics
            },
            bpm = choose(TagField.BPM, current.bpm, identified.bpm) { it == null },
            isrc = choose(TagField.ISRC, current.isrc, identified.isrc) { it.isNullOrBlank() },
            label = choose(TagField.LABEL, current.label, identified.label) { it.isNullOrBlank() },
            replayGainDb = choose(
                TagField.REPLAY_GAIN,
                current.replayGainDb,
                identified.replayGainDb,
            ) { it == null },
            recordingMbid = choose(
                TagField.MUSICBRAINZ,
                current.recordingMbid,
                identified.recordingMbid,
            ) { it.isNullOrBlank() },
            releaseMbid = choose(
                TagField.MUSICBRAINZ,
                current.releaseMbid,
                identified.releaseMbid,
            ) { it.isNullOrBlank() },
            artistMbid = choose(
                TagField.MUSICBRAINZ,
                current.artistMbid,
                identified.artistMbid,
            ) { it.isNullOrBlank() },
        )

        val checkTier = best != null && Confidence.tier(best.score) == ConfidenceTier.CHECK
        return IdentificationDraftResult(
            tag = tag,
            sources = sources,
            appliedFields = appliedFields,
            flaggedFields = if (checkTier) {
                appliedFields.filterTo(mutableSetOf()) {
                    it in CHECKABLE_FIELDS && it !in editedFields
                }
            } else {
                emptySet()
            },
            matchAwaitingConfirmation = checkTier,
            replacedEditedFields = appliedFields.intersect(editedFields),
        )
    }

    private val APPLYING_SOURCES = setOf(
        IdentificationSource.OCR_LATIN,
        IdentificationSource.OCR_HEBREW,
        IdentificationSource.ITUNES,
        IdentificationSource.MUSICBRAINZ,
        IdentificationSource.FINGERPRINT,
        IdentificationSource.LRCLIB,
        IdentificationSource.DEEZER,
    )
}
