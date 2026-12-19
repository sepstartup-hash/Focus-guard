package com.example.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.DebugState
import com.example.R
import com.example.data.AppConfig
import com.example.data.DailyUsage
import com.example.study.StudyModePrefs
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun DashboardScreen(
    config: AppConfig?,
    usage: DailyUsage?,
    onSettingsClick: () -> Unit,
    onRequestFrictionUnlock: () -> Unit
) {
    val dailyLimit = config?.dailyQuotaMinutes ?: 30
    val minutesUsed = usage?.minutesUsed ?: 0
    val remaining = maxOf(0, dailyLimit - minutesUsed)
    val progress = if (dailyLimit > 0) (minutesUsed.toFloat() / dailyLimit).coerceAtMost(1f) else 1f

    val waitHours = config?.waitingPeriodHours ?: 72

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
        ) {
            // Header Section
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        "Commitment Device",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "CORE BLOCK".uppercase(),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.5).sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                
                val infiniteTransition = rememberInfiniteTransition(label = "pulse")
                val alpha by infiniteTransition.animateFloat(
                    initialValue = 1f,
                    targetValue = 0.3f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(1000, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "pulse_alpha"
                )

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = alpha))
                    )
                }
            }

            // Subtle Study Mode Active Status Indicator & Optional Study Debug Card
            val dashboardContext = androidx.compose.ui.platform.LocalContext.current
            LaunchedEffect(Unit) {
                StudyModePrefs.syncDebugState(dashboardContext)
            }
            val studyRemainingMinutes by DebugState.studyModeRemainingMinutes.collectAsState()
            val studyDebugEnabled by DebugState.studyDebugEnabled.collectAsState()
            val studyDetectedState by DebugState.studyDetectedState.collectAsState()
            val studyTimerSeconds by DebugState.studyTimerProgressSeconds.collectAsState()
            val studyMatchedSource by DebugState.studyMatchedSource.collectAsState()
            val studyViolations by DebugState.studyViolationsBlocked.collectAsState()

            if (studyRemainingMinutes > 0) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("study_mode_active_banner"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "${stringResource(R.string.study_mode_active_title)} — ${stringResource(R.string.study_mode_remaining_fmt, studyRemainingMinutes)}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = if (studyMatchedSource != "None") studyMatchedSource else "Locked",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            if (studyDebugEnabled) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                        .padding(16.dp)
                        .testTag("study_debug_card")
                ) {
                    Text(
                        text = stringResource(R.string.study_debug_card_title),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    DiagnosticRow(
                        label = "Detected State",
                        value = studyDetectedState,
                        valueColor = when (studyDetectedState) {
                            "Study Mode Active" -> Color(0xFF4ADE80)
                            "Studying" -> Color(0xFFFBBF24)
                            else -> Color(0xFFA0AEC0)
                        }
                    )
                    DiagnosticRow("Timer Progress", "$studyTimerSeconds / 30 sec", MaterialTheme.colorScheme.primary)
                    DiagnosticRow("Matched Source", studyMatchedSource, Color(0xFF93C5FD))
                    DiagnosticRow("Violations Blocked", "$studyViolations")
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (studyTimerSeconds / 30f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    )
                }
            }

            // Main Consumption Quota Card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(32.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(32.dp))
                    .padding(24.dp)
            ) {
                // Active Shield Badge
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.2f))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        "Active Shield".uppercase(),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Column {
                    Text(
                        "Daily Short-Form Quota",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        modifier = Modifier.padding(top = 8.dp)
                    ) {
                        Text(
                            "$minutesUsed",
                            modifier = Modifier.alignByBaseline(),
                            fontSize = 60.sp,
                            fontWeight = FontWeight.Light,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontFamily = FontFamily.SansSerif
                        )
                        Text(
                            " / ${dailyLimit}m",
                            modifier = Modifier.alignByBaseline(),
                            fontSize = 24.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Progress Bar
                    val barColor = MaterialTheme.colorScheme.primary
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 24.dp)
                            .height(12.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progress)
                                .clip(CircleShape)
                                .background(barColor)
                                .drawBehind {
                                    drawCircle(
                                        color = barColor.copy(alpha = 0.5f),
                                        radius = size.height * 2,
                                        center = Offset(size.width, size.height / 2)
                                    )
                                }
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val exhaustionLabel = if (progress >= 1f) "QUOTA EXHAUSTED — RESETS AT 12:00 AM" else "RESETS AT 12:00 AM MIDNIGHT"
                        Text(
                            exhaustionLabel,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "Monitoring Live",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            
            // --- DIAGNOSTICS PANEL ---
            val isConnected by DebugState.isServiceConnected.collectAsState()
            val lastEvent by DebugState.lastEventTime.collectAsState()
            val currentPkg by DebugState.currentPackage.collectAsState()
            val isShorts by DebugState.isCurrentlyShorts.collectAsState()
            val shortsCount by DebugState.shortsDetectedCount.collectAsState()
            val timerUpdates by DebugState.timerUpdates.collectAsState()
            val dbWrites by DebugState.dbWrites.collectAsState()
            val blocks by DebugState.blockTriggers.collectAsState()
            val uiDump by DebugState.lastUiDump.collectAsState()
            val detectionReason by DebugState.detectionReason.collectAsState()
            val timerRunning by DebugState.timerRunning.collectAsState()
            val lastTimerTick by DebugState.lastTimerTick.collectAsState()
            val dbConfigStatus by DebugState.dbConfigStatus.collectAsState()
            val settingsLockActive by DebugState.settingsLockActive.collectAsState()
            val settingsSessionUnlocked by DebugState.settingsSessionUnlocked.collectAsState()
            
            val context = androidx.compose.ui.platform.LocalContext.current
            val isPasswordConfigured = remember {
                com.example.security.PasswordManager.isPasswordSet(context)
            }
            val hasAdmin = remember {
                val dpm = context.getSystemService(android.content.Context.DEVICE_POLICY_SERVICE) as android.app.admin.DevicePolicyManager
                val adminName = android.content.ComponentName(context, com.example.AdminReceiver::class.java)
                dpm.isAdminActive(adminName)
            }
            
            val pendingTime = config?.pendingRemovalRequestTime
            val isPending = pendingTime != null
            val now = System.currentTimeMillis()
            val remainingCooldownStr = if (isPending) {
                val waitMs = (config?.waitingPeriodHours ?: 24) * 3600 * 1000L
                val diff = waitMs - (now - pendingTime!!)
                if (diff > 0) "${diff / 3600000}h" else "Expired"
            } else "N/A"
            
            val lastSync = if (config?.lastCloudSyncTimeMillis != null && config.lastCloudSyncTimeMillis > 0) {
                SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(config.lastCloudSyncTimeMillis))
            } else "Never"

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF2D3748))
                    .border(1.dp, Color(0xFF4A5568), RoundedCornerShape(16.dp))
                    .padding(16.dp)
            ) {
                Text("Diagnostics Panel", color = Color.White, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(8.dp))
                
                DiagnosticRow("A11y Service Connected", if (isConnected) "YES" else "NO", if (isConnected) Color(0xFF4ADE80) else Color(0xFFF87171))
                DiagnosticRow("Device Admin Enabled", if (hasAdmin) "YES" else "NO", if (hasAdmin) Color(0xFF4ADE80) else Color(0xFFF87171))
                DiagnosticRow("Guard Password Set", if (isPasswordConfigured) "YES" else "NO", if (isPasswordConfigured) Color(0xFF4ADE80) else Color(0xFFF87171))
                DiagnosticRow("Settings Lock Overlay", if (settingsLockActive) "LOCKED" else "IDLE", if (settingsLockActive) Color(0xFFFBBF24) else Color(0xFF4ADE80))
                DiagnosticRow("Settings Session", if (settingsSessionUnlocked) "UNLOCKED" else "LOCKED", if (settingsSessionUnlocked) Color(0xFFFBBF24) else Color(0xFF4ADE80))
                DiagnosticRow("Firebase Connected", "YES", Color(0xFF4ADE80))
                DiagnosticRow("Last Cloud Sync", lastSync)
                DiagnosticRow("Pending Removal Request", if (isPending) "YES" else "NO", if (isPending) Color(0xFFFBBF24) else Color(0xFF4ADE80))
                DiagnosticRow("Remaining Cooldown", remainingCooldownStr)
                Spacer(modifier = Modifier.height(8.dp))
                DiagnosticRow("Last Event Time", lastEvent)
                DiagnosticRow("Foreground Package", currentPkg)
                DiagnosticRow("Currently Shorts?", if (isShorts) "YES" else "NO", if (isShorts) Color(0xFFFBBF24) else Color.Gray)
                DiagnosticRow("Detection Reason", detectionReason, Color(0xFF93C5FD))
                DiagnosticRow("Timer Coroutine Active", if(timerRunning) "YES" else "NO", if(timerRunning) Color(0xFF4ADE80) else Color.Red)
                DiagnosticRow("Last Timer Tick", lastTimerTick)
                DiagnosticRow("DB Config Status", dbConfigStatus)
                DiagnosticRow("Shorts Detected Count", "$shortsCount")
                DiagnosticRow("Timer Updates", "$timerUpdates")
                DiagnosticRow("Database Writes", "$dbWrites")
                DiagnosticRow("Block Triggers", "$blocks")
                
                Spacer(modifier = Modifier.height(16.dp))
                Text("Last YouTube/IG UI Dump:", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .background(Color.Black)
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        uiDump,
                        color = Color(0xFF4ADE80),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 12.sp
                    )
                }
            }
            // -------------------------

            Spacer(modifier = Modifier.height(20.dp))

            // Target Apps Section
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(24.dp))
                    .padding(20.dp)
            ) {
                Text("RESTRICTED CHANNELS", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
                Spacer(modifier = Modifier.height(16.dp))
                TargetAppRow("YT", "YouTube Shorts", Color(0xFFEF4444), "Active")
                HorizontalDivider(modifier = Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.outline)
                TargetAppRow("IG", "Instagram Reels", Color(0xFFC084FC), "Active")
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Bottom Action Area
            Button(
                onClick = onRequestFrictionUnlock,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.background),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text("Request Friction Unlock", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = onSettingsClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Text("MODIFY CORE PARAMETERS", fontWeight = FontWeight.Bold, fontSize = 12.sp, letterSpacing = 1.sp)
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
fun DiagnosticRow(label: String, value: String, valueColor: Color = Color(0xFFA0AEC0)) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = Color(0xFFA0AEC0), fontSize = 12.sp)
        Text(value, color = valueColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
fun TargetAppRow(iconText: String, name: String, color: Color, status: String, alpha: Float = 1f) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().alpha(alpha)) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(color.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center
        ) {
            Text(iconText, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(name, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(modifier = Modifier.weight(1f))
        Text(status, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
