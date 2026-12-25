package pt.pauloliveira.wradio.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import pt.pauloliveira.wradio.domain.model.Station

@Entity(tableName = "stations")
data class StationEntity(
    @PrimaryKey val uuid: String,
    val name: String,
    val streamUrl: String,
    val logoBlob: ByteArray?,
    val countryCode: String?,
    val tags: String,
    val lastPlayed: Long?,
    val totalPlayTime: Long,
    val isManuallyAdded: Boolean,
    @ColumnInfo(defaultValue = "0") val isHls: Boolean = false
) {
    fun toDomain(): Station {
        return Station(
            uuid = uuid,
            name = this.name.trim().take(Station.MAX_NAME_LENGTH),
            streamUrl = streamUrl,
            logoBlob = logoBlob,
            faviconUrl = null,
            countryCode = countryCode,
            tags = if (tags.isBlank()) emptyList() else tags.split(","),
            lastPlayed = lastPlayed,
            totalPlayTime = totalPlayTime,
            isManuallyAdded = isManuallyAdded,
            homepage = null,
            codec = null,
            bitrate = 0,
            clickCount = 0,
            votes = 0,
            isHls = isHls
        )
    }
}

fun Station.toEntity(): StationEntity {
    return StationEntity(
        uuid = uuid,
        name = name,
        streamUrl = streamUrl,
        logoBlob = logoBlob,
        countryCode = countryCode,
        tags = tags.joinToString(","),
        lastPlayed = lastPlayed,
        totalPlayTime = totalPlayTime,
        isManuallyAdded = isManuallyAdded,
        isHls = isHls
    )
}