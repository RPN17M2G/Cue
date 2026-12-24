package io.github.rpn17m2g.cue.ui.screens

import io.github.rpn17m2g.cue.domain.identify.LookupSeed
import io.github.rpn17m2g.cue.domain.metadata.TagField
import io.github.rpn17m2g.cue.domain.model.IdentificationSource
import io.github.rpn17m2g.cue.domain.model.TagDraft

/**
 * Pure rules for how a fresh identification result meets the Review draft.
 *
 * The ViewModel keeps a set of fields the user touched so a result that arrives
 * while they are typing cannot replace what they see. That protection is
 * intentionally temporary: when the user explicitly asks for another OCR scan,
 * search, or fingerprint lookup, the new result has to be able to update the
 * fields it produced. Only choices that identification has no business
 * replacing — a cover or lyrics the user selected — and a field whose editor is
 * open stay locked.
 */
internal object ReviewDraftPolicy {

    /** Fields the user chose deliberately and a rerun must never overwrite. */
    val persistentEdits: Set<TagField> = setOf(TagField.ARTWORK, TagField.LYRICS)

    /** How much of the pre-run edit protection a result may lift. */
    enum class EditRelease {
        /** Keep every edit lock; used by the automatic first pass. */
        KEEP,

        /** Lift locks only when the run actually found a provider/fingerprint match. */
        ON_MATCH,

        /** Lift locks for any returned result, including a fresh OCR reading. */
        ALWAYS,
    }

    fun isIdentityField(field: TagField): Boolean =
        field == TagField.TITLE || field == TagField.ARTIST

    /**
     * The locks to drop before merging a result into the draft. [locksAtStart]
     * is a snapshot from before the run began, so edits typed while the lookup
     * was in flight are not released by a result that predates them.
     */
    fun locksToRelease(
        locksAtStart: Set<TagField>,
        openEditors: Set<TagField>,
        hasMatch: Boolean,
        release: EditRelease,
    ): Set<TagField> {
        val allowed = when (release) {
            EditRelease.KEEP -> false
            EditRelease.ON_MATCH -> hasMatch
            EditRelease.ALWAYS -> true
        }
        if (!allowed) return emptySet()
        return locksAtStart - openEditors - persistentEdits
    }

    /**
     * The seed for a "search again" when the user corrected the title or artist.
     * The album is left out so the provider can fill the right release. The
     * seed is only a lookup hint: when the lookup answers, its match replaces
     * the seed fields too, so an unedited OCR artist is not pinned as final.
     */
    fun manualQuery(
        current: TagDraft,
        editedFields: Set<TagField>,
        durationMs: Long?,
    ): LookupSeed? {
        if (editedFields.none(::isIdentityField)) return null
        val title = current.title.trim()
        if (title.isEmpty()) return null
        return LookupSeed(
            title = title,
            artist = current.artist.trim().takeIf { it.isNotEmpty() },
            durationMs = durationMs,
        )
    }

    /**
     * Fills the draft from an identified tag, skipping fields still locked by
     * the user (or an open editor) and recording which fields were applied.
     */
    fun mergeIdentified(
        current: TagDraft,
        identified: TagDraft,
        identifiedSources: Map<TagField, IdentificationSource>,
        lockedFields: Set<TagField>,
        sources: MutableMap<TagField, IdentificationSource>,
        applied: MutableSet<TagField>,
    ): TagDraft {
        fun text(field: TagField, currentValue: String, identifiedValue: String): String {
            if (field in lockedFields || identifiedValue.isBlank()) return currentValue
            identifiedSources[field]?.let { sources[field] = it }
            applied += field
            return identifiedValue
        }

        fun optional(field: TagField, currentValue: String?, identifiedValue: String?): String? {
            if (field in lockedFields || identifiedValue.isNullOrBlank()) return currentValue
            identifiedSources[field]?.let { sources[field] = it }
            applied += field
            return identifiedValue
        }

        fun <T> optionalValue(field: TagField, currentValue: T?, identifiedValue: T?): T? {
            if (field in lockedFields || identifiedValue == null) return currentValue
            identifiedSources[field]?.let { sources[field] = it }
            applied += field
            return identifiedValue
        }

        val lyricsApplied = TagField.LYRICS !in lockedFields &&
            !identified.lyrics.isNullOrBlank()
        val syncedLyrics = if (lyricsApplied) identified.syncedLyrics else current.syncedLyrics

        return current.copy(
            title = text(TagField.TITLE, current.title, identified.title),
            artist = text(TagField.ARTIST, current.artist, identified.artist),
            album = text(TagField.ALBUM, current.album, identified.album),
            albumArtist = text(
                TagField.ALBUM_ARTIST,
                current.albumArtist,
                identified.albumArtist,
            ),
            year = optional(TagField.YEAR, current.year, identified.year),
            genre = optional(TagField.GENRE, current.genre, identified.genre),
            trackNumber = optionalValue(
                TagField.TRACK_NUMBER,
                current.trackNumber,
                identified.trackNumber,
            ),
            artwork = optionalValue(TagField.ARTWORK, current.artwork, identified.artwork),
            lyrics = optional(TagField.LYRICS, current.lyrics, identified.lyrics),
            syncedLyrics = syncedLyrics,
            bpm = optionalValue(TagField.BPM, current.bpm, identified.bpm),
            isrc = optional(TagField.ISRC, current.isrc, identified.isrc),
            label = optional(TagField.LABEL, current.label, identified.label),
            replayGainDb = optionalValue(
                TagField.REPLAY_GAIN,
                current.replayGainDb,
                identified.replayGainDb,
            ),
            recordingMbid = optional(
                TagField.MUSICBRAINZ,
                current.recordingMbid,
                identified.recordingMbid,
            ),
            releaseMbid = optional(
                TagField.MUSICBRAINZ,
                current.releaseMbid,
                identified.releaseMbid,
            ),
            artistMbid = optional(
                TagField.MUSICBRAINZ,
                current.artistMbid,
                identified.artistMbid,
            ),
        )
    }
}
