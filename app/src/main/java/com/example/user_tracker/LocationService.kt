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

        // Intervalos adaptativos baseados no movimento
        private const val INTERVAL_STOPPED = 30000L // 30 segundos parado (para detectar paradas)
        private const val INTERVAL_WALKING = 15000L // 15 segundos a pé
        private const val INTERVAL_VEHICLE = 5000L // 5 segundos em veículo
        private const val FASTEST_INTERVAL = 3000L // 3 segundos para mudanças rápidas

        private const val BATCH_SEND_INTERVAL = 120000L // 2 minutos
        private const val API_BASE_URL = "http://ec2-18-221-205-174.us-east-2.compute.amazonaws.com:8080"
        private const val LOCATION_ENDPOINT = "$API_BASE_URL/measurement"

        // Thresholds para detectar tipo de movimento
        private const val SPEED_STOPPED = 1f // <1 m/s = parado/trânsito
        private const val SPEED_WALKING = 4f // <4 m/s = a pé
        private const val SPEED_VEHICLE = 4f // >=4 m/s = veículo

        // Filtros adaptativos
        private const val MAX_ACCURACY = 100f
        private const val ACCURACY_DIFF_THRESHOLD = 50f
        private const val MIN_DISTANCE_STOPPED = 10f // Mais sensível para detectar paradas
        private const val MIN_DISTANCE_MOVING = 5f // Sensível em movimento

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
    private var lastAccuracy: Float? = null
    private var lastLocation: Location? = null
    private var currentInterval = INTERVAL_WALKING // Começa com intervalo médio
    private var movementType = "WALKING" // STOPPED, WALKING, VEHICLE
    private var consecutiveStoppedCount = 0 // Contador para confirmar parada
    private val MIN_STOPPED_CONFIRMATIONS = 2 // Mínimo de confirmações para considerar parado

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

        // Configuração adaptativa - começa com intervalo médio
        locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_BALANCED_POWER_ACCURACY,
            currentInterval
        ).apply {
            setMinUpdateIntervalMillis(FASTEST_INTERVAL)
            setMaxUpdateDelayMillis(currentInterval * 2)
            setWaitForAccurateLocation(false)
        }.build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                super.onLocationResult(locationResult)

                locationResult.lastLocation?.let { location ->
                    if (isLocationValid(location)) {
                        detectMovementAndAdjustInterval(location)
                        handleLocationUpdate(location)
                        lastAccuracy = location.accuracy
                        lastLocation = location
                    } else {
                        Log.d("LocationService", "Location rejected - Acc: ${location.accuracy}m, Type: $movementType")
                    }
                }
            }
        }
    }

    private fun detectMovementAndAdjustInterval(location: Location) {
        val speed = if (location.hasSpeed()) location.speed else calculateSpeed(location)

        // Detectar tipo de movimento baseado na velocidade
        val detectedMovement = when {
            speed < SPEED_STOPPED -> "STOPPED"
            speed < SPEED_WALKING -> "WALKING"
            else -> "VEHICLE"
        }

        // Lógica para confirmar paradas (evita oscilações)
        val newMovementType = when {
            detectedMovement == "STOPPED" -> {
                consecutiveStoppedCount++
                if (consecutiveStoppedCount >= MIN_STOPPED_CONFIRMATIONS || movementType == "STOPPED") {
                    "STOPPED"
                } else {
                    movementType // Mantém estado anterior até confirmar
                }
            }
            else -> {
                consecutiveStoppedCount = 0 // Reset contador
                detectedMovement
            }
        }

        val newInterval = when (newMovementType) {
            "STOPPED" -> INTERVAL_STOPPED   // 30 segundos - frequente para detectar paradas
            "WALKING" -> INTERVAL_WALKING   // 15 segundos
            "VEHICLE" -> INTERVAL_VEHICLE   // 5 segundos
            else -> INTERVAL_WALKING
        }

        // Só atualiza se mudou significativamente
        if (newMovementType != movementType || kotlin.math.abs(newInterval - currentInterval) > 5000) {
            val previousType = movementType
            movementType = newMovementType
            currentInterval = newInterval
            updateLocationRequest()

            // Log mais detalhado para detectar paradas
            Log.d("LocationService",
                "Movement change: $previousType → $movementType | " +
                        "Speed: ${String.format("%.2f", speed)}m/s | " +
                        "Interval: ${currentInterval/1000}s | " +
                        "Stopped confirmations: $consecutiveStoppedCount"
            )
        }
    }

    private fun calculateSpeed(location: Location): Float {
        lastLocation?.let { lastLoc ->
            val distance = location.distanceTo(lastLoc)
            val timeDiff = (location.time - lastLoc.time) / 1000f
            return if (timeDiff > 0) distance / timeDiff else 0f
        }
        return 0f
    }

    private fun updateLocationRequest() {
        try {
            fusedLocationClient.removeLocationUpdates(locationCallback)

            locationRequest = LocationRequest.Builder(
                Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                currentInterval
            ).apply {
                setMinUpdateIntervalMillis(FASTEST_INTERVAL)
                setMaxUpdateDelayMillis(currentInterval * 2)
                setWaitForAccurateLocation(false)
            }.build()

            if (hasLocationPermissions()) {
                fusedLocationClient.requestLocationUpdates(
                    locationRequest,
                    locationCallback,
                    Looper.getMainLooper()
                )
            }
        } catch (e: SecurityException) {
            Log.e("LocationService", "Error updating location request", e)
        }
    }

    private fun isLocationValid(location: Location): Boolean {
        // Verificar acurácia
        if (location.accuracy > MAX_ACCURACY) {
            return false
        }

        // Verificar diferença de acurácia
        lastAccuracy?.let { lastAcc ->
            val accuracyDiff = abs(location.accuracy - lastAcc)
            if (accuracyDiff > ACCURACY_DIFF_THRESHOLD) {
                return false
            }
        }

        // Filtro de distância adaptativo baseado no movimento
        lastLocation?.let { lastLoc ->
            val distance = location.distanceTo(lastLoc)
            val minDistance = if (movementType == "STOPPED") MIN_DISTANCE_STOPPED else MIN_DISTANCE_MOVING
            if (distance < minDistance) {
                return false
            }
        }

        return true
    }

    private fun getDistanceFromLast(location: Location): Float {
        return lastLocation?.distanceTo(location) ?: 0f
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_TRACKING -> startLocationTracking()
            ACTION_STOP_TRACKING -> stopLocationTracking()
        }

        return START_STICKY // Reiniciar se morto pelo sistema
    }

    private fun startLocationTracking() {
        if (isTracking) return

        if (!hasLocationPermissions()) {
            stopSelf()
            return
        }

        try {
            isTracking = true

            // Adquirir wake lock para manter o serviço ativo
            if (!wakeLock.isHeld) {
                wakeLock.acquire(10*60*1000L /*10 minutes*/)
            }

            startForeground(NOTIFICATION_ID, createNotification())

            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )

            // Iniciar jobs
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

        // Cancelar jobs
        batchSendJob?.cancel()
        cleanupJob?.cancel()

        // Liberar wake lock
        if (wakeLock.isHeld) {
            wakeLock.release()
        }

        // Tentar enviar pendentes antes de parar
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
            while (isActive && isTracking) {
                try {
                    sendPendingLocations()
                    delay(BATCH_SEND_INTERVAL)
                } catch (e: Exception) {
                    Log.e("LocationService", "Error in batch send job", e)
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
                    Log.e("LocationService", "Error in cleanup job", e)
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
                        detectMovementAndAdjustInterval(it)
                        handleLocationUpdate(it)
                        lastAccuracy = it.accuracy
                        lastLocation = it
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
                    Log.w("LocationService", "User ID not found")
                    return@launch
                }

                val locationEntity = createLocationEntity(location, userId)
                locationDao.insertLocation(locationEntity)

                val pendingCount = locationDao.getPendingLocationCount()
                val totalCount = locationDao.getTotalLocationCount()

                updateNotification("$movementType | Coletadas: $totalCount | Pendentes: $pendingCount | Acc: ${location.accuracy.toInt()}m | ${String.format("%.1f", calculateSpeed(location))}m/s")

                // Verificar se não estamos acumulando muitas localizações pendentes
                if (pendingCount > MAX_PENDING_LOCATIONS) {
                    Log.w("LocationService", "Too many pending locations, forcing send")
                    sendPendingLocations()
                }

            } catch (e: Exception) {
                Log.e("LocationService", "Error handling location update", e)
                updateNotification("Erro ao salvar localização")
            }
        }
    }

    private fun createLocationEntity(location: Location, userId: String): LocationEntity {
        val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

        return LocationEntity(
            id = 0,
            userId = userId,
            latitude = location.latitude,
            longitude = location.longitude,
            accuracy = location.accuracy,
            timestamp = isoFormat.format(Date(location.time)),
            sent = false
        )
    }

    private suspend fun sendPendingLocations() {
        withContext(Dispatchers.IO) {
            try {
                val pendingLocations = locationDao.getPendingLocations()

                if (pendingLocations.isEmpty()) {
                    return@withContext
                }

                Log.d("LocationService", "Sending ${pendingLocations.size} pending locations")

                // Enviar em lotes menores para economizar memória
                val batchSize = 20
                val batches = pendingLocations.chunked(batchSize)
                var totalSent = 0

                for (batch in batches) {
                    val success = sendLocationBatchToAPI(batch)
                    if (success) {
                        val locationIds = batch.map { it.id }
                        locationDao.markLocationsAsSent(locationIds)
                        totalSent += batch.size

                        Log.d("LocationService", "Sent batch of ${batch.size}, total: $totalSent")
                    } else {
                        Log.w("LocationService", "Failed to send batch, stopping")
                        break
                    }

                    // Pequena pausa entre lotes
                    delay(1000)
                }

                if (totalSent > 0) {
                    val remainingCount = locationDao.getPendingLocationCount()
                    updateNotification("Enviadas: $totalSent | Pendentes: $remainingCount")
                }

            } catch (e: Exception) {
                Log.e("LocationService", "Error sending pending locations", e)
                updateNotification("Erro no envio")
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
                connectTimeout = 30000 // Aumentar timeout para redes lentas
                readTimeout = 30000
            }

            connection.outputStream.use { os ->
                os.write(jsonArray.toString().toByteArray())
            }

            val responseCode = connection.responseCode
            Log.d("LocationService", "API Response: $responseCode")

            connection.disconnect()

            responseCode == HttpURLConnection.HTTP_OK

        } catch (e: Exception) {
            Log.e("LocationService", "Error sending to API", e)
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
                Log.d("LocationService", "Cleaned up $deletedCount old locations")
            }
        } catch (e: Exception) {
            Log.e("LocationService", "Error cleaning up old data", e)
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
            .setContentTitle("Coleta de Localização Ativa")
            .setContentText("Coletando dados para pesquisa...")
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