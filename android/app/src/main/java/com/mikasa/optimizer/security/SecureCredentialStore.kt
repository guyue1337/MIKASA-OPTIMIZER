package com.mikasa.optimizer.security

interface SecureCredentialStore {
    suspend fun put(key: String, value: String)

    suspend fun get(key: String): String?

    suspend fun remove(key: String)
}

object CredentialKeys {
    const val GITHUB_TOKEN = "github_token"
    const val FOFA_API_KEY = "fofa_api_key"
    const val CENSYS_API_KEY = "censys_api_key"
}
