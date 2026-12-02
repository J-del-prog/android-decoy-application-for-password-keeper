package com.classic.puzzle2048

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.classic.puzzle2048.databinding.ActivityVaultBinding
import com.classic.puzzle2048.databinding.DialogEditEntryBinding

/**
 * Hidden password vault protected by FLAG_SECURE and immediate auto-lock in [onStop].
 * All encrypted disk writes run on [CryptoVaultManager]'s singleton executor so rapid
 * minimizing after saving never interrupts atomic file persistence.
 */
class VaultActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVaultBinding
    private lateinit var adapter: VaultAdapter
    private val allEntries = mutableListOf<PasswordEntry>()
    private var searchQuery: String = ""

    private var activeDialog: AlertDialog? = null
    private var isVaultReady = false
    private var isWriteInFlight = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        binding = ActivityVaultBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applySystemBarInsets()
        setupRecyclerView()
        setupQuickAddBar()
        setupSearchBar()
        loadVaultEntries()
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing) {
            finish()
        }
    }

    override fun onDestroy() {
        activeDialog?.dismiss()
        activeDialog = null
        binding.etLabel.text?.clear()
        binding.etPassword.text?.clear()
        binding.etSearch.text?.clear()
        allEntries.clear()
        adapter.clearAll()
        super.onDestroy()
    }

    private fun applySystemBarInsets() {
        val basePadding = (BASE_PADDING_DP * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                basePadding + bars.left,
                basePadding + bars.top,
                basePadding + bars.right,
                basePadding + bars.bottom
            )
            insets
        }
    }

    private fun setupRecyclerView() {
        adapter = VaultAdapter(
            onItemClick = { entry -> copyPasswordToClipboard(entry.password) },
            onItemLongClick = { entry -> confirmEditEntry(entry) },
            onDeleteClick = { entry -> confirmDeleteEntry(entry) }
        )
        binding.rvEntries.layoutManager = LinearLayoutManager(this)
        binding.rvEntries.adapter = adapter
        binding.rvEntries.setHasFixedSize(false)
    }

    private fun setupQuickAddBar() {
        binding.btnSave.isEnabled = false
        binding.btnSave.setOnClickListener {
            saveNewEntry()
        }
        binding.etPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveNewEntry()
                true
            } else {
                false
            }
        }
    }

    private fun setupSearchBar() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString().orEmpty()
                if (isVaultReady) {
                    applyFilterAndSubmit()
                }
            }

            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    private fun loadVaultEntries() {
        CryptoVaultManager.loadEntriesAsync(this) { loadResult ->
            if (isFinishing || isDestroyed) return@loadEntriesAsync

            if (loadResult.transientError) {
                isVaultReady = false
                binding.btnSave.isEnabled = false
                Toast.makeText(this, R.string.error_load_failed, Toast.LENGTH_SHORT).show()
                return@loadEntriesAsync
            }

            allEntries.clear()
            allEntries.addAll(loadResult.entries)
            isVaultReady = true
            binding.btnSave.isEnabled = true
            applyFilterAndSubmit()

            if (loadResult.recoveredFromCorruption) {
                Toast.makeText(this, R.string.vault_corrupt_reset, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun saveNewEntry() {
        if (!isVaultReady || isWriteInFlight) return

        val label = binding.etLabel.text?.toString()?.trim().orEmpty()
        if (label.isEmpty()) {
            Toast.makeText(this, R.string.error_empty_label, Toast.LENGTH_SHORT).show()
            binding.etLabel.requestFocus()
            return
        }

        val password = binding.etPassword.text?.toString().orEmpty()
        if (password.isEmpty()) {
            Toast.makeText(this, R.string.error_empty_password, Toast.LENGTH_SHORT).show()
            binding.etPassword.requestFocus()
            return
        }

        val newEntry = PasswordEntry.create(label = label, password = password)
        val updatedSnapshot = ArrayList<PasswordEntry>(allEntries.size + 1).apply {
            add(newEntry)
            addAll(allEntries)
        }

        isWriteInFlight = true
        binding.btnSave.isEnabled = false
        CryptoVaultManager.saveEntriesAsync(this, updatedSnapshot) { result ->
            if (isFinishing || isDestroyed) return@saveEntriesAsync
            isWriteInFlight = false
            binding.btnSave.isEnabled = true

            result.onSuccess {
                allEntries.clear()
                allEntries.addAll(updatedSnapshot)
                binding.etLabel.text?.clear()
                binding.etPassword.text?.clear()
                binding.etPassword.clearFocus()
                binding.etLabel.clearFocus()
                hideKeyboard()
                applyFilterAndSubmit(scrollToTopId = newEntry.id)
            }.onFailure {
                Toast.makeText(this, R.string.error_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun confirmEditEntry(entry: PasswordEntry) {
        if (!isVaultReady || isWriteInFlight || isFinishing || isDestroyed) return

        val dialogBinding = DialogEditEntryBinding.inflate(layoutInflater)
        dialogBinding.etEditLabel.setText(entry.label)
        dialogBinding.etEditLabel.setSelection(entry.label.length)
        dialogBinding.etEditPassword.setText(entry.password)

        activeDialog?.dismiss()
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.dialog_edit_title)
            .setView(dialogBinding.root)
            .setPositiveButton(R.string.action_save, null)
            .setNegativeButton(R.string.action_cancel, null)
            .create()

        dialog.window?.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        dialog.show()
        activeDialog = dialog

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (isWriteInFlight) return@setOnClickListener

            val newLabel = dialogBinding.etEditLabel.text?.toString()?.trim().orEmpty()
            if (newLabel.isEmpty()) {
                Toast.makeText(this, R.string.error_empty_label, Toast.LENGTH_SHORT).show()
                dialogBinding.etEditLabel.requestFocus()
                return@setOnClickListener
            }

            val newPassword = dialogBinding.etEditPassword.text?.toString().orEmpty()
            if (newPassword.isEmpty()) {
                Toast.makeText(this, R.string.error_empty_password, Toast.LENGTH_SHORT).show()
                dialogBinding.etEditPassword.requestFocus()
                return@setOnClickListener
            }

            if (newLabel == entry.label && newPassword == entry.password) {
                dialog.dismiss()
                return@setOnClickListener
            }

            val editedEntry = entry.copy(label = newLabel, password = newPassword)
            val updatedSnapshot = allEntries.map { current ->
                if (current.id == entry.id) editedEntry else current
            }
            dialog.dismiss()
            persistUpdatedEntries(updatedSnapshot)
        }
    }

    private fun confirmDeleteEntry(entry: PasswordEntry) {
        if (!isVaultReady || isWriteInFlight || isFinishing || isDestroyed) return

        activeDialog?.dismiss()
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.dialog_delete_title)
            .setMessage(entry.label)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                deleteEntry(entry)
            }
            .setNegativeButton(R.string.action_cancel, null)
            .create()

        dialog.window?.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        dialog.show()
        activeDialog = dialog
    }

    private fun deleteEntry(entry: PasswordEntry) {
        if (isWriteInFlight) return
        val updatedSnapshot = allEntries.filterNot { it.id == entry.id }
        persistUpdatedEntries(updatedSnapshot, deletedEntryId = entry.id)
    }

    private fun persistUpdatedEntries(
        updatedSnapshot: List<PasswordEntry>,
        deletedEntryId: String? = null
    ) {
        isWriteInFlight = true
        binding.btnSave.isEnabled = false
        CryptoVaultManager.saveEntriesAsync(this, updatedSnapshot) { result ->
            if (isFinishing || isDestroyed) return@saveEntriesAsync
            isWriteInFlight = false
            binding.btnSave.isEnabled = true

            result.onSuccess {
                if (deletedEntryId != null) {
                    adapter.hideEntry(deletedEntryId)
                }
                allEntries.clear()
                allEntries.addAll(updatedSnapshot)
                applyFilterAndSubmit()
            }.onFailure {
                Toast.makeText(this, R.string.error_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun applyFilterAndSubmit(scrollToTopId: String? = null) {
        val query = searchQuery.trim()
        val displayed = if (query.isEmpty()) {
            allEntries.toList()
        } else {
            allEntries.filter { it.label.contains(query, ignoreCase = true) }
        }

        adapter.submitList(displayed) {
            if (scrollToTopId != null && displayed.firstOrNull()?.id == scrollToTopId) {
                binding.rvEntries.scrollToPosition(0)
            }
        }

        if (displayed.isEmpty()) {
            binding.tvEmptyState.setText(
                if (allEntries.isEmpty()) R.string.vault_empty else R.string.vault_search_empty
            )
            binding.tvEmptyState.visibility = View.VISIBLE
        } else {
            binding.tvEmptyState.visibility = View.GONE
        }
    }

    private fun copyPasswordToClipboard(password: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = ClipData.newPlainText(CLIP_LABEL, password).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
        }
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, R.string.toast_copied, Toast.LENGTH_SHORT).show()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        val focusView = currentFocus ?: binding.rootContainer
        imm.hideSoftInputFromWindow(focusView.windowToken, 0)
    }

    companion object {
        private const val BASE_PADDING_DP = 16f
        private const val CLIP_LABEL = "text"
    }
}
