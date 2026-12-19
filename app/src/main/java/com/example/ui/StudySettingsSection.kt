package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.DebugState
import com.example.R
import com.example.security.PasswordManager
import com.example.study.StudyModePrefs

@Composable
fun StudySettingsSection() {
    val context = LocalContext.current

    var isUnlocked by remember { mutableStateOf(!PasswordManager.isPasswordSet(context)) }
    var passwordInput by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }

    var debugEnabled by remember { mutableStateOf(StudyModePrefs.isStudyDebugEnabled(context)) }
    var customStudyApps by remember { mutableStateOf(StudyModePrefs.getCustomStudyPackages(context).sorted()) }
    var customBlockedGames by remember { mutableStateOf(StudyModePrefs.getCustomBlockedGames(context).sorted()) }
    var customDistractingApps by remember { mutableStateOf(StudyModePrefs.getCustomDistractingPackages(context).sorted()) }

    // One-time locked alert audio slots (permanent once isAudioSetupLocked == true)
    var isAudioLocked by remember { mutableStateOf(StudyModePrefs.isAudioSetupLocked(context)) }
    val pendingAudioSlots = remember {
        val initial = StudyModePrefs.getAlertAudioSlots(context)
        mutableStateListOf(
            initial.getOrElse(0) { "" },
            initial.getOrElse(1) { "" },
            initial.getOrElse(2) { "" }
        )
    }
    var activeSlotIndex by remember { mutableStateOf(0) }

    var newStudyPkg by remember { mutableStateOf("") }
    var studyPkgError by remember { mutableStateOf<String?>(null) }
    var newGamePkg by remember { mutableStateOf("") }
    var gamePkgError by remember { mutableStateOf<String?>(null) }
    var newDistractingPkg by remember { mutableStateOf("") }
    var distractingPkgError by remember { mutableStateOf<String?>(null) }

    val detectedState by DebugState.studyDetectedState.collectAsState()
    val timerSeconds by DebugState.studyTimerProgressSeconds.collectAsState()
    val matchedSource by DebugState.studyMatchedSource.collectAsState()
    val remainingMinutes by DebugState.studyModeRemainingMinutes.collectAsState()

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (!isAudioLocked && uri != null && activeSlotIndex in 0..2) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            pendingAudioSlots[activeSlotIndex] = uri.toString()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(32.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(32.dp))
            .padding(24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.study_settings_section_title),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (!isUnlocked) {
            Text(
                text = stringResource(R.string.study_settings_locked_subtitle),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = passwordInput,
                onValueChange = {
                    passwordInput = it
                    passwordError = null
                },
                label = { Text(stringResource(R.string.study_settings_password_label)) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                isError = passwordError != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("study_settings_password_input"),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                )
            )
            if (passwordError != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = passwordError!!,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    when (val res = PasswordManager.verifyPassword(context, passwordInput)) {
                        PasswordManager.VerifyResult.Success,
                        PasswordManager.VerifyResult.NotConfigured -> {
                            passwordInput = ""
                            passwordError = null
                            isUnlocked = true
                        }
                        is PasswordManager.VerifyResult.WrongPassword -> {
                            passwordInput = ""
                            passwordError = "Wrong password (${res.attemptsRemaining} attempts left)"
                        }
                        is PasswordManager.VerifyResult.LockedOut -> {
                            passwordInput = ""
                            passwordError = "Too many attempts. Try again in ${res.secondsRemaining}s"
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("study_settings_unlock_button"),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Text(
                    text = stringResource(R.string.study_settings_unlock_button),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
        } else {
            // Optional Study Detection Debug Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = stringResource(R.string.study_debug_toggle_label),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.study_debug_toggle_desc),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = debugEnabled,
                    onCheckedChange = { checked ->
                        debugEnabled = checked
                        StudyModePrefs.setStudyDebugEnabled(context, checked)
                    },
                    modifier = Modifier.testTag("study_debug_toggle")
                )
            }

            if (debugEnabled) {
                Spacer(modifier = Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.background)
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp))
                        .padding(12.dp)
                ) {
                    StudyReadoutLine("Detected State", detectedState)
                    StudyReadoutLine("Timer Progress", "$timerSeconds / 30 sec")
                    StudyReadoutLine("Matched Source", matchedSource)
                    if (remainingMinutes > 0) {
                        StudyReadoutLine("Study Mode", "$remainingMinutes min left")
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 20.dp),
                color = MaterialTheme.colorScheme.outline
            )

            // Custom Study Apps Whitelist
            Text(
                text = stringResource(R.string.study_custom_apps_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newStudyPkg,
                    onValueChange = {
                        newStudyPkg = it
                        studyPkgError = null
                    },
                    label = { Text(stringResource(R.string.study_custom_apps_hint), fontSize = 12.sp) },
                    singleLine = true,
                    isError = studyPkgError != null,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("custom_study_app_input"),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        if (StudyModePrefs.addCustomStudyPackage(context, newStudyPkg)) {
                            customStudyApps = StudyModePrefs.getCustomStudyPackages(context).sorted()
                            newStudyPkg = ""
                            studyPkgError = null
                        } else {
                            studyPkgError = "Enter a valid package name"
                        }
                    },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("add_custom_study_app_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.study_add_package_button))
                }
            }
            if (studyPkgError != null) {
                Text(studyPkgError!!, color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
            }
            Spacer(modifier = Modifier.height(8.dp))
            customStudyApps.forEach { pkg ->
                RemovableItemRow(
                    label = pkg,
                    tag = "remove_study_app_$pkg",
                    onRemove = {
                        StudyModePrefs.removeCustomStudyPackage(context, pkg)
                        customStudyApps = StudyModePrefs.getCustomStudyPackages(context).sorted()
                    }
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 20.dp),
                color = MaterialTheme.colorScheme.outline
            )

            // Extra Blocked Games List
            Text(
                text = stringResource(R.string.study_blocked_games_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Games categorized by Android plus BGMI, Free Fire, and Minecraft trigger one random alert clip per game session during Study Mode.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newGamePkg,
                    onValueChange = {
                        newGamePkg = it
                        gamePkgError = null
                    },
                    label = { Text(stringResource(R.string.study_blocked_games_hint), fontSize = 12.sp) },
                    singleLine = true,
                    isError = gamePkgError != null,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("custom_blocked_game_input"),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        if (StudyModePrefs.addCustomBlockedGame(context, newGamePkg)) {
                            customBlockedGames = StudyModePrefs.getCustomBlockedGames(context).sorted()
                            newGamePkg = ""
                            gamePkgError = null
                        } else {
                            gamePkgError = "Enter a valid package name"
                        }
                    },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("add_custom_blocked_game_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.study_add_package_button))
                }
            }
            if (gamePkgError != null) {
                Text(gamePkgError!!, color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
            }
            Spacer(modifier = Modifier.height(8.dp))
            customBlockedGames.forEach { pkg ->
                RemovableItemRow(
                    label = pkg,
                    tag = "remove_blocked_game_$pkg",
                    onRemove = {
                        StudyModePrefs.removeCustomBlockedGame(context, pkg)
                        customBlockedGames = StudyModePrefs.getCustomBlockedGames(context).sorted()
                    }
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 20.dp),
                color = MaterialTheme.colorScheme.outline
            )

            // Extra Distracting Apps List
            Text(
                text = stringResource(R.string.study_distracting_apps_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.study_distracting_apps_desc),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newDistractingPkg,
                    onValueChange = {
                        newDistractingPkg = it
                        distractingPkgError = null
                    },
                    label = { Text(stringResource(R.string.study_distracting_apps_hint), fontSize = 12.sp) },
                    singleLine = true,
                    isError = distractingPkgError != null,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("custom_distracting_app_input"),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        if (StudyModePrefs.addCustomDistractingPackage(context, newDistractingPkg)) {
                            customDistractingApps = StudyModePrefs.getCustomDistractingPackages(context).sorted()
                            newDistractingPkg = ""
                            distractingPkgError = null
                        } else {
                            distractingPkgError = "Enter a valid package name"
                        }
                    },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("add_custom_distracting_app_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(stringResource(R.string.study_add_package_button))
                }
            }
            if (distractingPkgError != null) {
                Text(distractingPkgError!!, color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
            }
            Spacer(modifier = Modifier.height(8.dp))
            customDistractingApps.forEach { pkg ->
                RemovableItemRow(
                    label = pkg,
                    tag = "remove_distracting_app_$pkg",
                    onRemove = {
                        StudyModePrefs.removeCustomDistractingPackage(context, pkg)
                        customDistractingApps = StudyModePrefs.getCustomDistractingPackages(context).sorted()
                    }
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 20.dp),
                color = MaterialTheme.colorScheme.outline
            )

            // Fixed 3-Slot Alert Audio Configuration (PERMANENTLY READ-ONLY once isAudioSetupLocked == true)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.study_alert_audio_title),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.height(8.dp))

            if (isAudioLocked) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("audio_setup_locked_banner"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = stringResource(R.string.study_audio_locked_label),
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.study_audio_locked_label),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }

                // Read-only display of all 3 audio slots (NO edit/change/remove controls)
                val lockedSlots = remember(isAudioLocked) { StudyModePrefs.getAlertAudioSlots(context) }
                lockedSlots.forEachIndexed { index, uriStr ->
                    val slotNumber = index + 1
                    val displayName = remember(uriStr) {
                        if (uriStr.isBlank()) "" else StudyModePrefs.getAudioDisplayName(context, uriStr)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.background)
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("locked_audio_slot_$slotNumber"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.study_audio_slot_fmt, slotNumber),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (displayName.isNotEmpty()) {
                                    displayName
                                } else {
                                    stringResource(R.string.study_alert_audio_empty)
                                },
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = if (displayName.isNotEmpty()) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = stringResource(R.string.study_audio_locked_label),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            } else {
                // One-time setup fallback ONLY for installs upgraded before onboarding audio setup existed
                Text(
                    text = stringResource(R.string.study_audio_onboarding_subtitle),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))
                pendingAudioSlots.forEachIndexed { index, uriStr ->
                    val slotNumber = index + 1
                    val displayName = remember(uriStr) {
                        if (uriStr.isBlank()) "" else StudyModePrefs.getAudioDisplayName(context, uriStr)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.background)
                            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.study_audio_slot_fmt, slotNumber),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (displayName.isNotEmpty()) displayName else stringResource(R.string.study_audio_slot_empty),
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (uriStr.isNotEmpty()) {
                            IconButton(
                                onClick = { pendingAudioSlots[index] = "" },
                                modifier = Modifier.testTag("settings_clear_audio_slot_$slotNumber")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.study_remove_item_desc),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        TextButton(
                            onClick = {
                                activeSlotIndex = index
                                audioPickerLauncher.launch(arrayOf("audio/*"))
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("settings_pick_audio_slot_$slotNumber")
                        ) {
                            Text(
                                text = if (uriStr.isEmpty()) {
                                    stringResource(R.string.study_audio_pick_button)
                                } else {
                                    stringResource(R.string.study_audio_change_button)
                                },
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = {
                        StudyModePrefs.saveOnboardingAudioAndLock(
                            context = context,
                            uri1 = pendingAudioSlots[0],
                            uri2 = pendingAudioSlots[1],
                            uri3 = pendingAudioSlots[2]
                        )
                        isAudioLocked = StudyModePrefs.isAudioSetupLocked(context)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("settings_lock_audio_confirm_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.study_audio_save_confirm_button),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun StudyReadoutLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun RemovableItemRow(label: String, tag: String, onRemove: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.background)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        IconButton(
            onClick = onRemove,
            modifier = Modifier.testTag(tag)
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = stringResource(R.string.study_remove_item_desc),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
