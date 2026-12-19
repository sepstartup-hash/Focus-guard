package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "app_config")
data class AppConfig(
    @PrimaryKey val id: Int = 1,
    val dailyQuotaMinutes: Int = 30,
    val pendingDailyQuotaMinutes: Int? = null,
    val ruleChangeRequestTimeMillis: Long? = null,
    val waitingPeriodHours: Int = 72, // Configurable waiting period
    val accountabilityPartnerCode: String? = null,
    val isAppEnabled: Boolean = true,
    val temporaryUnlockUntil: Long = 0L, // Timestamp until unlocked
    
    // ANTI-BYPASS & CLOUD PERSISTENCE FIELDS
    val pendingRemovalRequestTime: Long? = null,
    val removalEssay: String? = null,
    val streakDays: Int = 0,
    val totalTimeSavedMinutes: Int = 0,
    val daysProtected: Int = 0,
    val lastCloudSyncTimeMillis: Long = 0L
)

@Entity(tableName = "daily_usage")
data class DailyUsage(
    @PrimaryKey val dateLabel: String, // e.g. "2023-10-25"
    val minutesUsed: Int = 0,
    val lastUpdatedMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "unlock_requests")
data class UnlockRequest(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val requestTimeMillis: Long = System.currentTimeMillis(),
    val essayText: String,
    val isApproved: Boolean = false,
    val aiFeedback: String = "",
    val cooldownEndsAt: Long = 0L
)
