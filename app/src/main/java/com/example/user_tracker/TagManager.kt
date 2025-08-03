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
        // TODO: Altere estas URLs para sua API
        private const val API_BASE_URL = "https://sua-api.com"
        private const val TAGS_ENDPOINT = "$API_BASE_URL/tags"
        private const val TAG_TIMESTAMP_ENDPOINT = "$API_BASE_URL/tag-timestamps"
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

                val url = URL("$TAGS_ENDPOINT?userId=$userId")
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

                    val jsonArray = JSONArray(response)
                    val tags = mutableListOf<Tag>()

                    for (i in 0 until jsonArray.length()) {
                        val tagJson = jsonArray.getJSONObject(i)
                        tags.add(
                            Tag(
                                id = tagJson.getString("id"),
                                name = tagJson.getString("name"),
                                description = tagJson.optString("description", null)
                            )
                        )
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

                val jsonBody = JSONObject().apply {
                    put("tagId", tagId)
                    put("tagName", tagName)
                    put("userId", userId)
                    put("timestamp", currentTimestamp)
                }

                val url = URL(TAG_TIMESTAMP_ENDPOINT)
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
                    os.write(jsonBody.toString().toByteArray())
                }

                val responseCode = connection.responseCode
                connection.disconnect()

                responseCode == HttpURLConnection.HTTP_OK || responseCode == HttpURLConnection.HTTP_CREATED

            } catch (e: Exception) {
                e.printStackTrace()
                false
            }
        }
    }
}