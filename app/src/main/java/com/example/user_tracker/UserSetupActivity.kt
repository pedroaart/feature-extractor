package com.example.user_tracker

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

class UserSetupActivity : AppCompatActivity() {

    private lateinit var etUserName: EditText
    private lateinit var etBirthDate: EditText
    private lateinit var btnSave: Button

    private val coroutineScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val API_URL = "https://sua-api.com/users" // Altere para sua URL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_user_setup)

        initViews()
        setupClickListeners()
    }

    private fun initViews() {
        etUserName = findViewById(R.id.etUserName)
        etBirthDate = findViewById(R.id.etBirthDate)
        btnSave = findViewById(R.id.btnSave)
    }

    private fun setupClickListeners() {
        btnSave.setOnClickListener {
            saveUserData()
        }
    }

    private fun saveUserData() {
        val userName = etUserName.text.toString().trim()
        val birthDate = etBirthDate.text.toString().trim()

        if (userName.isEmpty()) {
            etUserName.error = "Nome é obrigatório"
            return
        }

        if (birthDate.isEmpty()) {
            etBirthDate.error = "Data de nascimento é obrigatória"
            return
        }

        btnSave.isEnabled = false
        btnSave.text = "Salvando..."

        saveDataLocally(userName, birthDate)
        sendDataToAPI(userName, birthDate)
    }

    private fun saveDataLocally(userName: String, birthDate: String) {
        val prefs = getSharedPreferences("user_prefs", Context.MODE_PRIVATE)
        prefs.edit().apply {
            putString("user_name", userName)
            putString("birth_date", birthDate)
            putBoolean("is_first_time", false)
            apply()
        }
    }

    private fun sendDataToAPI(userName: String, birthDate: String) {
        coroutineScope.launch {
            try {
                val uniqueId = getUniqueDeviceId()
                val success = withContext(Dispatchers.IO) {
                    makeAPICall(userName, birthDate, uniqueId)
                }

                if (success) {
                    clearPendingData()
                    Toast.makeText(this@UserSetupActivity, "Dados salvos e enviados com sucesso!", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    savePendingData(userName, birthDate, uniqueId)
                    Toast.makeText(this@UserSetupActivity, "Dados salvos localmente. Erro ao enviar para servidor.", Toast.LENGTH_LONG).show()
                    finish()
                }
            } catch (e: Exception) {
                savePendingData(userName, birthDate, getUniqueDeviceId())
                Toast.makeText(this@UserSetupActivity, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                finish()
            } finally {
                btnSave.isEnabled = true
                btnSave.text = "Salvar"
            }
        }
    }

    private fun savePendingData(userName: String, birthDate: String, uniqueId: String) {
        val prefs = getSharedPreferences("user_prefs", Context.MODE_PRIVATE)
        prefs.edit().apply {
            putString("pending_user_name", userName)
            putString("pending_birth_date", birthDate)
            putString("pending_unique_id", uniqueId)
            apply()
        }
    }

    private fun clearPendingData() {
        val prefs = getSharedPreferences("user_prefs", Context.MODE_PRIVATE)
        prefs.edit().apply {
            remove("pending_user_name")
            remove("pending_birth_date")
            remove("pending_unique_id")
            apply()
        }
    }

    private suspend fun makeAPICall(nome: String, dataNascimento: String, uniqueId: String): Boolean {
        return try {
            val url = URL(API_URL)
            val connection = url.openConnection() as HttpURLConnection

            connection.apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
            }

            val jsonObject = JSONObject().apply {
                put("nome", nome)
                put("data_nascimento", dataNascimento)
                put("unique_id", uniqueId)
            }

            val outputStream = OutputStreamWriter(connection.outputStream)
            outputStream.write(jsonObject.toString())
            outputStream.flush()
            outputStream.close()

            val responseCode = connection.responseCode
            connection.disconnect()

            responseCode in 200..299
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    @SuppressLint("HardwareIds")
    private fun getUniqueDeviceId(): String {
        val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        return "ANDROID_ID_$androidId"
    }

    override fun onBackPressed() {
        Toast.makeText(this, "Por favor, preencha os dados para continuar", Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        super.onDestroy()
        coroutineScope.cancel()
    }
}
