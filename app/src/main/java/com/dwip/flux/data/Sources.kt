package com.dwip.flux.data

interface Source {
    val id: SourceId
    suspend fun home(): List<MediaItem>
    suspend fun search(query: String): List<MediaItem>
    suspend fun detail(item: MediaItem): MediaDetail
}

object Sources {
    val all: List<Source> = listOf(Hdhub4uSource, FourKhdhubSource, ArchiveOrgSource, TmdbSource)

    fun by(id: SourceId): Source = all.firstOrNull { it.id == id } ?: Hdhub4uSource
}
