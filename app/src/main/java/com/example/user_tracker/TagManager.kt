package com.example.user_tracker

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

data class Tag(
    val id: String,
    val name: String,
    val description: String? = null
)

class TagManager(private val context: Context) {

    companion object {
        private const val API_BASE_URL = "http://ec2-18-221-205-174.us-east-2.compute.amazonaws.com:8080"
        private const val GET_USER_ENDPOINT = "$API_BASE_URL/measurement"
        private const val UPDATE_TAG_ENDPOINT = "$API_BASE_URL/measurement"
    }

    private fun getUserId(): String {
        val prefs = context.getSharedPreferences("user_prefs", Context.MODE_PRIVATE)
        return prefs.getString("user_id", "") ?: ""
    }

    suspend fun getUserTags(): List<Tag> {
        return withContext(Dispatchers.IO) {
            try {
                val userId = getUserId()
                if (userId.isEmpty()) {
                    return@withContext emptyList<Tag>()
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
                    val locationsJson = userJson.optJSONObject("locations")
                    val tags = mutableListOf<Tag>()

                    // Extrair tags dos locations
                    locationsJson?.let { locations ->
                        val keys = locations.keys()
                        while (keys.hasNext()) {
                            val locationName = keys.next()
                            val locationData = locations.getJSONObject(locationName)
                            val coordinates = locationData.getJSONArray("coordinates")

                            tags.add(
                                Tag(
                                    id = locationName,
                                    name = locationName.replaceFirstChar { it.uppercase() },
                                    description = "Lat: ${coordinates.getDouble(0)}, Lng: ${coordinates.getDouble(1)}"
                                )
                            )
                        }
                    }

                    tags
                } else {
                    connection.disconnect()
                    emptyList()
                }

            } catch (e: Exception) {
                e.printStackTrace()
                emptyList()
            }
        }
    }

    suspend fun sendTagTimestamp(tagId: String, tagName: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val userId = getUserId()
                if (userId.isEmpty()) {
                    return@withContext false
                }

                // Criar timestamp atual em formato ISO 8601
                val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.getDefault()).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val currentTimestamp = isoFormat.format(Date())

                // Para agora, vamos simular o envio do timestamp
                // Você pode implementar um endpoint específico na sua API para receber timestamps
                println("Timestamp enviado para tag '$tagName' (ID: $tagId): $currentTimestamp")

                // Simulando sucesso - você pode implementar a chamada real da API aqui
                true

            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
        }
    }
}