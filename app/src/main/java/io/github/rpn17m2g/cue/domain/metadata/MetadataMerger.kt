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

        fun baseSourceOf(field: TagField): IdentificationSource = baseFieldSources[field] ?: baseSource
        fun matchSource(): IdentificationSource = best?.source ?: baseSource
        fun isOcr(source: IdentificationSource): Boolean =
            source == IdentificationSource.OCR_LATIN || source == IdentificationSource.OCR_HEBREW

        fun <T> choose(
            field: TagField,
            baseValue: T?,
            isBlank: (T) -> Boolean,
            matchValue: T?,
        ): T? {
            val usableMatch = matchValue?.takeUnless(isBlank)
            if (baseValue != null && !isBlank(baseValue)) {
                val currentSource = baseSourceOf(field)
                val matchWins = usableMatch != null &&
                    (
                        (
                            replaceWithMatch &&
                                (replaceEmbeddedTags ||
                                    currentSource != IdentificationSource.EMBEDDED_TAGS)
                            ) ||
                            (highConfidence && isOcr(currentSource))
                        )
                if (matchWins) {
                    sources[field] = matchSource()
                    appliedFields += field
                    return usableMatch
                }
                sources[field] = currentSource
                return baseValue
            }
            if (usableMatch != null) {
                sources[field] = matchSource()
                appliedFields += field
                return usableMatch
            }
            return null
        }

        val title = choose(TagField.TITLE, base.title, String::isBlank, best?.title).orEmpty()
        val artist = choose(TagField.ARTIST, base.artist, String::isBlank, best?.artist).orEmpty()
        val album = choose(TagField.ALBUM, base.album, String::isBlank, best?.album).orEmpty()
        val albumArtist = choose(
            TagField.ALBUM_ARTIST,
            base.albumArtist,
            String::isBlank,
            best?.albumArtist,
        ).orEmpty()
        val year = choose(TagField.YEAR, base.year, String::isBlank, best?.year)
        val genre = choose(TagField.GENRE, base.genre, String::isBlank, best?.genre)
        val trackNumber = choose(TagField.TRACK_NUMBER, base.trackNumber, { false }, best?.trackNumber)
        val artwork = choose(TagField.ARTWORK, base.artwork, { false }, best?.artwork)
        val lyrics = choose(TagField.LYRICS, base.lyrics, String::isBlank, null)
        val syncedLyrics = if (lyrics.isNullOrBlank()) null else base.syncedLyrics
        val bpm = choose(TagField.BPM, base.bpm, { it <= 0 }, best?.bpm)
        val isrc = choose(TagField.ISRC, base.isrc, String::isBlank, best?.isrc)
        val label = choose(TagField.LABEL, base.label, String::isBlank, best?.label)
        val replayGain = choose(
            TagField.REPLAY_GAIN,
            base.replayGainDb,
            { false },
            best?.replayGainDb,
        )
        val recordingMbid = choose(
            TagField.MUSICBRAINZ,
            base.recordingMbid,
            String::isBlank,
            best?.recordingMbid,
        )
        val releaseMbid = choose(
            TagField.MUSICBRAINZ,
            base.releaseMbid,
            String::isBlank,
            best?.releaseMbid,
        )
        val artistMbid = choose(
            TagField.MUSICBRAINZ,
            base.artistMbid,
            String::isBlank,
            best?.artistMbid,
        )

        return TagMergeResult(
            tag = TagDraft(
                title = title,
                artist = artist,
                album = album,
                albumArtist = albumArtist,
                year = year,
                genre = genre,
                trackNumber = trackNumber,
                artwork = artwork,
                trackTotal = base.trackTotal,
                lyrics = lyrics,
                syncedLyrics = syncedLyrics,
                bpm = bpm,
                isrc = isrc,
                label = label,
                replayGainDb = replayGain,
                recordingMbid = recordingMbid,
                releaseMbid = releaseMbid,
                artistMbid = artistMbid,
            ),
            sources = sources,
            appliedFields = appliedFields,
        )
    }

    /**
     * Applies a match the user picked or confirmed. Unlike [merge], every
     * field the match supplies replaces the draft value, because choosing the
     * match is the decision the conservative merge was waiting for.
     *
     * [dropArtwork] removes a cover that belonged to the previous match when
     * this one carries no artwork of its own; a cover the user chose is the
     * caller's responsibility to protect by passing `false`.
     */
    fun applyMatch(
        base: TagDraft,
        baseSources: Map<TagField, IdentificationSource>,
        match: MetadataMatch,
        dropArtwork: Boolean = false,
    ): TagMergeResult {
        val sources = baseSources.toMutableMap()
        val appliedFields = mutableSetOf<TagField>()

        fun <T> choose(field: TagField, baseValue: T, isBlank: (T) -> Boolean, matchValue: T?): T {
            val usableMatch = matchValue?.takeUnless(isBlank) ?: return baseValue
            sources[field] = match.source
            appliedFields += field
            return usableMatch
        }

        val tag = base.copy(
            title = choose(TagField.TITLE, base.title, String::isBlank, match.title),
            artist = choose(TagField.ARTIST, base.artist, String::isBlank, match.artist),
            album = choose(TagField.ALBUM, base.album, String::isBlank, match.album),
            albumArtist = choose(
                TagField.ALBUM_ARTIST,
                base.albumArtist,
                String::isBlank,
                match.albumArtist,
            ),
            year = choose(TagField.YEAR, base.year, { it.isNullOrBlank() }, match.year),
            genre = choose(TagField.GENRE, base.genre, { it.isNullOrBlank() }, match.genre),
            trackNumber = choose(TagField.TRACK_NUMBER, base.trackNumber, { it == null }, match.trackNumber),
            artwork = if (dropArtwork && match.artwork == null) {
                sources.remove(TagField.ARTWORK)
                null
            } else {
                choose(TagField.ARTWORK, base.artwork, { it == null }, match.artwork)
            },
            bpm = choose(TagField.BPM, base.bpm, { it == null || it <= 0 }, match.bpm),
            isrc = choose(TagField.ISRC, base.isrc, { it.isNullOrBlank() }, match.isrc),
            label = choose(TagField.LABEL, base.label, { it.isNullOrBlank() }, match.label),
            replayGainDb = choose(
                TagField.REPLAY_GAIN,
                base.replayGainDb,
                { it == null },
                match.replayGainDb,
            ),
            recordingMbid = choose(
                TagField.MUSICBRAINZ,
                base.recordingMbid,
                { it.isNullOrBlank() },
                match.recordingMbid,
            ),
            releaseMbid = choose(
                TagField.MUSICBRAINZ,
                base.releaseMbid,
                { it.isNullOrBlank() },
                match.releaseMbid,
            ),
            artistMbid = choose(
                TagField.MUSICBRAINZ,
                base.artistMbid,
                { it.isNullOrBlank() },
                match.artistMbid,
            ),
        )
        return TagMergeResult(tag = tag, sources = sources, appliedFields = appliedFields)
    }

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
