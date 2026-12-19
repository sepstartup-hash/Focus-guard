package com.example.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class FocusRepository(private val db: AppDatabase) {
    val configDao = db.configDao()
    val usageDao = db.usageDao()
    val requestDao = db.requestDao()

    fun getTodayDateLabel(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
    }

    val configFlow: Flow<AppConfig> = configDao.getConfigFlow().map { it ?: AppConfig() }
    
    fun dateTickerFlow(pollIntervalMs: Long = 1000L): Flow<String> = flow {
        while (true) {
            emit(getTodayDateLabel())
            delay(pollIntervalMs)
        }
    }.distinctUntilChanged()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun getTodayUsageFlow(): Flow<DailyUsage> {
        return dateTickerFlow().flatMapLatest { today ->
            usageDao.getUsageFlow(today).map { it ?: DailyUsage(dateLabel = today) }
        }
    }

    suspend fun incrementUsageMinutes() {
        val today = getTodayDateLabel()
        val currentUsage = usageDao.getUsage(today) ?: DailyUsage(dateLabel = today)
        val newUsage = currentUsage.copy(
            minutesUsed = currentUsage.minutesUsed + 1,
            lastUpdatedMillis = System.currentTimeMillis()
        )
        usageDao.insertUsage(newUsage)
    }

    suspend fun incrementUsageSeconds(seconds: Int) {
         // Simplify by tracking internally, but to avoid too many DB writes,
         // maybe the service can accumulate seconds and write minutes?
         // We will add a method for the service to add seconds.
    }
}
