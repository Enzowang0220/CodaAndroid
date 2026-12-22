// SPDX-License-Identifier: AGPL-3.0-or-later
package org.feoearth.coda

/**
 * Orders a single platform's playlists following Coda 0.1.5 `AggregateMode.playlists(of:)`:
 * Liked songs first, then user-created playlists, then subscribed/saved playlists.
 */
internal fun orderedPlatformPlaylists(
    provider: MusicProvider,
    playlists: List<CatalogEntry>,
): List<CatalogEntry> {
    val filtered = playlists
        .filter { it.provider == provider && it.kind == CatalogKind.Playlists }
        .distinctBy(::platformPlaylistKey)
    val separatesSaved = provider.separatesSavedPlaylists
    val liked = filtered.filter(CatalogEntry::likedList)
    val created = filtered.filter { !it.likedList && (!separatesSaved || it.owned) }
    val saved = if (separatesSaved) filtered.filter { !it.likedList && !it.owned } else emptyList()
    return liked + created + saved
}

/** Liked playlists in platform order. Each platform keeps its own list in the shelves below. */
internal fun likedPlaylistsOf(
    providers: List<MusicProvider>,
    playlistsOf: (MusicProvider) -> List<CatalogEntry>,
): List<CatalogEntry> = providers.mapNotNull { provider ->
    playlistsOf(provider).firstOrNull(CatalogEntry::likedList)
}

internal fun likedPlaylists(model: CodaModel): List<CatalogEntry> =
    likedPlaylistsOf(model.musicAccounts.providers, model::profilePlaylists)

internal fun mergeLikedDetails(lists: List<CollectionDetails>): CollectionDetails {
    val times = mutableListOf<Long>().takeIf { lists.all { it.tracks.size == it.addedTimes.size } }
    val tracks = mergeLikedTracks(lists.map { it.tracks }) { source, row ->
        times?.add(lists[source].addedTimes[row])
    }
    return CollectionDetails(tracks, addedTimes = times.orEmpty())
}

/** Round-robin across platforms so one account's likes cannot crowd out the others. */
internal fun mergeLikedTracks(
    lists: List<List<Track>>, included: ((source: Int, row: Int) -> Unit)? = null,
): List<Track> {
    val max = lists.maxOfOrNull { it.size } ?: return emptyList()
    val seen = HashSet<String>()
    val merged = ArrayList<Track>()
    for (rank in 0 until max) {
        for ((source, list) in lists.withIndex()) {
            if (rank >= list.size) continue
            val track = list[rank]
            if (seen.add(track.id)) {
                merged += track
                included?.invoke(source, rank)
            }
        }
    }
    return merged
}

private fun platformPlaylistKey(entry: CatalogEntry): String =
    "playlist:${entry.provider}:${entry.id}:${entry.remoteKey.orEmpty()}"
