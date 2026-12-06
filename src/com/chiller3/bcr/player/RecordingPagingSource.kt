package com.chiller3.bcr.player

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.chiller3.bcr.data.RecordingRepository

class RecordingPagingSource(private val repository: RecordingRepository, private val searchQuery: String?) : PagingSource<Int, Recording>() {

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Recording> {
        return try {
            val position = params.key ?: 0
            val limit = params.loadSize
            val recordings = repository.getRecordings(position, limit, searchQuery)

            LoadResult.Page(
                data = recordings,
                prevKey = if (position == 0) null else position - limit,
                nextKey = if (recordings.isEmpty()) null else position + limit
            )
        } catch (e: Exception) {
            LoadResult.Error(e)
        }
    }

    override fun getRefreshKey(state: PagingState<Int, Recording>): Int? {
        return state.anchorPosition?.let { anchorPosition ->
            val anchorPage = state.closestPageToPosition(anchorPosition)
            anchorPage?.prevKey?.plus(anchorPage.data.size) ?: anchorPage?.nextKey?.minus(anchorPage.data.size)
        }
    }
}
