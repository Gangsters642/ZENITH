package com.zenith.assistant.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderProfileDao {
    @Query("SELECT * FROM provider_profiles ORDER BY isDefault DESC, updatedAt DESC")
    fun observeAllProfiles(): Flow<List<ProviderProfileEntity>>

    @Query("SELECT * FROM provider_profiles ORDER BY isDefault DESC, updatedAt DESC")
    suspend fun getAllProfiles(): List<ProviderProfileEntity>

    @Query("SELECT * FROM provider_profiles WHERE id = :id LIMIT 1")
    suspend fun getProfileById(id: String): ProviderProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: ProviderProfileEntity)

    @Query("UPDATE provider_profiles SET isDefault = 0")
    suspend fun clearDefaultFlags()

    @Query("UPDATE provider_profiles SET isDefault = 1, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setDefaultFlag(id: String, updatedAt: Long)

    @Query("UPDATE provider_profiles SET enabled = :enabled, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean, updatedAt: Long)

    @Query("UPDATE provider_profiles SET fallbackPriority = :priority, updatedAt = :updatedAt WHERE id = :id")
    suspend fun setFallbackPriority(id: String, priority: Int, updatedAt: Long)

    @Query("UPDATE provider_profiles SET connectionStatus = :status, lastStatusDetail = :detail, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, detail: String?, updatedAt: Long)

    @Query("DELETE FROM provider_profiles WHERE id = :id")
    suspend fun deleteProfile(id: String)
}
