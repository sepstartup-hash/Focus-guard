package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.FirebaseCloudSync
import com.example.api.AiReviewService
import com.example.data.AppConfig
import com.example.data.DailyUsage
import com.example.data.FocusRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainViewModel(private val repository: FocusRepository, application: Application) : AndroidViewModel(application) {
    private val aiService = AiReviewService()
    private val cloudSync = FirebaseCloudSync(repository, application)

    init {
        viewModelScope.launch {
            val current = repository.configDao.getConfig()
            if (current != null) {
                if (current.dailyQuotaMinutes == 20 && current.pendingDailyQuotaMinutes == null) {
                    val updated = current.copy(dailyQuotaMinutes = 30)
                    repository.configDao.insertConfig(updated)
                }
            } else {
                repository.configDao.insertConfig(AppConfig(dailyQuotaMinutes = 30, waitingPeriodHours = 72))
            }
            if (cloudSync.isConnected()) {
                cloudSync.syncDataOnLogin()
            }
        }
    }

    val configFlow = repository.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    val usageFlow = flow {
        while (true) {
            emit(repository.getTodayDateLabel())
            delay(5000L) // continuously poll every 5 seconds for midnight rollover
        }
    }
        .distinctUntilChanged()
        .flatMapLatest { date ->
            repository.usageDao.getUsageFlow(date).map { it ?: DailyUsage(dateLabel = date) }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )
    
    private val _isSubmittingEssay = MutableStateFlow(false)
    val isSubmittingEssay = _isSubmittingEssay.asStateFlow()
    
    private val _essayFeedback = MutableStateFlow<String?>(null)
    val essayFeedback = _essayFeedback.asStateFlow()

    fun requestRuleChange(newLimit: Int) {
        viewModelScope.launch {
            val current = repository.configDao.getConfig() ?: AppConfig()
            val updated = current.copy(
                pendingDailyQuotaMinutes = newLimit,
                ruleChangeRequestTimeMillis = System.currentTimeMillis()
            )
            repository.configDao.insertConfig(updated)
            if (cloudSync.isConnected()) {
                val usage = repository.usageDao.getUsage(repository.getTodayDateLabel()) ?: DailyUsage(repository.getTodayDateLabel())
                cloudSync.uploadToCloud(updated, usage)
            }
        }
    }

    fun startRemovalProcess(essay: String) {
        viewModelScope.launch {
            val current = repository.configDao.getConfig() ?: AppConfig()
            val updated = current.copy(
                pendingRemovalRequestTime = System.currentTimeMillis(),
                removalEssay = essay
            )
            repository.configDao.insertConfig(updated)
            if (cloudSync.isConnected()) {
                val usage = repository.usageDao.getUsage(repository.getTodayDateLabel()) ?: DailyUsage(repository.getTodayDateLabel())
                cloudSync.uploadToCloud(updated, usage)
            }
        }
    }
    
    fun cancelRemovalProcess() {
        viewModelScope.launch {
            val current = repository.configDao.getConfig() ?: AppConfig()
            val updated = current.copy(
                pendingRemovalRequestTime = null,
                removalEssay = null
            )
            repository.configDao.insertConfig(updated)
            if (cloudSync.isConnected()) {
                val usage = repository.usageDao.getUsage(repository.getTodayDateLabel()) ?: DailyUsage(repository.getTodayDateLabel())
                cloudSync.uploadToCloud(updated, usage)
            }
        }
    }

    fun submitEssayForUnlock(essay: String, onSuccess: () -> Unit) {
        viewModelScope.launch {
            _isSubmittingEssay.value = true
            _essayFeedback.value = null
            
            val result = aiService.reviewEssay(essay)
            
            if (result.approved) {
                // Temporarily unlock for 2 hours
                val current = repository.configDao.getConfig() ?: AppConfig()
                val updated = current.copy(
                    temporaryUnlockUntil = System.currentTimeMillis() + (2 * 3600 * 1000L)
                )
                repository.configDao.insertConfig(updated)
                onSuccess()
            } else {
                _essayFeedback.value = result.feedback
            }
            
            _isSubmittingEssay.value = false
        }
    }
}
