package com.example.user_tracker

import androidx.room.*
import androidx.room.Entity
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

@Entity(tableName = "locations")
data class LocationEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val timestamp: String, // ISO 8601 format
    val userId: String,
    val deviceId: String,
    val accuracy: Float,
    val latitude: Double,
    val longitude: Double,
    val sent: Boolean = false
)

@Dao
interface LocationDao {

    @Insert
    suspend fun insertLocation(location: LocationEntity): Long

    @Query("SELECT * FROM locations WHERE sent = 0 ORDER BY timestamp ASC")
    suspend fun getPendingLocations(): List<LocationEntity>

    @Query("UPDATE locations SET sent = 1 WHERE id IN (:locationIds)")
    suspend fun markLocationsAsSent(locationIds: List<Long>)

    @Query("DELETE FROM locations WHERE sent = 1 AND timestamp < :cutoffTime")
    suspend fun deleteOldSentLocations(cutoffTime: String)

    @Query("SELECT COUNT(*) FROM locations WHERE sent = 0")
    suspend fun getPendingLocationCount(): Int

    @Query("SELECT COUNT(*) FROM locations")
    suspend fun getTotalLocationCount(): Int
}

@Database(
    entities = [LocationEntity::class],
    version = 1,
    exportSchema = false
)
abstract class LocationDatabase : RoomDatabase() {
    abstract fun locationDao(): LocationDao

    companion object {
        @Volatile
        private var INSTANCE: LocationDatabase? = null

        fun getDatabase(context: android.content.Context): LocationDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    LocationDatabase::class.java,
                    "location_database"
                ).build()
                INSTANCE = instance
                instance
            }
        }
    }
}

// Extensões para converter para JSON
fun LocationEntity.toJson(): JSONObject {
    val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault()).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    return JSONObject().apply {
        put("timestamp", timestamp)
        put("metadata", JSONObject().apply {
            put("userId", userId)
            put("deviceId", deviceId)
        })
        put("accuracy", accuracy)
        put("location", JSONObject().apply {
            put("type", "Point")
            put("coordinates", org.json.JSONArray().apply {
                put(longitude)
                put(latitude)
            })
        })
    }
}

// Função auxiliar para criar LocationEntity a partir de Location
fun createLocationEntity(
    location: android.location.Location,
    userId: String,
    deviceId: String = "android_device"
): LocationEntity {
    val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault()).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    return LocationEntity(
        timestamp = isoFormat.format(Date()),
        userId = userId,
        deviceId = deviceId,
        accuracy = location.accuracy,
        latitude = location.latitude,
        longitude = location.longitude
    )
}