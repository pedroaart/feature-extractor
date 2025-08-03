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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

class LocationService : Service() {

    companion object {
        const val ACTION_START_TRACKING = "START_TRACKING"
        const val ACTION_STOP_TRACKING = "STOP_TRACKING"

        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "location_service_channel"
        private const val LOCATION_UPDATE_INTERVAL = 3000L // 3 segundos
        private const val FASTEST_UPDATE_INTERVAL = 1500L // 1.5 segundos
        private const val BATCH_SEND_INTERVAL = 10000L // 10 segundos

        // URL correta da API
        private const val API_BASE_URL = "http://ec2-18-221-205-174.us-east-2.compute.amazonaws.com:8080"
        private const val LOCATION_ENDPOINT = "$API_BASE_URL/locations"
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationRequest: LocationRequest
    private lateinit var locationCallback: LocationCallback
    private lateinit var database: LocationDatabase
    private lateinit var locationDao: LocationDao
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var isTracking = false
    private var batchSendJob: Job? = null

    override fun onCreate() {
        super.onCreate()

        createNotificationChannel()
        initializeLocationServices()

        // Inicializar Room database
        database = LocationDatabase.getDatabase(this)
        locationDao = database.locationDao()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Serviço de Localização",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Notificações do serviço de rastreamento de localização"
                setSound(null, null)
                enableVibration(false)
            }

            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun initializeLocationServices() {
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            LOCATION_UPDATE_INTERVAL
        ).apply {
            setMinUpdateIntervalMillis(FASTEST_UPDATE_INTERVAL)
            setMaxUpdateDelayMillis(LOCATION_UPDATE_INTERVAL * 2)
        }.build()

        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                super.onLocationResult(locationResult)

                locationResult.lastLocation?.let { location ->
                    handleLocationUpdate(location)
                }
            }
        }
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
            startForeground(NOTIFICATION_ID, createNotification())

            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )

            // Iniciar o job de envio em lote
            startBatchSendJob()

            // Tentar enviar localizações pendentes imediatamente
            serviceScope.launch {
                sendPendingLocations()
            }

            // Obter localização atual imediatamente
            getCurrentLocation()

        } catch (e: SecurityException) {
            e.printStackTrace()
            stopSelf()
        }
    }

    private fun stopLocationTracking() {
        if (!isTracking) return

        isTracking = false
        fusedLocationClient.removeLocationUpdates(locationCallback)

        // Cancelar o job de envio em lote
        batchSendJob?.cancel()

        // Tentar enviar localizações pendentes antes de parar
        serviceScope.launch {
            sendPendingLocations()
            // Limpar localizações enviadas antigas (7 dias)
            cleanOldLocations()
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
                    e.printStackTrace()
                    delay(BATCH_SEND_INTERVAL)
                }
            }
        }
    }

    private fun getCurrentLocation() {
        try {
            fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                location?.let {
                    handleLocationUpdate(it)
                }
            }
        } catch (e: SecurityException) {
            e.printStackTrace()
        }
    }

    private fun handleLocationUpdate(location: Location) {
        serviceScope.launch {
            try {
                val userId = getUserId()
                val locationEntity = createLocationEntity(location, userId, "android_device")

                locationDao.insertLocation(locationEntity)

                val pendingCount = locationDao.getPendingLocationCount()
                updateNotification("Localizações pendentes: $pendingCount | Última: ${getCurrentTime()}")

            } catch (e: Exception) {
                e.printStackTrace()
                updateNotification("Erro ao salvar localização")
            }
        }
    }

    private suspend fun sendPendingLocations() {
        withContext(Dispatchers.IO) {
            try {
                val pendingLocations = locationDao.getPendingLocations()

                if (pendingLocations.isEmpty()) {
                    return@withContext
                }

                // Enviar em lotes (máximo 50 por vez)
                val batchSize = 50
                val batches = pendingLocations.chunked(batchSize)

                for (batch in batches) {
                    val success = sendLocationBatchToAPI(batch)
                    if (success) {
                        // Marcar como enviadas
                        val locationIds = batch.map { it.id }
                        locationDao.markLocationsAsSent(locationIds)

                        // Atualizar notificação
                        val remainingCount = locationDao.getPendingLocationCount()
                        updateNotification("Localizações pendentes: $remainingCount | Enviado lote: ${batch.size}")
                    } else {
                        // Se falhou, parar de tentar outros lotes por agora
                        break
                    }
                }

            } catch (e: Exception) {
                e.printStackTrace()
                updateNotification("Erro no envio de localizações")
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
                connectTimeout = 15000
                readTimeout = 15000
            }

            connection.outputStream.use { os ->
                os.write(jsonArray.toString().toByteArray())
            }

            val responseCode = connection.responseCode
            connection.disconnect()

            responseCode == HttpURLConnection.HTTP_OK

        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    private suspend fun cleanOldLocations() {
        try {
            val calendar = Calendar.getInstance()
            calendar.add(Calendar.DAY_OF_YEAR, -7) // 7 dias atrás

            val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault()).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }

            val cutoffTime = isoFormat.format(calendar.time)
            locationDao.deleteOldSentLocations(cutoffTime)
        } catch (e: Exception) {
            e.printStackTrace()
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
            .setContentTitle("Rastreamento Ativo")
            .setContentText("Coletando localização...")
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
            .build()
    }

    private fun updateNotification(text: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Rastreamento Ativo")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(NOTIFICATION_ID, notification)
    }

    private fun getCurrentTime(): String {
        val format = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        return format.format(Date())
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()

        batchSendJob?.cancel()

        serviceScope.launch {
            sendPendingLocations()
            cleanOldLocations()
            serviceScope.cancel()
        }

        fusedLocationClient.removeLocationUpdates(locationCallback)

        val prefs = getSharedPreferences("tracking_prefs", MODE_PRIVATE)
        prefs.edit().putBoolean("is_tracking", false).apply()
    }
}