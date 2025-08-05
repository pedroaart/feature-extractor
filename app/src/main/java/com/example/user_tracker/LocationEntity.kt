package com.example.user_tracker

import androidx.room.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

@Entity(
    tableName = "locations",
    indices = [
        Index(value = ["sent"]),
        Index(value = ["timestamp"])
    ]
)
data class LocationEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val timestamp: String,
    val userId: String,
    val accuracy: Float,
    val latitude: Double,
    val longitude: Double,
    val sent: Boolean = false
)

@Dao
interface LocationDao {

    @Insert
    suspend fun insertLocation(location: LocationEntity): Long

    @Query("SELECT * FROM locations WHERE sent = 0 ORDER BY timestamp ASC LIMIT :limit")
    suspend fun getPendingLocations(limit: Int = 1000): List<LocationEntity>

    @Query("UPDATE locations SET sent = 1 WHERE id IN (:locationIds)")
    suspend fun markLocationsAsSent(locationIds: List<Long>)

    @Query("DELETE FROM locations WHERE sent = 1 AND timestamp < :cutoffTime")
    suspend fun deleteOldSentLocations(cutoffTime: String): Int

    @Query("SELECT COUNT(*) FROM locations WHERE sent = 0")
    suspend fun getPendingLocationCount(): Int

    @Query("SELECT COUNT(*) FROM locations")
    suspend fun getTotalLocationCount(): Int

    @Query("DELETE FROM locations WHERE sent = 0 AND timestamp < :cutoffTime")
    suspend fun deleteOldPendingLocations(cutoffTime: String): Int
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

// Extensão para converter para JSON no formato da API
fun LocationEntity.toJson(): JSONObject {
    return JSONObject().apply {
        put("timestamp", timestamp)
        put("metadata", JSONObject().apply {
            put("userId", userId)
            put("type", "COLLECTED_BY_TRACK")
        })
        put("accuracy", accuracy.toDouble())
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
    userId: String
): LocationEntity {
    val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault()).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    return LocationEntity(
        timestamp = isoFormat.format(Date()),
        userId = userId,
        accuracy = location.accuracy,
        latitude = location.latitude,
        longitude = location.longitude
    )
}