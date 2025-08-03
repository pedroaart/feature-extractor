package com.example.user_tracker

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.location.Location
import org.json.JSONObject

data class LocationData(
    val id: Long = 0,
    val userName: String,
    val birthDate: String,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float,
    val altitude: Double,
    val speed: Float,
    val bearing: Float,
    val timestamp: Long,
    val provider: String?,
    val sent: Boolean = false
)

class LocationDatabaseHelper(context: Context) : SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    companion object {
        private const val DATABASE_NAME = "location_tracker.db"
        private const val DATABASE_VERSION = 1
        private const val TABLE_LOCATIONS = "locations"

        // Colunas da tabela
        private const val COLUMN_ID = "id"
        private const val COLUMN_USER_NAME = "user_name"
        private const val COLUMN_BIRTH_DATE = "birth_date"
        private const val COLUMN_LATITUDE = "latitude"
        private const val COLUMN_LONGITUDE = "longitude"
        private const val COLUMN_ACCURACY = "accuracy"
        private const val COLUMN_ALTITUDE = "altitude"
        private const val COLUMN_SPEED = "speed"
        private const val COLUMN_BEARING = "bearing"
        private const val COLUMN_TIMESTAMP = "timestamp"
        private const val COLUMN_PROVIDER = "provider"
        private const val COLUMN_SENT = "sent"

        // SQL para criar a tabela
        private const val CREATE_TABLE_LOCATIONS = """
            CREATE TABLE $TABLE_LOCATIONS (
                $COLUMN_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                $COLUMN_USER_NAME TEXT NOT NULL,
                $COLUMN_BIRTH_DATE TEXT NOT NULL,
                $COLUMN_LATITUDE REAL NOT NULL,
                $COLUMN_LONGITUDE REAL NOT NULL,
                $COLUMN_ACCURACY REAL NOT NULL,
                $COLUMN_ALTITUDE REAL NOT NULL,
                $COLUMN_SPEED REAL NOT NULL,
                $COLUMN_BEARING REAL NOT NULL,
                $COLUMN_TIMESTAMP INTEGER NOT NULL,
                $COLUMN_PROVIDER TEXT,
                $COLUMN_SENT INTEGER DEFAULT 0
            )
        """
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(CREATE_TABLE_LOCATIONS)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_LOCATIONS")
        onCreate(db)
    }

    fun insertLocation(location: Location, userName: String, birthDate: String): Long {
        val db = writableDatabase
        val values = ContentValues().apply {
            put(COLUMN_USER_NAME, userName)
            put(COLUMN_BIRTH_DATE, birthDate)
            put(COLUMN_LATITUDE, location.latitude)
            put(COLUMN_LONGITUDE, location.longitude)
            put(COLUMN_ACCURACY, location.accuracy)
            put(COLUMN_ALTITUDE, location.altitude)
            put(COLUMN_SPEED, location.speed)
            put(COLUMN_BEARING, location.bearing)
            put(COLUMN_TIMESTAMP, System.currentTimeMillis())
            put(COLUMN_PROVIDER, location.provider)
            put(COLUMN_SENT, 0) // false
        }

        return db.insert(TABLE_LOCATIONS, null, values)
    }

    fun getPendingLocations(): List<LocationData> {
        val locations = mutableListOf<LocationData>()
        val db = readableDatabase

        val cursor = db.query(
            TABLE_LOCATIONS,
            null,
            "$COLUMN_SENT = ?",
            arrayOf("0"),
            null,
            null,
            "$COLUMN_TIMESTAMP ASC"
        )

        cursor.use {
            while (it.moveToNext()) {
                val location = LocationData(
                    id = it.getLong(it.getColumnIndexOrThrow(COLUMN_ID)),
                    userName = it.getString(it.getColumnIndexOrThrow(COLUMN_USER_NAME)),
                    birthDate = it.getString(it.getColumnIndexOrThrow(COLUMN_BIRTH_DATE)),
                    latitude = it.getDouble(it.getColumnIndexOrThrow(COLUMN_LATITUDE)),
                    longitude = it.getDouble(it.getColumnIndexOrThrow(COLUMN_LONGITUDE)),
                    accuracy = it.getFloat(it.getColumnIndexOrThrow(COLUMN_ACCURACY)),
                    altitude = it.getDouble(it.getColumnIndexOrThrow(COLUMN_ALTITUDE)),
                    speed = it.getFloat(it.getColumnIndexOrThrow(COLUMN_SPEED)),
                    bearing = it.getFloat(it.getColumnIndexOrThrow(COLUMN_BEARING)),
                    timestamp = it.getLong(it.getColumnIndexOrThrow(COLUMN_TIMESTAMP)),
                    provider = it.getString(it.getColumnIndexOrThrow(COLUMN_PROVIDER)),
                    sent = false
                )
                locations.add(location)
            }
        }

        return locations
    }

    fun markLocationsAsSent(locationIds: List<Long>) {
        if (locationIds.isEmpty()) return

        val db = writableDatabase
        val placeholders = locationIds.joinToString(",") { "?" }
        val args = locationIds.map { it.toString() }.toTypedArray()

        db.execSQL(
            "UPDATE $TABLE_LOCATIONS SET $COLUMN_SENT = 1 WHERE $COLUMN_ID IN ($placeholders)",
            args
        )
    }

    fun deleteOldSentLocations(olderThanDays: Int = 7) {
        val db = writableDatabase
        val cutoffTime = System.currentTimeMillis() - (olderThanDays * 24 * 60 * 60 * 1000L)

        db.delete(
            TABLE_LOCATIONS,
            "$COLUMN_SENT = 1 AND $COLUMN_TIMESTAMP < ?",
            arrayOf(cutoffTime.toString())
        )
    }

    fun getLocationCount(): Int {
        val db = readableDatabase
        val cursor = db.rawQuery("SELECT COUNT(*) FROM $TABLE_LOCATIONS", null)
        cursor.use {
            if (it.moveToFirst()) {
                return it.getInt(0)
            }
        }
        return 0
    }

    fun getPendingLocationCount(): Int {
        val db = readableDatabase
        val cursor = db.rawQuery("SELECT COUNT(*) FROM $TABLE_LOCATIONS WHERE $COLUMN_SENT = 0", null)
        cursor.use {
            if (it.moveToFirst()) {
                return it.getInt(0)
            }
        }
        return 0
    }

    fun locationDataToJson(location: LocationData): JSONObject {
        return JSONObject().apply {
            put("user_name", location.userName)
            put("birth_date", location.birthDate)
            put("latitude", location.latitude)
            put("longitude", location.longitude)
            put("accuracy", location.accuracy)
            put("altitude", location.altitude)
            put("speed", location.speed)
            put("bearing", location.bearing)
            put("timestamp", location.timestamp)
            put("provider", location.provider)
        }
    }
}