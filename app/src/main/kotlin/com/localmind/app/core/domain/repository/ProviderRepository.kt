package com.localmind.app.core.domain.repository

import com.localmind.app.core.domain.model.ApiProvider
import kotlinx.coroutines.flow.Flow

interface ProviderRepository {
    val providers: Flow<List<ApiProvider>>

    suspend fun current(): List<ApiProvider>

    suspend fun getProvider(id: String): ApiProvider?

    suspend fun upsert(provider: ApiProvider)

    suspend fun delete(id: String)

    suspend fun updateModels(providerId: String, models: List<String>)
}
