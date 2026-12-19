package com.example

import android.content.Context
import android.util.Log
import com.example.data.AppConfig
import com.example.data.DailyUsage
import com.example.data.FocusRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

class FirebaseCloudSync(private val repository: FocusRepository, private val context: Context) {

    private val TAG = "FirebaseCloudSync"
    
    private val auth by lazy { FirebaseAuth.getInstance() }
    private val firestore by lazy { FirebaseFirestore.getInstance() }
    
    fun isConnected(): Boolean {
        return try {
            FirebaseApp.getInstance()
            auth.currentUser != null
        } catch (e: Exception) {
            false
        }
    }

    suspend fun syncDataOnLogin() = withContext(Dispatchers.IO) {
        try {
            val user = auth.currentUser ?: return@withContext
            val docRef = firestore.collection("users").document(user.uid)
            val snapshot = docRef.get().await()

            if (snapshot.exists()) {
                val cloudConfig = snapshot.toObject(AppConfig::class.java)
                if (cloudConfig != null) {
                    val localConfig = repository.configDao.getConfig()
                    
                    // Conflict resolution: prefer more restrictive state Let's assume more restrictive means lower daily quota OR existing pending removal
                    val resolvedConfig = if (localConfig == null) {
                        cloudConfig
                    } else {
                        // Merge logic: prefer smaller daily quota
                        val minQuota = minOf(localConfig.dailyQuotaMinutes, cloudConfig.dailyQuotaMinutes)
                        val maxWait = maxOf(localConfig.waitingPeriodHours, cloudConfig.waitingPeriodHours)
                        val maxStreak = maxOf(localConfig.streakDays, cloudConfig.streakDays)
                        val maxTimeSaved = maxOf(localConfig.totalTimeSavedMinutes, cloudConfig.totalTimeSavedMinutes)
                        
                        // Prevent bypass: if pending removal was active on cloud, restore it
                        val activePendingRemoval = localConfig.pendingRemovalRequestTime ?: cloudConfig.pendingRemovalRequestTime
                        
                        localConfig.copy(
                            dailyQuotaMinutes = minQuota,
                            waitingPeriodHours = maxWait,
                            streakDays = maxStreak,
                            totalTimeSavedMinutes = maxTimeSaved,
                            pendingRemovalRequestTime = activePendingRemoval,
                            lastCloudSyncTimeMillis = System.currentTimeMillis()
                        )
                    }
                    
                    repository.configDao.insertConfig(resolvedConfig)
                    Log.i(TAG, "Successfully synced config from cloud")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Sync failed: ${e.message}")
        }
    }

    suspend fun uploadToCloud(config: AppConfig, usage: DailyUsage) = withContext(Dispatchers.IO) {
        try {
            val user = auth.currentUser ?: return@withContext
            val docRef = firestore.collection("users").document(user.uid)
            
            val dataMap = mapOf(
                "config" to config,
                "usage" to usage,
                "lastSync" to System.currentTimeMillis()
            )
            docRef.set(dataMap).await()
            Log.i(TAG, "Successfully uploaded data to cloud")
            
            repository.configDao.insertConfig(config.copy(lastCloudSyncTimeMillis = System.currentTimeMillis()))
        } catch (e: Exception) {
            Log.e(TAG, "Upload failed: ${e.message}")
        }
    }
}
