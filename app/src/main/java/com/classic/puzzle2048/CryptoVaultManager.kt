package com.classic.puzzle2048

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONException
import java.io.File
import java.io.FileOutputStream
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Pure offline encrypted storage backed by AndroidKeyStore (AES-256-GCM)
 * and a single binary file (`vault.dat`) inside `context.filesDir`.
 *
 * File binary layout: [12-byte random IV][ciphertext + 16-byte GCM authentication tag].
 *
 * Uses an application-scoped singleton non-daemon executor so atomic writes
 * triggered immediately before `VaultActivity.onStop()/finish()` always complete safely.
 */
object CryptoVaultManager {

    data class VaultLoadResult(
        val entries: List<PasswordEntry>,
        val recoveredFromCorruption: Boolean = false,
        val transientError: Boolean = false
    )

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "classic_2048_vault_aes_key"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val KEY_SIZE_BITS = 256
    private const val GCM_IV_LENGTH_BYTES = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val GCM_TAG_LENGTH_BYTES = GCM_TAG_LENGTH_BITS / 8
    private const val VAULT_FILE_NAME = "vault.dat"
    private const val VAULT_TEMP_FILE_NAME = "vault.dat.tmp"

    private val fileLock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val vaultExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "VaultIO").apply { isDaemon = false }
    }

    fun loadEntriesAsync(context: Context, onComplete: (VaultLoadResult) -> Unit) {
        val appContext = context.applicationContext
        vaultExecutor.execute {
            val result = loadEntries(appContext)
            mainHandler.post { onComplete(result) }
        }
    }

    fun saveEntriesAsync(
        context: Context,
        entries: List<PasswordEntry>,
        onComplete: (Result<Unit>) -> Unit
    ) {
        val appContext = context.applicationContext
        val snapshot = entries.toList()
        vaultExecutor.execute {
            val result = runCatching { saveEntries(appContext, snapshot) }
            mainHandler.post { onComplete(result) }
        }
    }

    fun loadEntries(context: Context): VaultLoadResult = synchronized(fileLock) {
        val appContext = context.applicationContext
        val vaultFile = File(appContext.filesDir, VAULT_FILE_NAME)
        if (!vaultFile.exists() || vaultFile.length() == 0L) {
            return VaultLoadResult(entries = emptyList())
        }

        var payload: ByteArray? = null
        var iv: ByteArray? = null
        var ciphertext: ByteArray? = null
        var plaintextBytes: ByteArray? = null

        try {
            payload = vaultFile.readBytes()
            if (payload.size < GCM_IV_LENGTH_BYTES + GCM_TAG_LENGTH_BYTES) {
                deleteCorruptedVaultFile(vaultFile)
                return VaultLoadResult(entries = emptyList(), recoveredFromCorruption = true)
            }

            iv = payload.copyOfRange(0, GCM_IV_LENGTH_BYTES)
            ciphertext = payload.copyOfRange(GCM_IV_LENGTH_BYTES, payload.size)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), spec)
            plaintextBytes = cipher.doFinal(ciphertext)

            val parsed = deserializeEntries(plaintextBytes)
            return VaultLoadResult(entries = parsed)
        } catch (_: AEADBadTagException) {
            deleteCorruptedVaultFile(vaultFile)
            return VaultLoadResult(entries = emptyList(), recoveredFromCorruption = true)
        } catch (_: KeyPermanentlyInvalidatedException) {
            deleteCorruptedVaultFile(vaultFile)
            deleteSecretKeyAlias()
            return VaultLoadResult(entries = emptyList(), recoveredFromCorruption = true)
        } catch (_: UnrecoverableKeyException) {
            deleteCorruptedVaultFile(vaultFile)
            deleteSecretKeyAlias()
            return VaultLoadResult(entries = emptyList(), recoveredFromCorruption = true)
        } catch (_: InvalidKeyException) {
            deleteCorruptedVaultFile(vaultFile)
            deleteSecretKeyAlias()
            return VaultLoadResult(entries = emptyList(), recoveredFromCorruption = true)
        } catch (_: JSONException) {
            deleteCorruptedVaultFile(vaultFile)
            return VaultLoadResult(entries = emptyList(), recoveredFromCorruption = true)
        } catch (_: Exception) {
            // Preserve vault.dat on transient I/O or binder errors to avoid accidental data loss.
            return VaultLoadResult(entries = emptyList(), transientError = true)
        } finally {
            payload?.fill(0)
            iv?.fill(0)
            ciphertext?.fill(0)
            plaintextBytes?.fill(0)
        }
    }

    fun saveEntries(context: Context, entries: List<PasswordEntry>) = synchronized(fileLock) {
        val filesDir = context.applicationContext.filesDir
        val vaultFile = File(filesDir, VAULT_FILE_NAME)
        val tempFile = File(filesDir, VAULT_TEMP_FILE_NAME)
        val plaintextBytes = serializeEntries(entries)

        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val iv = cipher.iv
            require(iv != null && iv.size == GCM_IV_LENGTH_BYTES) {
                "Invalid GCM IV size: ${iv?.size ?: 0}"
            }
            val ciphertext = cipher.doFinal(plaintextBytes)

            try {
                FileOutputStream(tempFile).use { fos ->
                    fos.write(iv)
                    fos.write(ciphertext)
                    fos.flush()
                    fos.fd.sync()
                }

                if (!tempFile.renameTo(vaultFile)) {
                    if (vaultFile.exists() && !vaultFile.delete()) {
                        throw IllegalStateException("Unable to replace vault file")
                    }
                    if (!tempFile.renameTo(vaultFile)) {
                        throw IllegalStateException("Unable to commit vault file")
                    }
                }
            } finally {
                iv.fill(0)
                ciphertext.fill(0)
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
        } finally {
            plaintextBytes.fill(0)
        }
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existingKey != null) {
            return existingKey
        }

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            KEYSTORE_PROVIDER
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .build()

        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun deleteCorruptedVaultFile(vaultFile: File) {
        runCatching {
            if (vaultFile.exists()) {
                vaultFile.delete()
            }
        }
    }

    private fun deleteSecretKeyAlias() {
        runCatching {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                keyStore.deleteEntry(KEY_ALIAS)
            }
        }
    }

    private fun serializeEntries(entries: List<PasswordEntry>): ByteArray {
        val jsonArray = JSONArray()
        for (entry in entries) {
            jsonArray.put(entry.toJson())
        }
        return jsonArray.toString().toByteArray(Charsets.UTF_8)
    }

    private fun deserializeEntries(plaintextBytes: ByteArray): List<PasswordEntry> {
        val jsonString = String(plaintextBytes, Charsets.UTF_8)
        if (jsonString.isBlank()) {
            return emptyList()
        }
        val jsonArray = JSONArray(jsonString)
        val entries = ArrayList<PasswordEntry>(jsonArray.length())
        for (i in 0 until jsonArray.length()) {
            val item = jsonArray.optJSONObject(i) ?: continue
            entries.add(PasswordEntry.fromJson(item))
        }
        return entries
    }
}
