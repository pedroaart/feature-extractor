package com.example.user_tracker

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.coroutines.resume

class TagManager(private val context: Context) {

    companion object {
        private const val API_BASE_URL = "http://ec2-18-221-205-174.us-east-2.compute.amazonaws.com:8080"
        private const val GET_USER_ENDPOINT = "$API_BASE_URL/user"
        private const val MEASUREMENT_ENDPOINT = "$API_BASE_URL/measurement"
    }

    private val fusedLocationClient: FusedLocationProviderClient by lazy {
        LocationServices.getFusedLocationProviderClient(context)
    }

    private fun getUserId(): String {
        val prefs = context.getSharedPreferences("user_prefs", Context.MODE_PRIVATE)
        return prefs.getString("user_id", "") ?: ""
    }

    private fun getDeviceId(): String {
        val prefs = context.getSharedPreferences("user_prefs", Context.MODE_PRIVATE)
        return prefs.getString("device_id", "android_device") ?: "android_device"
    }

    suspend fun getUserTags(): List<String> {
        return withContext(Dispatchers.IO) {
            try {
                val userId = getUserId()
                if (userId.isEmpty()) {
                    Log.e("TagManager", "User ID não encontrado")
                    return@withContext emptyList<String>()
                }

                val url = URL("$GET_USER_ENDPOINT?id=$userId")
                val connection = url.openConnection() as HttpURLConnection
                connection.apply {
                    requestMethod = "GET"
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("User-Agent", "UserTracker/1.0")
                    connectTimeout = 15000
                    readTimeout = 15000
                }

                val responseCode = connection.responseCode
                if (responseCode == HttpURLConnection.HTTP_OK) {
                    val response = connection.inputStream.bufferedReader().use { it.readText() }
                    connection.disconnect()

                    val userJson = JSONObject(response)
                    Log.d("TagManager", "User response: $userJson")

                    val locationsJson = userJson.optJSONObject("locations")
                    val tags = mutableListOf<String>()

                    locationsJson?.let { locations ->
                        val keys = locations.keys()
                        while (keys.hasNext()) {
                            val locationName = keys.next()
                            tags.add(locationName)
                        }
                    }

                    Log.d("TagManager", "Tags encontradas: $tags")
                    tags
                } else {
                    Log.e("TagManager", "Erro ao buscar usuário: $responseCode")
                    connection.disconnect()
                    emptyList()
                }

            } catch (e: Exception) {
                Log.e("TagManager", "Erro ao buscar tags do usuário", e)
                emptyList()
            }
        }
    }

    private suspend fun getCurrentLocation(): Location? {
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                if (!hasLocationPermissions()) {
                    Log.e("TagManager", "Sem permissões de localização")
                    continuation.resume(null)
                    return@suspendCancellableCoroutine
                }

                try {
                    // Tentar obter a última localização conhecida
                    fusedLocationClient.lastLocation.addOnSuccessListener { location ->
                        if (location != null) {
                            Log.d("TagManager", "Localização obtida: ${location.latitude}, ${location.longitude}")
                            continuation.resume(location)
                        } else {
                            // Se não há localização em cache, solicitar uma nova
                            requestCurrentLocation { newLocation ->
                                continuation.resume(newLocation)
                            }
                        }
                    }.addOnFailureListener { exception ->
                        Log.e("TagManager", "Erro ao obter localização", exception)
                        continuation.resume(null)
                    }
                } catch (e: SecurityException) {
                    Log.e("TagManager", "Erro de permissão ao obter localização", e)
                    continuation.resume(null)
                }
            }
        }
    }

    private fun requestCurrentLocation(callback: (Location?) -> Unit) {
        try {
            val locationRequest = LocationRequest.Builder(
                Priority.PRIORITY_HIGH_ACCURACY,
                1000L
            ).apply {
                setMaxUpdateDelayMillis(5000L)
            }.build()

            val locationCallback = object : LocationCallback() {
                override fun onLocationResult(locationResult: LocationResult) {
                    super.onLocationResult(locationResult)
                    fusedLocationClient.removeLocationUpdates(this)
                    val location = locationResult.lastLocation
                    Log.d("TagManager", "Nova localização obtida: ${location?.latitude}, ${location?.longitude}")
                    callback(location)
                }
            }

            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )

            // Timeout após 10 segundos
            android.os.Handler(Looper.getMainLooper()).postDelayed({
                fusedLocationClient.removeLocationUpdates(locationCallback)
                callback(null)
            }, 10000)

        } catch (e: SecurityException) {
            Log.e("TagManager", "Erro de permissão ao solicitar localização", e)
            callback(null)
        }
    }

    private fun hasLocationPermissions(): Boolean {
        val fineLocation = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val coarseLocation = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        return fineLocation || coarseLocation
    }

    suspend fun createManualMeasurement(tagName: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val userId = getUserId()
                val deviceId = getDeviceId()

                if (userId.isEmpty()) {
                    Log.e("TagManager", "User ID não encontrado")
                    return@withContext false
                }

                // Obter localização atual
                val location = getCurrentLocation()
                if (location == null) {
                    Log.e("TagManager", "Não foi possível obter a localização atual")
                    return@withContext false
                }

                // Criar timestamp atual em formato ISO 8601
                val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault()).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val currentTimestamp = isoFormat.format(Date())

                // Criar o JSON da measurement
                val measurementJson = JSONObject().apply {
                    put("timestamp", currentTimestamp)
                    put("metadata", JSONObject().apply {
                        put("userId", userId)
                        put("deviceId", deviceId)
                        put("type", "CREATED_BY_USER")
                        put("tag", tagName)
                    })
                    put("accuracy", if (location.hasAccuracy()) location.accuracy.toInt() else 5)
                    put("location", JSONObject().apply {
                        put("type", "Point")
                        put("coordinates", JSONArray().apply {
                            put(location.longitude)
                            put(location.latitude)
                        })
                    })
                }

                // Criar array com a measurement
                val measurementArray = JSONArray().apply {
                    put(measurementJson)
                }

                Log.d("User id", userId)
                Log.d("TagManager", "Enviando measurement: $measurementArray")

                // Enviar para a API
                val url = URL(MEASUREMENT_ENDPOINT)
                val connection = url.openConnection() as HttpURLConnection
                connection.apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("User-Agent", "UserTracker/1.0")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }

                // Enviar os dados
                connection.outputStream.use { os ->
                    os.write(measurementArray.toString().toByteArray())
                }

                val responseCode = connection.responseCode
                val success = responseCode == HttpURLConnection.HTTP_OK || responseCode == HttpURLConnection.HTTP_CREATED

                if (success) {
                    Log.d("TagManager", "Measurement criada com sucesso para tag '$tagName'")
                } else {
                    val errorResponse = connection.errorStream?.bufferedReader()?.use { it.readText() }
                        ?: "Código de resposta: $responseCode"
                    Log.e("TagManager", "Erro ao criar measurement: $errorResponse")
                }

                connection.disconnect()
                success

            } catch (e: Exception) {
                Log.e("TagManager", "Erro ao criar measurement manual", e)
                false
            }
        }
    }
}