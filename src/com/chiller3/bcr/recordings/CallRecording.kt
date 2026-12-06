package com.chiller3.bcr.recordings

import java.time.LocalDateTime

enum class CallType {
    INCOMING, OUTGOING, MISSED
}

data class CallRecording(
    val id: String,
    val contactName: String?,
    val phoneNumber: String,
    val callType: CallType,
    val dateTime: LocalDateTime,
    val duration: String,
    val filePath: String,
    val isPlaying: Boolean = false,
    val isExpanded: Boolean = false
)
