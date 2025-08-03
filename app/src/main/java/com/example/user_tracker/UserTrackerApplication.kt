package com.example.user_tracker

import android.app.Application
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class UserTrackerApplication : Application() {

    private val applicationScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    override fun onCreate() {
        super.onCreate()

        // Verificar e tentar reenviar dados pendentes sempre que o app iniciar
        tryResendPendingUserData()

        // Verificar e tentar enviar localizações pendentes
        tryResendPendingLocations()
    }

    private fun tryResendPendingUserData() {
        applicationScope.launch {
            val prefs = getSharedPreferences("user_prefs", MODE_PRIVATE)
            val name = prefs.getString("pending_user_name", null)
            val birth = prefs.getString("pending_birth_date", null)
            val id = prefs.getString("pending_unique_id", null)

            if (name != null && birth != null && id != null) {
                try {
                    val success = sendUserDataToAPI(name, birth, id)
                    if (success) {
                        // Remover dados pendentes e marcar como enviado
                        prefs.edit().apply {
                            remove("pending_user_name")
                            remove("pending_birth_date")
                            remove("pending_unique_id")
                            putBoolean("user_data_sent", true)
                            apply()
                        }

                        println("UserTracker: Dados do usuário enviados com sucesso durante inicialização do app")
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    private fun tryResendPendingLocations() {
        applicationScope.launch {
            try {
                val database = LocationDatabase.getDatabase(this@UserTrackerApplication)
                val locationDao = database.locationDao()
                val pendingLocations = locationDao.getPendingLocations()

                if (pendingLocations.isNotEmpty()) {
                    // Enviar em lotes pequenos na inicialização
                    val batches = pendingLocations.chunked(20)

                    for (batch in batches) {
                        val success = sendLocationBatchToAPI(batch)
                        if (success) {
                            val locationIds = batch.map { it.id }
                            locationDao.markLocationsAsSent(locationIds)

                            println("UserTracker: Enviado lote de ${batch.size} localizações pendentes")
                        } else {
                            // Se falhou, parar por agora
                            break
                        }

                        // Pequeno delay entre lotes
                        delay(1000)
                    }

                    // Limpar localizações antigas enviadas
                    val calendar = java.util.Calendar.getInstance()
                    calendar.add(java.util.Calendar.DAY_OF_YEAR, -7)

                    val isoFormat = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.getDefault()).apply {
                        timeZone = java.util.TimeZone.getTimeZone("UTC")
                    }

                    val cutoffTime = isoFormat.format(calendar.time)
                    locationDao.deleteOldSentLocations(cutoffTime)
                }

            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private suspend fun sendUserDataToAPI(name: String, birth: String, uniqueId: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val url = URL("https://sua-api.com/users")
                val connection = url.openConnection() as HttpURLConnection

                connection.apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "UserTracker/1.0")
                    doOutput = true
                    connectTimeout = 10000
                    readTimeout = 10000
                }

                val json = JSONObject().apply {
                    put("nome", name)
                    put("data_nascimento", birth)
                    put("unique_id", uniqueId)
                    put("timestamp", System.currentTimeMillis())
                }

                connection.outputStream.use { os ->
                    os.write(json.toString().toByteArray())
                }

                val responseCode = connection.responseCode
                connection.disconnect()

                responseCode in 200..299

            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
        }
    }

    private suspend fun sendLocationBatchToAPI(locations: List<LocationEntity>): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val jsonArray = JSONArray()
                locations.forEach { location ->
                    jsonArray.put(location.toJson())
                }

                val url = URL("https://sua-api.com/locations")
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
    }

    override fun onTerminate() {
        super.onTerminate()
        applicationScope.cancel()
    }
}