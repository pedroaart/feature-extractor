package com.example.user_tracker

import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class TagManagementActivity : AppCompatActivity() {

    private lateinit var progressBar: ProgressBar
    private lateinit var listViewTags: ListView
    private lateinit var tvEmptyState: TextView
    private lateinit var btnRefresh: Button

    private lateinit var tagManager: TagManager
    private var tagsList = mutableListOf<String>()
    private lateinit var adapter: ArrayAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tag_managment)

        initViews()
        setupAdapter()

        tagManager = TagManager(this)

        loadTags()
    }

    private fun initViews() {
        progressBar = findViewById(R.id.progressBar)
        listViewTags = findViewById(R.id.listViewTags)
        tvEmptyState = findViewById(R.id.tvEmptyState)
        btnRefresh = findViewById(R.id.btnRefresh)

        btnRefresh.setOnClickListener {
            loadTags()
        }

        // Configurar ActionBar
        supportActionBar?.apply {
            title = "Selecionar Tag"
            setDisplayHomeAsUpEnabled(true)
        }
    }

    private fun setupAdapter() {
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, tagsList)
        listViewTags.adapter = adapter

        listViewTags.setOnItemClickListener { _, _, position, _ ->
            val selectedTag = tagsList[position]
            showConfirmationDialog(selectedTag)
        }
    }

    private fun loadTags() {
        showLoading(true)

        lifecycleScope.launch {
            try {
                val tags = tagManager.getUserTags()

                tagsList.clear()
                tagsList.addAll(tags)
                adapter.notifyDataSetChanged()

                updateEmptyState()

            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this@TagManagementActivity,
                    "Erro ao carregar tags: ${e.message}",
                    Toast.LENGTH_LONG).show()
            } finally {
                showLoading(false)
            }
        }
    }

    private fun showConfirmationDialog(tagName: String) {
        AlertDialog.Builder(this)
            .setTitle("Confirmar Tag")
            .setMessage("Criar measurement para a tag \"$tagName\"?\n\nIsso registrará sua localização atual com timestamp.")
            .setPositiveButton("Confirmar") { _, _ ->
                createMeasurement(tagName)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun createMeasurement(tagName: String) {
        showLoading(true)

        lifecycleScope.launch {
            try {
                val success = tagManager.createManualMeasurement(tagName)

                if (success) {
                    Toast.makeText(this@TagManagementActivity,
                        "Measurement criada com sucesso para \"$tagName\"!",
                        Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@TagManagementActivity,
                        "Erro ao criar measurement. Tente novamente.",
                        Toast.LENGTH_LONG).show()
                }

            } catch (e: Exception) {
                e.printStackTrace()
                Toast.makeText(this@TagManagementActivity,
                    "Erro: ${e.message}",
                    Toast.LENGTH_LONG).show()
            } finally {
                showLoading(false)
            }
        }
    }

    private fun showLoading(show: Boolean) {
        progressBar.visibility = if (show) View.VISIBLE else View.GONE
        listViewTags.visibility = if (show) View.GONE else View.VISIBLE
        btnRefresh.isEnabled = !show
    }

    private fun updateEmptyState() {
        if (tagsList.isEmpty()) {
            tvEmptyState.visibility = View.VISIBLE
            tvEmptyState.text = "Nenhuma tag encontrada.\nAdicione tags no mapa primeiro."
            listViewTags.visibility = View.GONE
        } else {
            tvEmptyState.visibility = View.GONE
            listViewTags.visibility = View.VISIBLE
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }
}