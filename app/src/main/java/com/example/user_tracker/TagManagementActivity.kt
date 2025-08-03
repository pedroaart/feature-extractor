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
    private lateinit var recyclerView: ListView
    private lateinit var tvEmptyState: TextView
    private lateinit var btnRefresh: Button

    private lateinit var tagManager: TagManager
    private var tagsList = mutableListOf<Tag>()
    private lateinit var adapter: TagAdapter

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
        recyclerView = findViewById(R.id.listViewTags)
        tvEmptyState = findViewById(R.id.tvEmptyState)
        btnRefresh = findViewById(R.id.btnRefresh)

        btnRefresh.setOnClickListener {
            loadTags()
        }

        // Configurar ActionBar
        supportActionBar?.apply {
            title = "Gerenciar Tags"
            setDisplayHomeAsUpEnabled(true)
        }
    }

    private fun setupAdapter() {
        adapter = TagAdapter(this, tagsList) { tag ->
            showConfirmationDialog(tag)
        }
        recyclerView.adapter = adapter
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

    private fun showConfirmationDialog(tag: Tag) {
        AlertDialog.Builder(this)
            .setTitle("Confirmar Tag")
            .setMessage("Enviar timestamp para a tag \"${tag.name}\"?\n\nIsso registrará o horário atual para esta tag.")
            .setPositiveButton("Enviar") { _, _ ->
                sendTagTimestamp(tag)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun sendTagTimestamp(tag: Tag) {
        showLoading(true)

        lifecycleScope.launch {
            try {
                val success = tagManager.sendTagTimestamp(tag.id, tag.name)

                if (success) {
                    Toast.makeText(this@TagManagementActivity,
                        "Timestamp enviado com sucesso para \"${tag.name}\"!",
                        Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this@TagManagementActivity,
                        "Erro ao enviar timestamp. Tente novamente.",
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
        recyclerView.visibility = if (show) View.GONE else View.VISIBLE
        btnRefresh.isEnabled = !show
    }

    private fun updateEmptyState() {
        if (tagsList.isEmpty()) {
            tvEmptyState.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
        } else {
            tvEmptyState.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }
}

class TagAdapter(
    private val context: TagManagementActivity,
    private val tags: List<Tag>,
    private val onTagClick: (Tag) -> Unit
) : BaseAdapter() {

    override fun getCount(): Int = tags.size

    override fun getItem(position: Int): Any = tags[position]

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup?): View {
        val view = convertView ?: android.view.LayoutInflater.from(context)
            .inflate(android.R.layout.simple_list_item_2, parent, false)

        val tag = tags[position]

        val title = view.findViewById<TextView>(android.R.id.text1)
        val subtitle = view.findViewById<TextView>(android.R.id.text2)

        title.text = tag.name
        subtitle.text = tag.description ?: "Clique para enviar timestamp"

        view.setOnClickListener {
            onTagClick(tag)
        }

        return view
    }
}