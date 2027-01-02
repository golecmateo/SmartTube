package app.magora.youtubeapi.search.v2.gen

import app.magora.youtubeapi.common.models.gen.ItemWrapper
import app.magora.youtubeapi.next.v2.gen.getContinuationToken
import app.magora.youtubeapi.next.v2.gen.getItemWrappers
import app.magora.youtubeapi.next.v2.gen.getTitle

internal fun SearchResult.getNextPageKey() = getContents()?.firstOrNull()?.shelfRenderer?.getContinuationToken()
internal fun SearchResult.getItemWrappers(): List<ItemWrapper?>? = getContents()?.firstOrNull()?.shelfRenderer?.getItemWrappers()
internal fun SearchResult.getSections(): List<SearchSection?>? = getContents()?.mapNotNull {
    SearchSection(
        it?.shelfRenderer?.getTitle(),
        it?.shelfRenderer?.getContinuationToken(),
        it?.shelfRenderer?.getItemWrappers()
    )
}
private fun SearchResult.getContents() = contents?.sectionListRenderer?.contents