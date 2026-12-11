package com.dwip.flux.data

interface Source {
    val id: SourceId
    suspend fun home(): List<MediaItem>
    suspend fun search(query: String): List<MediaItem>
    suspend fun detail(item: MediaItem): MediaDetail
}

object Sources {
    val all: List<Source> = listOf(
        Hdhub4uSource,
        FourKhdhubSource,
        X1337xSource,
        YtsSource,
        KnabenSource,
        UIndexSource,
        ArchiveOrgSource,
        TmdbSource,
        PeerTubeSource,
        WikimediaCommonsSource,
        PublicDomainReviewSource,
    )

    fun by(id: SourceId): Source = all.firstOrNull { it.id == id } ?: Hdhub4uSource
}
