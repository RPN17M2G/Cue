package io.github.rpn17m2g.cue.domain.metadata

import io.github.rpn17m2g.cue.domain.model.Artwork
import io.github.rpn17m2g.cue.domain.model.MetadataMatch
import io.github.rpn17m2g.cue.domain.model.TagDraft

/**
 * One tag field, described once for every merge that walks the draft.
 *
 * Merging used to repeat the field list in each merger, so adding a field
 * meant editing every copy and hoping none was missed. The mergers now differ
 * only in their policy for choosing a value; which fields exist, how to read
 * and write them, and what counts as blank live here.
 */
internal class TagFieldSpec<T>(
    val field: TagField,
    val get: (TagDraft) -> T?,
    val set: (TagDraft, T?) -> TagDraft,
    val isBlank: (T) -> Boolean,
    val fromMatch: (MetadataMatch) -> T?,
)

private fun text(
    field: TagField,
    get: (TagDraft) -> String,
    set: (TagDraft, String) -> TagDraft,
    fromMatch: (MetadataMatch) -> String?,
) = TagFieldSpec(
    field = field,
    get = get,
    set = { draft, value -> set(draft, value.orEmpty()) },
    isBlank = String::isBlank,
    fromMatch = fromMatch,
)

private fun optionalText(
    field: TagField,
    get: (TagDraft) -> String?,
    set: (TagDraft, String?) -> TagDraft,
    fromMatch: (MetadataMatch) -> String?,
) = TagFieldSpec(field, get, set, { it.isNullOrBlank() }, fromMatch)

internal val TAG_FIELD_SPECS: List<TagFieldSpec<*>> = listOf(
    text(TagField.TITLE, { it.title }, { d, v -> d.copy(title = v) }, { it.title }),
    text(TagField.ARTIST, { it.artist }, { d, v -> d.copy(artist = v) }, { it.artist }),
    text(TagField.ALBUM, { it.album }, { d, v -> d.copy(album = v) }, { it.album }),
    text(
        TagField.ALBUM_ARTIST,
        { it.albumArtist },
        { d, v -> d.copy(albumArtist = v) },
        { it.albumArtist },
    ),
    optionalText(TagField.YEAR, { it.year }, { d, v -> d.copy(year = v) }, { it.year }),
    optionalText(TagField.GENRE, { it.genre }, { d, v -> d.copy(genre = v) }, { it.genre }),
    TagFieldSpec(
        TagField.TRACK_NUMBER,
        { it.trackNumber },
        { d, v -> d.copy(trackNumber = v) },
        { false },
        { it.trackNumber },
    ),
    TagFieldSpec<Artwork>(
        TagField.ARTWORK,
        { it.artwork },
        { d, v -> d.copy(artwork = v) },
        { false },
        { it.artwork },
    ),
    // A match never carries lyrics; enrichment fills them afterwards.
    optionalText(TagField.LYRICS, { it.lyrics }, { d, v -> d.copy(lyrics = v) }, { null }),
    TagFieldSpec(
        TagField.BPM,
        { it.bpm },
        { d, v -> d.copy(bpm = v) },
        { it <= 0 },
        { it.bpm },
    ),
    optionalText(TagField.ISRC, { it.isrc }, { d, v -> d.copy(isrc = v) }, { it.isrc }),
    optionalText(TagField.LABEL, { it.label }, { d, v -> d.copy(label = v) }, { it.label }),
    TagFieldSpec(
        TagField.REPLAY_GAIN,
        { it.replayGainDb },
        { d, v -> d.copy(replayGainDb = v) },
        { false },
        { it.replayGainDb },
    ),
    optionalText(
        TagField.MUSICBRAINZ,
        { it.recordingMbid },
        { d, v -> d.copy(recordingMbid = v) },
        { it.recordingMbid },
    ),
    optionalText(
        TagField.MUSICBRAINZ,
        { it.releaseMbid },
        { d, v -> d.copy(releaseMbid = v) },
        { it.releaseMbid },
    ),
    optionalText(
        TagField.MUSICBRAINZ,
        { it.artistMbid },
        { d, v -> d.copy(artistMbid = v) },
        { it.artistMbid },
    ),
)
