package com.chiller3.bcr.player

import android.net.Uri
import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class Recording(
    val filename: String,
    val uri: Uri,
    val dateMillis: Long,
    val sizeBytes: Long,
    val durationMillis: Long,
    val direction: String? = null,
    val isSelected: Boolean = false
) : Parcelable {
    val readableName: String
        get() {
            val nameWithoutExt = filename.substringBeforeLast('.')
            val parts = nameWithoutExt.split('_')
            if (parts.size >= 3 && parts[0].length == 8 && parts[1].length == 6) {
                val remainingParts = parts.drop(2).filter { part ->
                    val p = part.lowercase()
                    p != "in" && p != "out" && p != "conference" && !p.startsWith("sim")
                }

                if (remainingParts.isNotEmpty()) {
                    val numberIndex = remainingParts.indexOfFirst { part ->
                        part.all { it.isDigit() || it == '+' || it == '-' }
                    }
                    if (numberIndex != -1) {
                        val nameParts = remainingParts.filterIndexed { index, _ -> index != numberIndex }
                        val contactName = nameParts.joinToString(" ").replace('_', ' ').trim()
                        if (contactName.isNotBlank()) {
                            return contactName
                        }
                        return remainingParts[numberIndex]
                    } else {
                        val contactName = remainingParts.joinToString(" ").replace('_', ' ').trim()
                        if (contactName.isNotBlank()) {
                            return contactName
                        }
                    }
                }
            }
            return nameWithoutExt.replace('_', ' ')
        }
}
