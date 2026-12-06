package com.chiller3.bcr.player

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.switchMap
import com.chiller3.bcr.data.RecordingRepository
import kotlinx.coroutines.launch

class PlayerViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = RecordingRepository(application)

    private val _allRecordings = MutableLiveData<List<Recording>>()
    private val _searchQuery = MutableLiveData<String?>(null)
    private val _filterDirection = MutableLiveData<String?>(null)

    val allRecordings: LiveData<List<Recording>> = MediatorLiveData<List<Recording>>().apply {
        val update = {
            val list = _allRecordings.value ?: emptyList()
            val dir = _filterDirection.value
            value = if (dir == null) list else list.filter { it.direction?.lowercase() == dir }
        }
        addSource(_allRecordings) { update() }
        addSource(_filterDirection) { update() }
    }

    val searchResults: LiveData<List<Recording>> = MediatorLiveData<List<Recording>>().apply {
        val update = {
            val list = _allRecordings.value ?: emptyList()
            val query = _searchQuery.value?.lowercase()
            val dir = _filterDirection.value
            value = list.filter { recording ->
                val matchesQuery = query.isNullOrBlank() || recording.filename.lowercase().contains(query) || recording.readableName.lowercase().contains(query)
                val matchesDirection = dir == null || recording.direction?.lowercase() == dir
                matchesQuery && matchesDirection
            }
        }
        addSource(_allRecordings) { update() }
        addSource(_searchQuery) { update() }
        addSource(_filterDirection) { update() }
    }

    init {
        refresh()
    }

    fun setSearchQuery(query: String?) {
        _searchQuery.value = if (query.isNullOrBlank()) null else query
    }

    fun setFilterDirection(direction: String?) {
        _filterDirection.value = direction
    }

    fun refresh() {
        viewModelScope.launch {
            _allRecordings.value = repository.getRecordings(0, Int.MAX_VALUE)
            _searchQuery.value = _searchQuery.value // Trigger search results refresh too
        }
    }

    suspend fun deleteAllRecordings() {
        val allRecordingsList = repository.getRecordings(0, Int.MAX_VALUE)
        allRecordingsList.forEach { recording ->
            repository.deleteRecording(recording.uri)
        }
        refresh()
    }

    suspend fun deleteRecordings(recordings: Set<Recording>) {
        recordings.forEach { recording ->
            repository.deleteRecording(recording.uri)
        }
        refresh()
    }

    suspend fun renameRecording(recording: Recording, newFilename: String): Boolean {
        val success = repository.renameRecording(recording.uri, newFilename)
        if (success) {
            refresh()
        }
        return success
    }
}
