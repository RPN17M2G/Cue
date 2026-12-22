package io.github.rpn17m2g.cue.domain.metadata

import io.github.rpn17m2g.cue.domain.model.IdentificationSource
import io.github.rpn17m2g.cue.domain.model.MetadataMatch
import io.github.rpn17m2g.cue.domain.model.TagDraft

data class TagMergeResult(
    val tag: TagDraft,
    val sources: Map<TagField, IdentificationSource>,
    /** Fields whose value came from the match rather than from the base draft. */
    val appliedFields: Set<TagField> = emptySet(),
)

/**
 * Merges a provider match into a draft.
 *
 * The default merge is conservative: it fills blanks, and a match that is
 * plainly the same song as the OCR reading may replace OCR-sourced fields,
 * because the online result is more trustworthy than a noisy reading. Manual
 * and embedded-tag values are kept. That is the right behaviour for a match
 * the user has not yet accepted, such as a low-confidence "Check this" result.
 *
 * [merge] with `replaceWithMatch`, and [applyMatch], are for a match that has
 * been accepted — either it reached the accepted confidence tier, or the user
 * checked it and tapped Apply. The match then wins over the seed text it was
 * found from, including a small manual correction that was only ever meant as
 * a search query. Embedded tags are the file's own data, so they survive an
 * accepted match unless the caller passes `replaceEmbeddedTags` — the manual
 * fingerprint run, where the user asked the audio to overrule the file.
 * Fields the match does not supply keep their base value.
 */
object MetadataMerger {

    const val HIGH_CONFIDENCE_SIMILARITY = 0.85
    private const val NEAR_EXACT_TITLE_SIMILARITY = 0.95
    private const val MIN_ARTIST_SIMILARITY = 0.5

    fun merge(
        base: TagDraft,
        matches: List<MetadataMatch>,
        baseSource: IdentificationSource = IdentificationSource.MANUAL,
        baseFieldSources: Map<TagField, IdentificationSource> = emptyMap(),
        replaceWithMatch: Boolean = false,
        replaceEmbeddedTags: Boolean = false,
    ): TagMergeResult {
        val best = matches.maxByOrNull { it.score }
        val sources = linkedMapOf<TagField, IdentificationSource>()
        val appliedFields = mutableSetOf<TagField>()
        val highConfidence = best != null && isHighConfidence(base, best)

        fun <T> choose(spec: TagFieldSpec<T>): T? {
            val baseValue = spec.get(base)
            val usableMatch = best?.let(spec.fromMatch)?.takeUnless(spec.isBlank)
            if (baseValue == null || spec.isBlank(baseValue)) {
                if (usableMatch != null) {
                    sources[spec.field] = best.source
                    appliedFields += spec.field
                    return usableMatch
                }
                return null
            }
            val currentSource = baseFieldSources[spec.field] ?: baseSource
            val matchWins = usableMatch != null &&
                (
                    (
                        replaceWithMatch &&
                            (replaceEmbeddedTags ||
                                currentSource != IdentificationSource.EMBEDDED_TAGS)
                        ) ||
                        (highConfidence && currentSource.isOcr())
                    )
            if (matchWins) {
                sources[spec.field] = best.source
                appliedFields += spec.field
                return usableMatch
            }
            sources[spec.field] = currentSource
            return baseValue
        }

        fun <T> apply(spec: TagFieldSpec<T>, draft: TagDraft): TagDraft =
            spec.set(draft, choose(spec))

        var tag = base
        for (spec in TAG_FIELD_SPECS) tag = apply(spec, tag)
        // Synced lyrics belong to the plain lyrics; without them they are stale.
        if (tag.lyrics.isNullOrBlank()) tag = tag.copy(syncedLyrics = null)
        return TagMergeResult(tag = tag, sources = sources, appliedFields = appliedFields)
    }

    /**
     * Applies a match the user picked or confirmed: choosing it is the
     * decision the conservative merge was waiting for, so it replaces even
     * embedded tags. [dropArtwork] removes a cover that belonged to the
     * previous match when this one carries none; protecting a cover the user
     * chose is the caller's job, by passing `false` and a match without
     * artwork.
     */
    fun applyMatch(
        base: TagDraft,
        baseSources: Map<TagField, IdentificationSource>,
        match: MetadataMatch,
        dropArtwork: Boolean = false,
    ): TagMergeResult {
        val merged = merge(
            base = base,
            matches = listOf(match),
            baseFieldSources = baseSources,
            replaceWithMatch = true,
            replaceEmbeddedTags = true,
        )
        val sources = (baseSources + merged.sources).toMutableMap()
        var tag = merged.tag
        if (dropArtwork && match.artwork == null) {
            tag = tag.copy(artwork = null)
            sources.remove(TagField.ARTWORK)
        }
        return TagMergeResult(tag = tag, sources = sources, appliedFields = merged.appliedFields)
    }

    private fun IdentificationSource.isOcr(): Boolean =
        this == IdentificationSource.OCR_LATIN || this == IdentificationSource.OCR_HEBREW

    private fun isHighConfidence(base: TagDraft, match: MetadataMatch): Boolean {
        val titleSimilarity = Similarity.textSimilarity(base.title, match.title)
        // A partial OCR reading can fall under the gate even when the provider
        // title plainly completes it. When both sides name an artist, that
        // check below still has to pass, so a wrong artist keeps the reading as
        // a suggestion; with no artist on either side there is nothing to
        // compare and the ordered-title match is the evidence.
        val titleAccepted = titleSimilarity >= HIGH_CONFIDENCE_SIMILARITY ||
            Similarity.readsAsPartOf(base.title, match.title)
        if (!titleAccepted) return false
        if (base.artist.isBlank() || match.artist.isBlank()) return true
        if (titleSimilarity >= NEAR_EXACT_TITLE_SIMILARITY) return true
        return Similarity.textSimilarity(base.artist, match.artist) >= MIN_ARTIST_SIMILARITY
    }
}
