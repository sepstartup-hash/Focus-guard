package com.example.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppConfig
import com.example.data.DailyUsage

@Composable
fun InterventionScreen(
    config: AppConfig?,
    usage: DailyUsage?,
    onBeginRemoval: (String) -> Unit,
    onCancel: () -> Unit
) {
    var isWritingEssay by remember { mutableStateOf(false) }
    var essayText by remember { mutableStateOf("") }
    
    val pendingRemovalTime = config?.pendingRemovalRequestTime
    val isPending = pendingRemovalTime != null
    val now = System.currentTimeMillis()
    val waitTimeMillis = (config?.waitingPeriodHours ?: 24) * 60 * 60 * 1000L
    val canRemove = isPending && (now - pendingRemovalTime!! > waitTimeMillis)
    
    val remainingCooldown = if (isPending && !canRemove) {
        val remainingObj = waitTimeMillis - (now - pendingRemovalTime!!)
        remainingObj / (1000 * 60 * 60)
    } else 0
    
    if (isPending && !canRemove) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "REMOVAL PENDING",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "A removal request is currently processing.\nCooldown remaining: $remainingCooldown hours.",
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(32.dp))
                Button(onClick = onCancel, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text("Cancel Removal Request")
                }
            }
        }
        return
    }

    if (canRemove) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "COOLDOWN EXPIRED",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "You may now remove device admin and accessibility permissions in the settings.",
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        return
    }

    if (isWritingEssay) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp)
            ) {
                Text(
                    text = "REMOVAL REFLECTION",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "You must explain why you want to remove protection. Minimum 500 characters. Your progress will be saved, and a 24-hour waiting period will begin.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(24.dp))
                OutlinedTextField(
                    value = essayText,
                    onValueChange = { essayText = it },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    label = { Text("Explanation") },
                    textStyle = LocalTextStyle.current.copy(lineHeight = 22.sp)
                )
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = "${essayText.length} / 500 characters",
                    color = if (essayText.length >= 500) Color(0xFF4ADE80) else MaterialTheme.colorScheme.error,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    OutlinedButton(
                        onClick = { isWritingEssay = false },
                        modifier = Modifier.weight(1f).height(56.dp)
                    ) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            if (essayText.length >= 500) {
                                onBeginRemoval(essayText)
                            }
                        },
                        modifier = Modifier.weight(1f).height(56.dp),
                        enabled = essayText.length >= 500
                    ) {
                        Text("Start Wait")
                    }
                }
            }
        }
        return
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "INTERVENTION",
                fontSize = 28.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 2.sp,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "You created these restrictions intentionally.\nDo not make impulsive decisions.",
                fontSize = 16.sp,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(40.dp))

            // Stats
            val minsSaved = config?.totalTimeSavedMinutes ?: 0
            val days = config?.daysProtected ?: 0
            val streak = config?.streakDays ?: 0
            val limit = config?.dailyQuotaMinutes ?: 0
            val used = usage?.minutesUsed ?: 0
            val remaining = maxOf(0, limit - used)

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                StatRow("Total Time Saved", "$minsSaved minutes")
                StatRow("Days Protected", "$days days")
                StatRow("Current Streak", "$streak days")
                StatRow("Today's Quota Remaining", "$remaining minutes")
            }

            Spacer(modifier = Modifier.height(40.dp))
            
            Button(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text("I Will Stay Protected")
            }
            
            Spacer(modifier = Modifier.height(16.dp))
            
            TextButton(
                onClick = { isWritingEssay = true }
            ) {
                Text("Request Removal", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(16.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
        Text(value, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold)
    }
}
