package com.example.user_tracker

import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.osmdroid.api.IMapController
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import java.net.HttpURLConnection
import java.net.URL

class MapActivity : AppCompatActivity() {

    companion object {
        // TODO: Altere esta URL para sua API
        private const val API_BASE_URL = "http://ec2-18-221-205-174.us-east-2.compute.amazonaws.com:8080"
        private const val USER_ENDPOINT = "$API_BASE_URL/user"
        private const val LOCATION_PERMISSION_REQUEST_CODE = 1001
    }

    private lateinit var mapView: MapView
    private lateinit var mapController: IMapController
    private var selectedGeoPoint: GeoPoint? = null
    private var selectedMarker: Marker? = null
    private lateinit var myLocationOverlay: MyLocationNewOverlay
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var btnAddTag: Button
    private val activityScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Configurar OSMDroid
        Configuration.getInstance().load(
            applicationContext,
            getSharedPreferences("osmdroid", MODE_PRIVATE)
        )

        setContentView(R.layout.activity_map)

        // Inicializar cliente de localização
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)

        initializeMap()
        setupBackButton()
        setupAddTagButton()
        requestLocationPermissionAndStart()
    }

    private fun initializeMap() {
        mapView = findViewById(R.id.mapView)

        // Configurar o mapa
        mapView.setTileSource(TileSourceFactory.MAPNIK)
        mapView.setMultiTouchControls(true)

        mapController = mapView.controller
        mapController.setZoom(15.0)

        // Configurar overlay de localização
        setupMyLocationOverlay()

        // Configurar clique no mapa para selecionar localização
        setupMapClickListener()
    }

    private fun setupMyLocationOverlay() {
        try {
            val locationProvider = GpsMyLocationProvider(this)
            myLocationOverlay = MyLocationNewOverlay(locationProvider, mapView)

            // Habilitar botão "minha localização"
            myLocationOverlay.enableMyLocation()
            myLocationOverlay.enableFollowLocation()

            mapView.overlays.add(myLocationOverlay)

        } catch (e: SecurityException) {
            e.printStackTrace()
            Toast.makeText(this, "Erro ao acessar localização", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupMapClickListener() {
        mapView.setOnTouchListener { _, event ->
            // Detectar toque simples (não arrastar)
            if (event.action == android.view.MotionEvent.ACTION_UP) {
                val projection = mapView.projection
                val geoPoint = projection.fromPixels(event.x.toInt(), event.y.toInt()) as GeoPoint
                onMapClicked(geoPoint)
                true
            } else {
                false
            }
        }
    }

    private fun onMapClicked(geoPoint: GeoPoint) {
        selectedGeoPoint = geoPoint

        // Remove marcador anterior se existir
        selectedMarker?.let { marker ->
            mapView.overlays.remove(marker)
        }

        // Adiciona novo marcador
        selectedMarker = Marker(mapView).apply {
            position = geoPoint
            title = "Local selecionado"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)

            // Ícone personalizado (opcional)
            icon = resources.getDrawable(android.R.drawable.ic_menu_mylocation, null)
        }

        mapView.overlays.add(selectedMarker)
        mapView.invalidate()

        // Habilitar botão de adicionar tag
        btnAddTag.isEnabled = true
        btnAddTag.text = "Adicionar Tag no Local Selecionado"
    }

    private fun setupBackButton() {
        findViewById<Button>(R.id.btnBack).setOnClickListener {
            finish()
        }
    }

    private fun setupAddTagButton() {
        btnAddTag = findViewById(R.id.btnAddTag)
        btnAddTag.isEnabled = false
        btnAddTag.text = "Selecione um local no mapa"

        btnAddTag.setOnClickListener {
            if (selectedGeoPoint != null) {
                showTagDialog()
            } else {
                Toast.makeText(this, "Selecione um local no mapa primeiro", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun requestLocationPermissionAndStart() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {

            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
                LOCATION_PERMISSION_REQUEST_CODE
            )
        } else {
            getCurrentLocationAndSetMap()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        when (requestCode) {
            LOCATION_PERMISSION_REQUEST_CODE -> {
                if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                    getCurrentLocationAndSetMap()
                } else {
                    // Usar localização padrão se permissão negada
                    val saoJoseRibamar = GeoPoint(-2.5569, -44.0540)
                    mapController.setCenter(saoJoseRibamar)
                    Toast.makeText(this, "Permissão de localização negada. Usando localização padrão.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun getCurrentLocationAndSetMap() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            return
        }

        fusedLocationClient.lastLocation.addOnSuccessListener { location: Location? ->
            if (location != null) {
                val currentLocation = GeoPoint(location.latitude, location.longitude)
                mapController.setCenter(currentLocation)
                mapController.setZoom(15.0)

                Toast.makeText(this, "Localização atual encontrada", Toast.LENGTH_SHORT).show()
            } else {
                // Se não conseguir obter localização atual, usar padrão
                val saoJoseRibamar = GeoPoint(-2.5569, -44.0540)
                mapController.setCenter(saoJoseRibamar)
                Toast.makeText(this, "Não foi possível obter localização atual. Usando localização padrão.", Toast.LENGTH_LONG).show()
            }
        }.addOnFailureListener {
            // Em caso de erro, usar localização padrão
            val saoJoseRibamar = GeoPoint(-2.5569, -44.0540)
            mapController.setCenter(saoJoseRibamar)
            Toast.makeText(this, "Erro ao obter localização. Usando localização padrão.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showTagDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_tag_input, null)
        val etTagName = dialogView.findViewById<EditText>(R.id.etTagName)
        val btnSaveTag = dialogView.findViewById<Button>(R.id.btnSaveTag)
        val btnCancel = dialogView.findViewById<Button>(R.id.btnCancel)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Adicionar Tag")
            .setView(dialogView)
            .setCancelable(false)
            .create()

        btnSaveTag.setOnClickListener {
            val tagName = etTagName.text.toString().trim()
            if (tagName.isEmpty()) {
                etTagName.error = "Digite uma tag"
                return@setOnClickListener
            }

            dialog.dismiss()
            saveTag(tagName)
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun saveTag(tagName: String) {
        val geoPoint = selectedGeoPoint ?: return

        activityScope.launch {
            try {
                val success = sendTagToAPI(tagName, geoPoint)

                if (success) {
                    Toast.makeText(this@MapActivity, "Tag '$tagName' salva com sucesso!", Toast.LENGTH_SHORT).show()

                    // Atualizar marcador para mostrar que foi salvo
                    selectedMarker?.let { marker ->
                        marker.title = tagName
                        marker.snippet = "Tag salva"
                        // Mudar ícone para indicar que foi salvo
                        marker.icon = resources.getDrawable(android.R.drawable.ic_menu_save, null)
                        marker.showInfoWindow()
                    }

                    mapView.invalidate()

                    // Desabilitar botão até nova seleção
                    btnAddTag.isEnabled = false
                    btnAddTag.text = "Selecione um local no mapa"

                    // Limpar seleção
                    selectedGeoPoint = null

                } else {
                    Toast.makeText(
                        this@MapActivity,
                        "Erro ao salvar tag. Tente novamente.",
                        Toast.LENGTH_LONG
                    ).show()
                }

            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(
                    this@MapActivity,
                    "Erro de conexão. Verifique sua internet.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private suspend fun sendTagToAPI(tagName: String, geoPoint: GeoPoint): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val userId = getUserId()
                if (userId.isEmpty()) {
                    return@withContext false
                }

                val json = JSONObject().apply {
                    val locations = JSONObject()
                    val locationData = JSONObject().apply {
                        put("type", "Point")
                        put("coordinates", JSONArray().apply {
                            put(geoPoint.longitude)
                            put(geoPoint.latitude)
                        })
                    }
                    locations.put(tagName, locationData)
                    put("locations", locations)
                }

                Log.d("UserId", userId)
                Log.d("SendTagToAPI", "Sending JSON to API: ${json.toString(2)}")

                val url = URL("$USER_ENDPOINT/$userId")
                val connection = url.openConnection() as HttpURLConnection
                connection.apply {
                    requestMethod = "PUT"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                    connectTimeout = 15000
                    readTimeout = 15000
                }

                connection.outputStream.use { os ->
                    os.write(json.toString().toByteArray())
                }

                val responseCode = connection.responseCode
                Log.d("SendTagToAPI", "Response code: $responseCode")

                responseCode == HttpURLConnection.HTTP_OK

            } catch (e: Exception) {
                Log.e("SendTagToAPI", "Error sending tag to API", e)
                false
            }
        }
    }


    private fun getUserId(): String {
        val prefs = getSharedPreferences("user_prefs", MODE_PRIVATE)
        return prefs.getString("user_id", "") ?: ""
    }

    private fun getUserData(): Pair<String, String> {
        val prefs = getSharedPreferences("user_prefs", MODE_PRIVATE)
        val userName = prefs.getString("user_name", "") ?: ""
        val birthDate = prefs.getString("birth_date", "") ?: ""
        return Pair(userName, birthDate)
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
    }

    override fun onPause() {
        super.onPause()
        mapView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        activityScope.cancel()
        myLocationOverlay.disableMyLocation()
    }

    private fun saveUserIdLocally(userId: String) {
        val sharedPref = getSharedPreferences("my_app_prefs", MODE_PRIVATE)
        sharedPref.edit().putString("user_id", userId).apply()
    }
}