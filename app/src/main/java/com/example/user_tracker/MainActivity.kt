package com.example.user_tracker

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var btnStartTracking: Button
    private lateinit var btnStopTracking: Button
    private lateinit var btnAddTag: Button
    private lateinit var tvStatus: TextView

    private val requestMultiplePermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        handlePermissionResults(permissions)
    }

    private val requestBackgroundPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            Toast.makeText(this, "Permissão de background concedida!", Toast.LENGTH_SHORT).show()
        } else {
            showBackgroundPermissionDialog()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Verificar se é a primeira vez e pedir dados do usuário
        checkFirstTimeUser()
        tryResendPendingUserData()

        initViews()
        setupClickListeners()

        // Verificar e solicitar permissões no início
        checkAndRequestPermissions()

        updateUI()
    }

    private fun checkFirstTimeUser() {
        val prefs = getSharedPreferences("user_prefs", MODE_PRIVATE)
        val isFirstTime = prefs.getBoolean("is_first_time", true)

        if (isFirstTime) {
            val intent = Intent(this, UserSetupActivity::class.java)
            startActivity(intent)
        }
    }

    private fun initViews() {
        btnStartTracking = findViewById(R.id.btnStartTracking)
        btnStopTracking = findViewById(R.id.btnStopTracking)
        btnAddTag = findViewById(R.id.btnAddTag)
        tvStatus = findViewById(R.id.tvStatus)
    }

    private fun setupClickListeners() {
        btnStartTracking.setOnClickListener {
            if (hasAllRequiredPermissions()) {
                startLocationService()
            } else {
                checkAndRequestPermissions()
            }
        }

        btnStopTracking.setOnClickListener {
            stopLocationService()
        }

        btnAddTag.setOnClickListener {
            if (hasBasicLocationPermissions()) {
                openMapActivity()
            } else {
                checkAndRequestPermissions()
            }
        }
    }

    private fun checkAndRequestPermissions() {
        val permissionsNeeded = mutableListOf<String>()

        // Permissões básicas de localização
        if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            permissionsNeeded.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (!hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            permissionsNeeded.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }

        if (permissionsNeeded.isNotEmpty()) {
            // Mostrar explicação antes de pedir permissões
            showPermissionExplanationDialog {
                requestMultiplePermissions.launch(permissionsNeeded.toTypedArray())
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
            // Pedir permissão de background separadamente (requerido pelo Android 10+)
            showBackgroundPermissionExplanation()
        }
    }

    private fun showPermissionExplanationDialog(onAccept: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle("Permissões Necessárias")
            .setMessage("Este app precisa de acesso à sua localização para:\n\n" +
                    "• Rastrear sua localização quando solicitado\n" +
                    "• Permitir adicionar tags em locais específicos\n" +
                    "• Funcionar mesmo quando o app está em segundo plano\n\n" +
                    "Suas informações de localização são usadas apenas para as funcionalidades do app.")
            .setPositiveButton("Continuar") { _, _ -> onAccept() }
            .setNegativeButton("Cancelar") { dialog, _ ->
                dialog.dismiss()
                Toast.makeText(this, "Permissões são necessárias para o funcionamento do app", Toast.LENGTH_LONG).show()
            }
            .setCancelable(false)
            .show()
    }

    private fun showBackgroundPermissionExplanation() {
        AlertDialog.Builder(this)
            .setTitle("Permissão de Background")
            .setMessage("Para continuar coletando sua localização quando o app estiver fechado, " +
                    "é necessário conceder a permissão 'Permitir o tempo todo' na próxima tela.\n\n" +
                    "Isso permite que o app funcione corretamente em segundo plano.")
            .setPositiveButton("Conceder") { _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    requestBackgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }
            }
            .setNegativeButton("Pular") { dialog, _ ->
                dialog.dismiss()
                Toast.makeText(this, "O rastreamento em background pode não funcionar corretamente", Toast.LENGTH_LONG).show()
            }
            .show()
    }

    private fun showBackgroundPermissionDialog() {
        AlertDialog.Builder(this)
            .setTitle("Permissão de Background Negada")
            .setMessage("Sem a permissão de background, o app não conseguirá coletar sua localização " +
                    "quando estiver fechado. Você pode conceder essa permissão mais tarde nas configurações do sistema.")
            .setPositiveButton("Configurações") { _, _ ->
                // Abrir configurações do app (opcional)
                Toast.makeText(this, "Vá em Configurações > Apps > User Tracker > Permissões", Toast.LENGTH_LONG).show()
            }
            .setNegativeButton("OK") { dialog, _ -> dialog.dismiss() }
            .show()
    }

    private fun handlePermissionResults(permissions: Map<String, Boolean>) {
        val fineLocationGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseLocationGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false

        when {
            fineLocationGranted && coarseLocationGranted -> {
                Toast.makeText(this, "Permissões básicas concedidas!", Toast.LENGTH_SHORT).show()
                // Após permissões básicas, verificar background se necessário
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    !hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) {
                    showBackgroundPermissionExplanation()
                }
            }
            fineLocationGranted || coarseLocationGranted -> {
                Toast.makeText(this, "Permissão parcial concedida. Algumas funcionalidades podem ser limitadas.", Toast.LENGTH_LONG).show()
            }
            else -> {
                Toast.makeText(this, "Permissões negadas. O app não funcionará corretamente.", Toast.LENGTH_LONG).show()
                showPermissionDeniedDialog()
            }
        }
    }

    private fun showPermissionDeniedDialog() {
        AlertDialog.Builder(this)
            .setTitle("Permissões Necessárias")
            .setMessage("O app precisa de permissões de localização para funcionar. " +
                    "Você pode conceder essas permissões nas configurações do sistema.")
            .setPositiveButton("Tentar Novamente") { _, _ -> checkAndRequestPermissions() }
            .setNegativeButton("Sair") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasBasicLocationPermissions(): Boolean {
        return hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    private fun hasAllRequiredPermissions(): Boolean {
        val basicPermissions = hasBasicLocationPermissions()
        val backgroundPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else {
            true // Não necessário em versões anteriores
        }
        return basicPermissions && backgroundPermission
    }

    private fun startLocationService() {
        val intent = Intent(this, LocationService::class.java)
        intent.action = LocationService.ACTION_START_TRACKING

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }

        // Salvar estado no SharedPreferences
        val prefs = getSharedPreferences("tracking_prefs", MODE_PRIVATE)
        prefs.edit().putBoolean("is_tracking", true).apply()

        updateUI()
        Toast.makeText(this, "Coleta de localização iniciada", Toast.LENGTH_SHORT).show()
    }

    private fun stopLocationService() {
        val intent = Intent(this, LocationService::class.java)
        intent.action = LocationService.ACTION_STOP_TRACKING
        startService(intent)

        // Salvar estado no SharedPreferences
        val prefs = getSharedPreferences("tracking_prefs", MODE_PRIVATE)
        prefs.edit().putBoolean("is_tracking", false).apply()

        updateUI()
        Toast.makeText(this, "Coleta de localização parada", Toast.LENGTH_SHORT).show()
    }

    private fun openMapActivity() {
        val intent = Intent(this, MapActivity::class.java)
        startActivity(intent)
    }

    private fun updateUI() {
        val prefs = getSharedPreferences("tracking_prefs", MODE_PRIVATE)
        val isTracking = prefs.getBoolean("is_tracking", false)

        if (isTracking) {
            tvStatus.text = "Status: Coletando localização..."
            btnStartTracking.isEnabled = false
            btnStopTracking.isEnabled = true
        } else {
            tvStatus.text = "Status: Parado"
            btnStartTracking.isEnabled = hasBasicLocationPermissions()
            btnStopTracking.isEnabled = false
        }

        // Atualizar status das permissões
        updatePermissionStatus()
    }

    private fun updatePermissionStatus() {
        val hasBasic = hasBasicLocationPermissions()
        val hasBackground = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        } else true

        btnAddTag.isEnabled = hasBasic

        // Opcional: mostrar status das permissões no UI
        val statusText = when {
            hasBasic && hasBackground -> "Todas as permissões concedidas"
            hasBasic -> "Permissões básicas OK (background pendente)"
            else -> "Permissões necessárias"
        }

        // Você pode adicionar um TextView para mostrar esse status se desejar
    }

    override fun onResume() {
        super.onResume()
        updateUI()
    }

    private fun tryResendPendingUserData() {
        val prefs = getSharedPreferences("user_prefs", MODE_PRIVATE)
        val name = prefs.getString("pending_user_name", null)
        val birth = prefs.getString("pending_birth_date", null)
        val id = prefs.getString("pending_unique_id", null)

        if (name != null && birth != null && id != null) {
            CoroutineScope(Dispatchers.IO).launch {
                val success = sendUserDataToAPI(name, birth, id)
                if (success) {
                    prefs.edit().apply {
                        remove("pending_user_name")
                        remove("pending_birth_date")
                        remove("pending_unique_id")
                        apply()
                    }
                }
            }
        }
    }

    private suspend fun sendUserDataToAPI(name: String, birth: String, uniqueId: String): Boolean {
        return try {
            val url = java.net.URL("https://sua-api.com/users")
            val connection = url.openConnection() as java.net.HttpURLConnection

            connection.apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
            }

            val json = org.json.JSONObject().apply {
                put("nome", name)
                put("data_nascimento", birth)
                put("unique_id", uniqueId)
            }

            val output = java.io.OutputStreamWriter(connection.outputStream)
            output.write(json.toString())
            output.flush()
            output.close()

            val responseCode = connection.responseCode
            connection.disconnect()

            responseCode in 200..299
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

}