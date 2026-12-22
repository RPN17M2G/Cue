package io.github.rpn17m2g.cue.domain.identify

import io.github.rpn17m2g.cue.domain.metadata.TAG_FIELD_SPECS
import io.github.rpn17m2g.cue.domain.metadata.TagField
import io.github.rpn17m2g.cue.domain.metadata.TagFieldSpec
import io.github.rpn17m2g.cue.domain.model.IdentificationSource
import io.github.rpn17m2g.cue.domain.model.TagDraft

/** Why an identification run happened, which decides what it may overwrite. */
enum class IdentificationIntent {
    /** The run that starts when the review screen opens. */
    INITIAL,

    /**
     * The user asked for a new answer: searching again with a corrected
     * title or artist, or fingerprinting. Their text was a search seed, not
     * a value to keep verbatim.
     */
    EXPLICIT,

    /** The user asked to re-read the frames, ignoring the text on screen. */
    RERUN_OCR,
}

data class IdentificationDraftResult(
    val tag: TagDraft,
    val sources: Map<TagField, IdentificationSource>,
    val flaggedFields: Set<TagField>,
    /** A low-confidence match is on screen and waiting for the user to Apply it. */
    val matchAwaitingConfirmation: Boolean,
    /** Edited fields this result legitimately replaced, so they are no longer edits. */
    val replacedEditedFields: Set<TagField>,
    val artworkApplied: Boolean,
)

/**
 * Merges an identification outcome into the draft already on screen.
 *
 * Edited fields are protected from a run the user did not ask for, so typing
 * while identification is in flight is never overwritten. An explicit run is
 * different: an accepted match replaces the fields it supplies. A
 * low-confidence match does not replace edited fields; it waits for Apply.
 * A run that finds nothing preserves the edits, except a re-run OCR, whose
 * whole point is to show what the frames say.
 *
 * A cover the user chose and lyrics the user edited are theirs: no
 * identification result replaces them.
 */
object IdentificationDraftMerger {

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
            if (replaceEdited && field != TagField.LYRICS) return false
            if (rerunOcrIdentity && field in IDENTITY_FIELDS) return false
            return true
        }

        val sources = currentSources.toMutableMap()
        val appliedFields = mutableSetOf<TagField>()

        fun <T> choose(spec: TagFieldSpec<T>): T? {
            val currentValue = spec.get(current)
            val identifiedValue = spec.get(outcome.tag)
            if (isProtected(spec.field) ||
                identifiedValue == null ||
                spec.isBlank(identifiedValue)
            ) {
                return currentValue
            }
            // A seed value echoed back in the outcome is not a result: only a
            // value from a provider, OCR, or enrichment counts as applied
            // when it happens to equal what is already on screen.
            val source = outcome.sources[spec.field]
            if (identifiedValue == currentValue &&
                (source == null ||
                    source == IdentificationSource.MANUAL ||
                    source == IdentificationSource.EMBEDDED_TAGS)
            ) {
                return currentValue
            }
            appliedFields += spec.field
            source?.let { sources[spec.field] = it }
            return identifiedValue
        }

        fun <T> apply(spec: TagFieldSpec<T>, draft: TagDraft): TagDraft =
            spec.set(draft, choose(spec))

        var tag = current
        for (spec in TAG_FIELD_SPECS) tag = apply(spec, tag)
        if (TagField.LYRICS in appliedFields) {
            tag = tag.copy(syncedLyrics = outcome.tag.syncedLyrics)
        }

        val checkTier = best != null && Confidence.tier(best.score) == ConfidenceTier.CHECK
        return IdentificationDraftResult(
            tag = tag,
            sources = sources,
            flaggedFields = if (checkTier) {
                appliedFields.filterTo(mutableSetOf()) {
                    it in CHECKABLE_FIELDS && it !in editedFields
                }
            } else {
                emptySet()
            },
            matchAwaitingConfirmation = checkTier,
            replacedEditedFields = appliedFields.intersect(editedFields),
            artworkApplied = TagField.ARTWORK in appliedFields,
        )
    }

    private val IDENTITY_FIELDS = setOf(TagField.TITLE, TagField.ARTIST)
}
