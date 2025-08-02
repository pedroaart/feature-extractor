package com.example.user_tracker

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

class UserSetupActivity : AppCompatActivity() {

    private lateinit var etUserName: EditText
    private lateinit var etBirthDate: EditText
    private lateinit var btnSave: Button
    private lateinit var btnRetryPending: Button

    private val coroutineScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val API_URL = "http://ec2-18-221-205-174.us-east-2.compute.amazonaws.com:8080/user"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_user_setup)

        initViews()
        setupDateMask()
        setupClickListeners()

        // Tentar reenviar dados pendentes se existirem
        checkAndRetryPendingData()
    }

    private fun initViews() {
        etUserName = findViewById(R.id.etUserName)
        etBirthDate = findViewById(R.id.etBirthDate)
        btnSave = findViewById(R.id.btnSave)
        btnRetryPending = findViewById(R.id.btnRetryPending)

        // Inicialmente oculto, só aparece se houver dados pendentes
        btnRetryPending.visibility = android.view.View.GONE
    }

    private fun setupDateMask() {
        etBirthDate.addTextChangedListener(object : TextWatcher {
            private var isUpdating = false
            private val mask = "##/##/####"

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) {
                if (isUpdating) return

                isUpdating = true

                val str = s.toString().replace(Regex("[^\\d]"), "")
                var formatted = ""

                var i = 0
                for (m in mask.toCharArray()) {
                    if (m != '#' && i < str.length) {
                        formatted += m
                    } else if (i < str.length) {
                        formatted += str[i]
                        i++
                    } else {
                        break
                    }
                }

                s?.replace(0, s.length, formatted)
                isUpdating = false
            }
        })
    }

    private fun setupClickListeners() {
        btnSave.setOnClickListener {
            saveUserData()
        }

        btnRetryPending.setOnClickListener {
            retryPendingDataManually()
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

        if (!isValidDate(birthDate)) {
            etBirthDate.error = "Data inválida. Use o formato DD/MM/AAAA"
            return
        }

        btnSave.isEnabled = false
        btnSave.text = "Salvando..."

        val formattedDate = formatDateForAPI(birthDate)

        saveDataLocally(userName, birthDate)
        sendDataToAPI(userName, formattedDate)
    }

    private fun isValidDate(date: String): Boolean {
        if (date.length != 10) return false

        try {
            val parts = date.split("/")
            if (parts.size != 3) return false

            val day = parts[0].toInt()
            val month = parts[1].toInt()
            val year = parts[2].toInt()

            if (day < 1 || day > 31) return false
            if (month < 1 || month > 12) return false
            if (year < 1900 || year > Calendar.getInstance().get(Calendar.YEAR)) return false

            // Verificação mais rigorosa usando Calendar
            val calendar = Calendar.getInstance()
            calendar.isLenient = false
            calendar.set(year, month - 1, day)
            calendar.time // Isso lançará exceção se a data for inválida

            return true
        } catch (e: Exception) {
            return false
        }
    }

    private fun formatDateForAPI(date: String): String {
        // Converte DD/MM/AAAA para AAAA-MM-DD
        val parts = date.split("/")
        return "${parts[2]}-${parts[1]}-${parts[0]}"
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
        Log.d("UserSetupActivity", "Iniciando envio de dados")
        coroutineScope.launch {
            try {
                Log.d("UserSetupActivity", "Coroutine iniciada")
                val uniqueId = getUniqueDeviceId()
                Log.d("UserSetupActivity", "uniqueId: $uniqueId")

                val success = withContext(Dispatchers.IO) {
                    Log.d("UserSetupActivity", "Chamando makeAPICallWithRetry")
                    makeAPICallWithRetry(userName, birthDate, uniqueId)
                }

                Log.d("UserSetupActivity", "makeAPICallWithRetry retornou: $success")

                if (success) {
                    clearPendingData()
                    Toast.makeText(this@UserSetupActivity, "Dados salvos e enviados com sucesso!", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    savePendingData(userName, birthDate, uniqueId)
                    Toast.makeText(this@UserSetupActivity, "Dados salvos localmente. Tentaremos enviar novamente mais tarde.", Toast.LENGTH_LONG).show()
                    finish()
                }
            } catch (e: Exception) {
                Log.e("UserSetupActivity", "Erro ao enviar dados para a API", e)
                savePendingData(userName, birthDate, getUniqueDeviceId())
                Toast.makeText(this@UserSetupActivity, "Dados salvos localmente. Tentaremos enviar novamente mais tarde.", Toast.LENGTH_LONG).show()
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

    private suspend fun makeAPICallWithRetry(nome: String, dataNascimento: String, uniqueId: String, maxRetries: Int = 3): Boolean {
        repeat(maxRetries) { attempt ->
            Log.d("UserSetupActivity", "Tentativa ${attempt + 1} de $maxRetries")

            val success = makeAPICall(nome, dataNascimento, uniqueId)
            if (success) {
                Log.d("UserSetupActivity", "Sucesso na tentativa ${attempt + 1}")
                return true
            }

            // Se não foi a última tentativa, aguarda antes da próxima
            if (attempt < maxRetries - 1) {
                val delayMs = (attempt + 1) * 2000L // 2s, 4s, 6s...
                Log.d("UserSetupActivity", "Falhou na tentativa ${attempt + 1}, aguardando ${delayMs}ms")
                delay(delayMs)
            }
        }

        Log.d("UserSetupActivity", "Todas as $maxRetries tentativas falharam")
        return false
    }

    private suspend fun makeAPICall(nome: String, dataNascimento: String, uniqueId: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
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

                val jsonBody = JSONObject().apply {
                    put("fullName", nome)
                    put("birthDate", dataNascimento) // Já está no formato AAAA-MM-DD
                    // put("android_id", uniqueId)
                }.toString()

                Log.d("UserSetupActivity", "JSON enviado: $jsonBody")

                connection.outputStream.use { outputStream ->
                    OutputStreamWriter(outputStream).use { writer ->
                        writer.write(jsonBody)
                        writer.flush()
                    }
                }

                val responseCode = connection.responseCode
                Log.d("UserSetupActivity", "Código de resposta: $responseCode")

                val responseText = try {
                    connection.inputStream.bufferedReader().use { it.readText() }
                } catch (ex: Exception) {
                    connection.errorStream?.bufferedReader()?.use { it.readText() } ?: "Sem corpo de erro"
                }

                Log.d("UserSetupActivity", "Resposta da API: $responseText")

                if (responseCode in 200..299) {
                    val responseJson = JSONObject(responseText)
                    val userId = responseJson.getString("id")
                    Log.d("UserSetupActivity", "ID recebido: $userId")

                    saveUserIdLocally(userId)

                    connection.disconnect()
                    true
                } else {
                    connection.disconnect()
                    false
                }
            } catch (e: Exception) {
                Log.e("UserSetupActivity", "Erro na makeAPICall", e)
                false
            }
        }
    }

    private fun checkAndRetryPendingData() {
        val prefs = getSharedPreferences("user_prefs", Context.MODE_PRIVATE)
        val pendingUserName = prefs.getString("pending_user_name", null)
        val pendingBirthDate = prefs.getString("pending_birth_date", null)
        val pendingUniqueId = prefs.getString("pending_unique_id", null)

        if (pendingUserName != null && pendingBirthDate != null && pendingUniqueId != null) {
            Log.d("UserSetupActivity", "Dados pendentes encontrados")

            // Mostrar botão para retry manual
            btnRetryPending.visibility = android.view.View.VISIBLE
            btnRetryPending.text = "Reenviar dados pendentes"

            // Tentar reenviar automaticamente também
            coroutineScope.launch {
                try {
                    val success = withContext(Dispatchers.IO) {
                        makeAPICallWithRetry(pendingUserName, formatDateForAPI(pendingBirthDate), pendingUniqueId)
                    }

                    if (success) {
                        clearPendingData()
                        btnRetryPending.visibility = android.view.View.GONE
                        Toast.makeText(this@UserSetupActivity, "Dados pendentes enviados com sucesso!", Toast.LENGTH_SHORT).show()
                        Log.d("UserSetupActivity", "Dados pendentes enviados com sucesso")
                    } else {
                        Log.d("UserSetupActivity", "Falha ao enviar dados pendentes automaticamente")
                    }
                } catch (e: Exception) {
                    Log.e("UserSetupActivity", "Erro ao tentar reenviar dados pendentes", e)
                }
            }
        }
    }

    private fun retryPendingDataManually() {
        val prefs = getSharedPreferences("user_prefs", Context.MODE_PRIVATE)
        val pendingUserName = prefs.getString("pending_user_name", null)
        val pendingBirthDate = prefs.getString("pending_birth_date", null)
        val pendingUniqueId = prefs.getString("pending_unique_id", null)

        if (pendingUserName != null && pendingBirthDate != null && pendingUniqueId != null) {
            btnRetryPending.isEnabled = false
            btnRetryPending.text = "Reenviando..."

            coroutineScope.launch {
                try {
                    val success = withContext(Dispatchers.IO) {
                        makeAPICallWithRetry(pendingUserName, formatDateForAPI(pendingBirthDate), pendingUniqueId)
                    }

                    if (success) {
                        clearPendingData()
                        btnRetryPending.visibility = android.view.View.GONE
                        Toast.makeText(this@UserSetupActivity, "Dados enviados com sucesso!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@UserSetupActivity, "Falha ao enviar. Tente novamente mais tarde.", Toast.LENGTH_LONG).show()
                        btnRetryPending.isEnabled = true
                        btnRetryPending.text = "Tentar novamente"
                    }
                } catch (e: Exception) {
                    Log.e("UserSetupActivity", "Erro no retry manual", e)
                    Toast.makeText(this@UserSetupActivity, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
                    btnRetryPending.isEnabled = true
                    btnRetryPending.text = "Tentar novamente"
                }
            }
        }
    }

    private fun saveUserIdLocally(userId: String) {
        val sharedPref = getSharedPreferences("my_app_prefs", MODE_PRIVATE)
        sharedPref.edit().putString("user_id", userId).apply()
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