package com.classic.puzzle2048

import org.json.JSONObject
import java.util.UUID

/**
 * Represents a single credential stored inside the encrypted local vault.
 */
data class PasswordEntry(
    val id: String,
    val label: String,
    val password: String,
    val createdAt: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put(KEY_ID, id)
        put(KEY_LABEL, label)
        put(KEY_PASSWORD, password)
        put(KEY_CREATED_AT, createdAt)
    }

    companion object {
        private const val KEY_ID = "id"
        private const val KEY_LABEL = "label"
        private const val KEY_PASSWORD = "password"
        private const val KEY_CREATED_AT = "createdAt"

        fun create(label: String, password: String): PasswordEntry = PasswordEntry(
            id = UUID.randomUUID().toString(),
            label = label,
            password = password,
            createdAt = System.currentTimeMillis()
        )

        fun fromJson(json: JSONObject): PasswordEntry = PasswordEntry(
            id = json.optString(KEY_ID).ifBlank { UUID.randomUUID().toString() },
            label = json.optString(KEY_LABEL),
            password = json.optString(KEY_PASSWORD),
            createdAt = json.optLong(KEY_CREATED_AT, 0L)
        )
    }
}
