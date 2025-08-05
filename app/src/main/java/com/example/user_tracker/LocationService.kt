package com.example.user_tracker

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs

class LocationService : Service() {

    companion object {
        const val ACTION_START_TRACKING = "START_TRACKING"
        const val ACTION_STOP_TRACKING = "STOP_TRACKING"

        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "location_service_channel"

        // Configuração simples - intervalo fixo
        private const val LOCATION_INTERVAL = 10000L // 10 segundos
        private const val FASTEST_INTERVAL = 5000L // 5 segundos

        private const val BATCH_SEND_INTERVAL = 120000L // 2 minutos
        private const val API_BASE_URL = "http://ec2-18-221-205-174.us-east-2.compute.amazonaws.com:8080"
        private const val LOCATION_ENDPOINT = "$API_BASE_URL/measurement"

        // Filtros básicos apenas
        private const val MAX_ACCURACY = 100f // Rejeitar se acurácia > 100m
        private const val MAX_ACCURACY_JUMP = 200f // Máximo salto de acurácia permitido

        private const val MAX_PENDING_LOCATIONS = 500
        private const val CLEANUP_DAYS = 2
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationRequest: LocationRequest
    private lateinit var locationCallback: LocationCallback
    private lateinit var database: LocationDatabase
    private lateinit var locationDao: LocationDao
    private lateinit var wakeLock: PowerManager.WakeLock

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var isTracking = false
    private var batchSendJob: Job? = null
    private var cleanupJob: Job? = null
    private var lastLocationTime = 0L
    private var lastBatchSendTime = 0L

    override fun onCreate() {
        super.onCreate()

        createNotificationChannel()
        initializeLocationServices()
        initializeWakeLock()

        database = LocationDatabase.getDatabase(this)
        locationDao = database.locationDao()

        // Limpar dados antigos na inicialização
        serviceScope.launch {
            cleanupOldData()
        }
    }

    private fun initializeWakeLock() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "UserTracker::LocationWakeLock"
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Rastreamento de Localização",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Coleta contínua de localização para pesquisa"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }

            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun initializeLocationServices() {
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        // Configuração simples e fixa
        locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_BALANCED_POWER_ACCURACY,
            LOCATION_INTERVAL
        ).apply {
            setMinUpdateIntervalMillis(FASTEST_INTERVAL)
            setMaxUpdateDelayMillis(LOCATION_INTERVAL * 2)
            setWaitForAccurateLocation(false)
        }.build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                super.onLocationResult(locationResult)

                locationResult.lastLocation?.let { location ->
                    Log.d("LocationService", "📍 New location: " +
                            "Lat=${String.format("%.6f", location.latitude)}, " +
                            "Lng=${String.format("%.6f", location.longitude)}, " +
                            "Acc=${location.accuracy}m, " +
                            "Time=${Date(location.time)}"
                    )

                    if (isLocationValid(location)) {
                        Log.d("LocationService", "✅ Location accepted")
                        lastLocationTime = System.currentTimeMillis()
                        handleLocationUpdate(location)
                    } else {
                        Log.d("LocationService", "❌ Location rejected - Acc: ${location.accuracy}m")
                    }
                }
            }
        }
    }

    private fun isLocationValid(location: Location): Boolean {
        // Filtro único: apenas acurácia
        if (location.accuracy > MAX_ACCURACY) {
            Log.d("LocationService", "❌ REJECTED: Poor accuracy (${location.accuracy}m > ${MAX_ACCURACY}m)")
            return false
        }

        return true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_TRACKING -> startLocationTracking()
            ACTION_STOP_TRACKING -> stopLocationTracking()
        }

        return START_STICKY
    }

    private fun startLocationTracking() {
        if (isTracking) return

        if (!hasLocationPermissions()) {
            stopSelf()
            return
        }

        try {
            isTracking = true

            if (!wakeLock.isHeld) {
                wakeLock.acquire(10*60*1000L)
            }

            startForeground(NOTIFICATION_ID, createNotification())

            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )

            startBatchSendJob()
            startCleanupJob()

            // Tentar enviar pendentes
            serviceScope.launch {
                sendPendingLocations()
            }

            getCurrentLocation()

        } catch (e: SecurityException) {
            Log.e("LocationService", "Security exception", e)
            stopSelf()
        }
    }

    private fun stopLocationTracking() {
        if (!isTracking) return

        isTracking = false
        fusedLocationClient.removeLocationUpdates(locationCallback)

        batchSendJob?.cancel()
        cleanupJob?.cancel()

        if (wakeLock.isHeld) {
            wakeLock.release()
        }

        // Enviar pendentes antes de parar
        serviceScope.launch {
            sendPendingLocations()
            cleanupOldData()
        }

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startBatchSendJob() {
        batchSendJob?.cancel()
        batchSendJob = serviceScope.launch {
            Log.d("LocationService", "🚀 Batch send job started")
            while (isActive && isTracking) {
                try {
                    Log.d("LocationService", "⏰ Sending batch...")
                    lastBatchSendTime = System.currentTimeMillis()
                    sendPendingLocations()
                    Log.d("LocationService", "✅ Batch sent, waiting ${BATCH_SEND_INTERVAL/1000}s")
                    delay(BATCH_SEND_INTERVAL)
                } catch (e: Exception) {
                    Log.e("LocationService", "❌ Error in batch send", e)
                    delay(BATCH_SEND_INTERVAL)
                }
            }
        }
    }

    private fun startCleanupJob() {
        cleanupJob?.cancel()
        cleanupJob = serviceScope.launch {
            while (isActive && isTracking) {
                try {
                    cleanupOldData()
                    delay(3600000L) // Limpar a cada hora
                } catch (e: Exception) {
                    Log.e("LocationService", "Error in cleanup", e)
                    delay(3600000L)
                }
            }
        }
    }

    private fun getCurrentLocation() {
        if (!hasLocationPermissions()) return

        try {
            fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                location?.let {
                    if (isLocationValid(it)) {
                        handleLocationUpdate(it)
                    }
                }
            }
        } catch (e: SecurityException) {
            Log.e("LocationService", "Security exception getting current location", e)
        }
    }

    private fun handleLocationUpdate(location: Location) {
        serviceScope.launch {
            try {
                val userId = getUserId()
                if (userId.isEmpty()) {
                    Log.w("LocationService", "⚠️ User ID not found")
                    return@launch
                }

                val locationEntity = createLocationEntity(location, userId)
                locationDao.insertLocation(locationEntity)

                val pendingCount = locationDao.getPendingLocationCount()
                val totalCount = locationDao.getTotalLocationCount()

                Log.d("LocationService", "💾 Location saved - Total: $totalCount, Pending: $pendingCount")

                updateNotification("Coletadas: $totalCount | Pendentes: $pendingCount | Acc: ${location.accuracy.toInt()}m")

                // Forçar envio se muitas pendentes
                if (pendingCount > MAX_PENDING_LOCATIONS) {
                    Log.w("LocationService", "⚠️ Too many pending ($pendingCount), forcing send")
                    sendPendingLocations()
                }

            } catch (e: Exception) {
                Log.e("LocationService", "💥 Error handling location", e)
            }
        }
    }

    private fun createLocationEntity(location: Location, userId: String): LocationEntity {
        // Usar horário local mas no formato ISO 8601 correto
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.getDefault()).apply {
            timeZone = TimeZone.getDefault() // Usa o fuso horário do dispositivo
        }

        // Usar o timestamp real do GPS, não o sistema
        val locationTime = if (location.time > 0) location.time else System.currentTimeMillis()

        val formattedTime = isoFormat.format(Date(locationTime))

        Log.d("LocationService", "📅 Local time with timezone: ${formattedTime}")

        return LocationEntity(
            id = 0,
            userId = userId,
            latitude = location.latitude,
            longitude = location.longitude,
            accuracy = location.accuracy,
            timestamp = formattedTime,
            sent = false
        )
    }

    private suspend fun sendPendingLocations() {
        withContext(Dispatchers.IO) {
            try {
                val pendingLocations = locationDao.getPendingLocations()

                if (pendingLocations.isEmpty()) {
                    Log.d("LocationService", "📭 No pending locations")
                    return@withContext
                }

                Log.d("LocationService", "📤 Sending ${pendingLocations.size} locations")

                // Enviar em lotes de 50
                val batchSize = 50
                val batches = pendingLocations.chunked(batchSize)
                var totalSent = 0

                for ((batchIndex, batch) in batches.withIndex()) {
                    Log.d("LocationService", "📦 Sending batch ${batchIndex + 1}/${batches.size}")

                    val success = sendLocationBatchToAPI(batch)
                    if (success) {
                        val locationIds = batch.map { it.id }
                        locationDao.markLocationsAsSent(locationIds)
                        totalSent += batch.size
                        Log.d("LocationService", "✅ Batch sent - Total: $totalSent")
                    } else {
                        Log.w("LocationService", "❌ Batch failed, stopping")
                        break
                    }

                    delay(1000) // Pausa entre lotes
                }

                if (totalSent > 0) {
                    val remainingCount = locationDao.getPendingLocationCount()
                    Log.d("LocationService", "📊 Sent: $totalSent, Remaining: $remainingCount")
                    updateNotification("✅ Enviadas: $totalSent | Pendentes: $remainingCount")
                }

            } catch (e: Exception) {
                Log.e("LocationService", "💥 Error sending locations", e)
            }
        }
    }

    private suspend fun sendLocationBatchToAPI(locations: List<LocationEntity>): Boolean {
        return try {
            val jsonArray = JSONArray()
            locations.forEach { location ->
                jsonArray.put(location.toJson())
            }

            val url = URL(LOCATION_ENDPOINT)
            val connection = url.openConnection() as HttpURLConnection
            connection.apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "UserTracker/1.0")
                doOutput = true
                connectTimeout = 30000
                readTimeout = 30000
            }

            connection.outputStream.use { os ->
                os.write(jsonArray.toString().toByteArray())
            }

            val responseCode = connection.responseCode
            Log.d("LocationService", "📨 API Response: $responseCode")

            connection.disconnect()
            responseCode == HttpURLConnection.HTTP_OK

        } catch (e: Exception) {
            Log.e("LocationService", "💥 API Error", e)
            false
        }
    }

    private suspend fun cleanupOldData() {
        try {
            val calendar = Calendar.getInstance()
            calendar.add(Calendar.DAY_OF_YEAR, -CLEANUP_DAYS)

            val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault()).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }

            val cutoffTime = isoFormat.format(calendar.time)
            val deletedCount = locationDao.deleteOldSentLocations(cutoffTime)

            if (deletedCount > 0) {
                Log.d("LocationService", "🗑️ Cleaned $deletedCount old locations")
            }
        } catch (e: Exception) {
            Log.e("LocationService", "Error cleaning data", e)
        }
    }

    private fun getUserId(): String {
        val prefs = getSharedPreferences("user_prefs", MODE_PRIVATE)
        return prefs.getString("user_id", "") ?: ""
    }

    private fun hasLocationPermissions(): Boolean {
        val fineLocation = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val coarseLocation = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        return fineLocation || coarseLocation
    }

    private fun createNotification(): Notification {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, LocationService::class.java).apply {
            action = ACTION_STOP_TRACKING
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Coleta de Localização")
            .setContentText("Coletando dados...")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pendingIntent)
            .addAction(
                android.R.drawable.ic_media_pause,
                "Parar",
                stopPendingIntent
            )
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setAutoCancel(false)
            .build()
    }

    private fun updateNotification(text: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Coleta de Localização")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(false)
            .build()

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()

        batchSendJob?.cancel()
        cleanupJob?.cancel()

        if (wakeLock.isHeld) {
            wakeLock.release()
        }

        serviceScope.launch {
            sendPendingLocations()
            cleanupOldData()
        }.invokeOnCompletion {
            serviceScope.cancel()
        }

        fusedLocationClient.removeLocationUpdates(locationCallback)

        val prefs = getSharedPreferences("tracking_prefs", MODE_PRIVATE)
        prefs.edit().putBoolean("is_tracking", false).apply()
    }
}