package com.example.anthropic.api

import com.example.anthropic.ClaudeProfile
import com.example.anthropic.api.models.UsageData
import com.example.anthropic.api.models.toUsageData
import com.intellij.openapi.diagnostic.logger

/**
 * Service for fetching usage data from Claude OAuth API.
 * Uses api.anthropic.com/api/oauth/usage endpoint.
 */
class AnthropicApiService(private val host: String = ClaudeOAuthApiClient.OAUTH_API_HOST) {
    private val log = logger<AnthropicApiService>()

    private var oauthClient: ClaudeOAuthApiClient? = null

    /**
     * Initialize with manual OAuth token.
     */
    fun initializeWithToken(accessToken: String) {
        log.info("Initializing with manual OAuth token")
        this.oauthClient = ClaudeOAuthApiClient(accessToken, host)
    }

    /**
     * Initialize with credentials of the given Claude Code profile.
     * Returns true if credentials were found, false otherwise.
     */
    fun initializeWithAutoDiscovery(profile: ClaudeProfile): Boolean {
        log.info("Attempting to auto-discover OAuth credentials")
        val credentials = ClaudeCredentialDiscovery(profile).discoverAccessToken()

        if (credentials == null) {
            log.info("No OAuth credentials found")
            return false
        }

        if (credentials.isExpired()) {
            log.warn("Discovered credentials are expired, but will try anyway")
        }

        log.info("Found OAuth credentials from ${credentials.source}")
        this.oauthClient = ClaudeOAuthApiClient(credentials.accessToken, host)
        return true
    }

    suspend fun fetchCurrentUsage(): Result<UsageData> {
        val client = oauthClient
            ?: return Result.failure(IllegalStateException(
                "Client not initialized. Please configure your credentials in settings."
            ))

        return client.getUsage()
            .map { response -> response.toUsageData() }
    }

    suspend fun testConnection(): Result<Boolean> {
        return fetchCurrentUsage().map { true }
    }

    fun dispose() {
        oauthClient = null
    }
}
