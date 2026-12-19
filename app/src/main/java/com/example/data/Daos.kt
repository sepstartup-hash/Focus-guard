package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ConfigDao {
    @Query("SELECT * FROM app_config WHERE id = 1")
    fun getConfigFlow(): Flow<AppConfig?>

    @Query("SELECT * FROM app_config WHERE id = 1")
    suspend fun getConfig(): AppConfig?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConfig(config: AppConfig)

    @Update
    suspend fun updateConfig(config: AppConfig)
}

@Dao
interface UsageDao {
    @Query("SELECT * FROM daily_usage WHERE dateLabel = :dateLabel")
    fun getUsageFlow(dateLabel: String): Flow<DailyUsage?>

    @Query("SELECT * FROM daily_usage WHERE dateLabel = :dateLabel")
    suspend fun getUsage(dateLabel: String): DailyUsage?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUsage(usage: DailyUsage)
}

@Dao
interface RequestDao {
    @Query("SELECT * FROM unlock_requests ORDER BY requestTimeMillis DESC LIMIT 1")
    fun getLatestRequestFlow(): Flow<UnlockRequest?>
    
    @Query("SELECT * FROM unlock_requests ORDER BY requestTimeMillis DESC LIMIT 1")
    suspend fun getLatestRequest(): UnlockRequest?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRequest(request: UnlockRequest)
    
    @Update
    suspend fun updateRequest(request: UnlockRequest)
}
