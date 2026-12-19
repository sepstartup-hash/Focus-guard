package com.example

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.example.data.AppDatabase
import com.example.data.FocusRepository
import com.example.security.PasswordManager
import com.example.study.StudyModePrefs
import com.example.ui.BlockScreen
import com.example.ui.DashboardScreen
import com.example.ui.EssayScreen
import com.example.ui.InterventionScreen
import com.example.ui.MainViewModel
import com.example.ui.PasswordSetupScreen
import com.example.ui.SettingsScreen
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {

    private fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val expectedComponentName = ComponentName(context, ContentBlockerAccessibilityService::class.java)
        val enabledServicesSetting = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val colonSplitter = TextUtils.SimpleStringSplitter(':')
        colonSplitter.setString(enabledServicesSetting)
        while (colonSplitter.hasNext()) {
            val componentNameString = colonSplitter.next()
            val enabledService = ComponentName.unflattenFromString(componentNameString)
            if (enabledService != null && enabledService == expectedComponentName) {
                return true
            }
        }
        return false
    }

    private fun isDeviceAdminEnabled(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val adminName = ComponentName(context, AdminReceiver::class.java)
        return dpm.isAdminActive(adminName)
    }

    private var currentIntent by mutableStateOf<Intent?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        currentIntent = intent
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        currentIntent = intent
        
        setContent {
            MyApplicationTheme {
                val db = AppDatabase.getDatabase(applicationContext)
                val repository = FocusRepository(db)
                val viewModel: MainViewModel = viewModel(factory = object : ViewModelProvider.Factory {
                    override fun <T : ViewModel> create(modelClass: Class<T>): T {
                        return MainViewModel(repository, application) as T
                    }
                })
                
                var isPasswordSet by remember { mutableStateOf(PasswordManager.isPasswordSet(this@MainActivity)) }
                var hasA11yPermission by remember { mutableStateOf(isAccessibilityServiceEnabled(this@MainActivity)) }
                var hasAdminPermission by remember { mutableStateOf(isDeviceAdminEnabled(this@MainActivity)) }
                
                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            isPasswordSet = PasswordManager.isPasswordSet(this@MainActivity)
                            hasA11yPermission = isAccessibilityServiceEnabled(this@MainActivity)
                            hasAdminPermission = isDeviceAdminEnabled(this@MainActivity)
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                val navController = rememberNavController()

                if (!isPasswordSet) {
                    PasswordSetupScreen(
                        onSaveSetup = { chosenPassword, audioSlots ->
                            val saved = PasswordManager.setPasswordOnce(this@MainActivity, chosenPassword)
                            if (saved || PasswordManager.isPasswordSet(this@MainActivity)) {
                                StudyModePrefs.saveOnboardingAudioAndLock(
                                    context = this@MainActivity,
                                    uri1 = audioSlots.getOrNull(0),
                                    uri2 = audioSlots.getOrNull(1),
                                    uri3 = audioSlots.getOrNull(2)
                                )
                                isPasswordSet = true
                                true
                            } else {
                                false
                            }
                        }
                    )
                } else if (!hasAdminPermission || !hasA11yPermission) {
                    PermissionScreen(
                        hasA11y = hasA11yPermission,
                        hasAdmin = hasAdminPermission,
                        onEnableA11y = {
                            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                            startActivity(intent)
                        },
                        onEnableAdmin = {
                            val compName = ComponentName(this@MainActivity, AdminReceiver::class.java)
                            val intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, compName)
                                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Focus Guard requires Device Admin to prevent unauthorized uninstallation.")
                            }
                            startActivity(intent)
                        }
                    )
                } else {
                    val activeIntent = currentIntent
                    val showBlockScreen = activeIntent?.getBooleanExtra("show_block_screen", false) ?: false
                    val isAdultBlock = activeIntent?.getBooleanExtra("is_adult_block", false) ?: false
                    val showInterventionScreen = activeIntent?.getBooleanExtra("show_intervention_screen", false) ?: false

                    LaunchedEffect(activeIntent) {
                        if (activeIntent?.getBooleanExtra("show_block_screen", false) == true) {
                            navController.navigate("block") { popUpTo(0) }
                        } else if (activeIntent?.getBooleanExtra("show_intervention_screen", false) == true) {
                            navController.navigate("intervention") { popUpTo(0) }
                        }
                    }
                    
                    NavHost(
                        navController = navController,
                        startDestination = if (showBlockScreen) "block" else if (showInterventionScreen) "intervention" else "dashboard"
                    ) {
                        composable("dashboard") {
                            val config by viewModel.configFlow.collectAsState()
                            val usage by viewModel.usageFlow.collectAsState()
                            DashboardScreen(
                                config = config,
                                usage = usage,
                                onSettingsClick = { navController.navigate("settings") },
                                onRequestFrictionUnlock = { navController.navigate("essay") }
                            )
                        }
                        composable("settings") {
                            val config by viewModel.configFlow.collectAsState()
                            SettingsScreen(
                                config = config,
                                onSaveNewLimit = { viewModel.requestRuleChange(it) },
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable("block") {
                            BlockScreen(
                                isAdultBlock = isAdultBlock,
                                onAppealClick = { navController.navigate("essay") }
                            )
                        }
                        composable("intervention") {
                            val config by viewModel.configFlow.collectAsState()
                            val usage by viewModel.usageFlow.collectAsState()
                            InterventionScreen(
                                config = config,
                                usage = usage,
                                onBeginRemoval = { essay -> viewModel.startRemovalProcess(essay) },
                                onCancel = {
                                    viewModel.cancelRemovalProcess()
                                    navController.navigate("dashboard") { popUpTo(0) }
                                }
                            )
                        }
                        composable("essay") {
                            val isSubmitting by viewModel.isSubmittingEssay.collectAsState()
                            val feedback by viewModel.essayFeedback.collectAsState()
                            EssayScreen(
                                onSubmit = {
                                    viewModel.submitEssayForUnlock(it) {
                                        navController.navigate("dashboard") {
                                            popUpTo(0)
                                        }
                                    }
                                },
                                isSubmitting = isSubmitting,
                                feedback = feedback,
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionScreen(
    hasA11y: Boolean,
    hasAdmin: Boolean,
    onEnableA11y: () -> Unit,
    onEnableAdmin: () -> Unit
) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "ANTI-BYPASS PROTECTION",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = "Focus Guard requires extreme permissions. Once granted, it cannot be easily removed or bypassed.",
                fontSize = 16.sp,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(32.dp))
            
            if (!hasAdmin) {
                Button(
                    onClick = onEnableAdmin,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                ) {
                    Text("1. Enable Device Admin (Mandatory)")
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
            
            if (!hasA11y) {
                Button(
                    onClick = onEnableA11y,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                ) {
                    Text(if (hasAdmin) "2. Enable Accessibility Service" else "Enable Accessibility Service")
                }
            }
        }
    }
}
