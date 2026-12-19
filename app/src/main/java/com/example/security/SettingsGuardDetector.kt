package com.example.security

import android.view.accessibility.AccessibilityNodeInfo

/**
 * Precisely identifies restricted Settings, Accessibility, Device Admin, and
 * Focus Guard App-Info / Uninstall screens without blocking normal Settings
 * pages such as Wi-Fi, Display, Sound, or Battery.
 */
object SettingsGuardDetector {

    val SETTINGS_AND_INSTALLER_PACKAGES = setOf(
        "com.android.settings",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller",
        "com.oplus.safecenter",
        "com.coloros.settings",
        "com.coloros.safecenter",
        "com.oneplus.security",
        "com.miui.securitycenter",
        "com.samsung.android.settings",
        "com.vivo.permissionmanager",
        "com.huawei.systemmanager"
    )

    val INSTALLER_PACKAGES = setOf(
        "com.google.android.packageinstaller",
        "com.android.packageinstaller"
    )

    private val ACCESSIBILITY_CLASS_TOKENS = listOf(
        "accessibilitysettings",
        "installedservices",
        "installedaccessibility",
        "toggleaccessibilityservice",
        "accessibilityservice",
        "accessibilitymenu",
        "accessibilityshortcut",
        "accessibilitydetails",
        "accessibilitybutton",
        "downloadedservices",
        "downloadedapps"
    )

    private val DEVICE_ADMIN_CLASS_TOKENS = listOf(
        "deviceadminadd",
        "deviceadminsettings",
        "deviceadministrators",
        "deviceadmin"
    )

    private val APP_INFO_CLASS_TOKENS = listOf(
        "installedappdetails",
        "appinfodashboard",
        "appdetails",
        "manageapplicationsactivity",
        "applicationssettings"
    )

    private val ACCESSIBILITY_TITLE_TEXTS = setOf(
        "accessibility",
        "accessibility settings",
        "downloaded apps",
        "downloaded services",
        "installed apps",
        "installed services",
        "more downloaded services",
        "installed accessibility services"
    )

    private val SAFE_HOME_CLASS_TOKENS = listOf(
        "settingshomepage",
        "homepageactivity",
        "topsettings"
    )

    private val SAFE_MAIN_CATEGORY_TITLES = listOf(
        "network & internet",
        "connected devices",
        "wi-fi",
        "display",
        "sound & vibration",
        "sound",
        "battery",
        "storage",
        "notifications",
        "about phone",
        "about device"
    )

    private val APP_MANAGEMENT_ACTIONS = listOf(
        "uninstall",
        "force stop",
        "clear storage",
        "clear data",
        "disable",
        "deactivate",
        "remove app",
        "app info"
    )

    private val FOCUS_GUARD_NAMES = listOf(
        "focus guard",
        "focusguard"
    )

    private const val MAX_TRAVERSAL_NODES = 120

    enum class RestrictionReason(val displayLabel: String) {
        ACCESSIBILITY("Accessibility Settings"),
        APP_INFO_OR_UNINSTALL("Focus Guard App Info / Uninstall"),
        DEVICE_ADMIN("Device Admin Settings")
    }

    fun isSettingsOrInstallerPackage(packageName: String): Boolean {
        return packageName in SETTINGS_AND_INSTALLER_PACKAGES
    }

    /**
     * Evaluates whether the active Settings/Installer screen is restricted.
     * Returns null for all normal Settings pages (Wi-Fi, Display, Sound, Battery, homepage, etc.).
     */
    fun detectRestriction(
        packageName: String,
        windowClassName: String,
        appPackageName: String,
        rootNode: AccessibilityNodeInfo?
    ): RestrictionReason? {
        if (!isSettingsOrInstallerPackage(packageName)) return null

        val clsLower = windowClassName.lowercase()

        // 1. Explicit Activity/Fragment class name matches
        if (ACCESSIBILITY_CLASS_TOKENS.any { clsLower.contains(it) }) {
            return RestrictionReason.ACCESSIBILITY
        }
        if (DEVICE_ADMIN_CLASS_TOKENS.any { clsLower.contains(it) }) {
            return RestrictionReason.DEVICE_ADMIN
        }

        if (rootNode == null) return null

        // Collect a bounded summary of visible screen content
        val snapshot = collectSnapshot(rootNode, appPackageName.lowercase())

        // Never falsely trigger on the top-level Settings homepage
        if (SAFE_HOME_CLASS_TOKENS.any { clsLower.contains(it) } || snapshot.looksLikeSettingsHomepage) {
            return null
        }

        // 2. Package installer uninstall dialog targeting Focus Guard
        val mentionsFocusGuard = snapshot.mentionsFocusGuard
        if (packageName in INSTALLER_PACKAGES) {
            if (mentionsFocusGuard) {
                return RestrictionReason.APP_INFO_OR_UNINSTALL
            }
            return null
        }

        // 3. Screen header / toolbar title explicitly inside Accessibility settings
        if (snapshot.headerTitles.any { it in ACCESSIBILITY_TITLE_TEXTS }) {
            return RestrictionReason.ACCESSIBILITY
        }

        // 4. Focus Guard's own Accessibility service toggle or turn-off confirmation dialog
        if (mentionsFocusGuard && snapshot.hasAccessibilityToggleIndicators) {
            return RestrictionReason.ACCESSIBILITY
        }

        // 5. Device Admin screen mentioning Focus Guard or explicitly titled Device Admin
        if (snapshot.headerTitles.any { it.contains("device admin") }) {
            return RestrictionReason.DEVICE_ADMIN
        }
        if (mentionsFocusGuard && snapshot.hasDeviceAdminIndicators) {
            return RestrictionReason.DEVICE_ADMIN
        }

        // 6. Focus Guard's own App Info / Uninstall page (in Settings or OEM security center)
        val isAppInfoScreen = APP_INFO_CLASS_TOKENS.any { clsLower.contains(it) } ||
            snapshot.headerTitles.any { it == "app info" || it == "focus guard" || it == "application info" } ||
            snapshot.appManagementActionCount >= 2 ||
            snapshot.hasDestructiveDialog

        if (mentionsFocusGuard && isAppInfoScreen && !snapshot.looksLikeGenericAppList) {
            return RestrictionReason.APP_INFO_OR_UNINSTALL
        }

        // Never block unrelated normal Settings pages (Wi-Fi, Display, Sound, Battery, etc.)
        return null
    }

    private fun collectSnapshot(root: AccessibilityNodeInfo, appPkgLower: String): ScreenSnapshot {
        val headerTitles = mutableListOf<String>()
        var mentionsFocusGuardText = false
        var mentionsAppPkg = false
        var hasSwitchWidget = false
        var hasUseServiceOrShortcut = false
        var hasDeviceAdminText = false
        var hasDestructiveDialog = false
        var appManagementActionCount = 0
        var safeCategoryCount = 0
        var appListItemCount = 0
        var visited = 0

        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)

        while (stack.isNotEmpty() && visited < MAX_TRAVERSAL_NODES) {
            val (node, depth) = stack.removeLast()
            visited++

            val viewId = node.viewIdResourceName?.lowercase() ?: ""
            val cls = node.className?.toString()?.lowercase() ?: ""
            val text = node.text?.toString()?.lowercase()?.trim() ?: ""
            val desc = node.contentDescription?.toString()?.lowercase()?.trim() ?: ""

            if (cls.contains("switch") || cls.contains("togglebutton") ||
                viewId.contains("switch_widget") || viewId.contains("switch_bar")
            ) {
                hasSwitchWidget = true
            }

            // Detect toolbar/action bar title or top header labels only (avoid list rows on homepage!)
            val isTitleNode = viewId.contains("action_bar_title") ||
                viewId.contains("collapsing_toolbar") ||
                viewId.contains("entity_header_title") ||
                viewId.contains("toolbar_title") ||
                viewId.contains("alerttitle") ||
                (viewId.endsWith(":id/title") && depth <= 3)

            if (isTitleNode && text.isNotEmpty()) {
                headerTitles.add(text)
            }
            if (isTitleNode && desc.isNotEmpty()) {
                headerTitles.add(desc)
            }

            // Also inspect direct top-level toolbar/header children for Android 14+ CollapsingToolbarLayout
            if (cls.contains("toolbar") || viewId.contains("collapsing_toolbar") || viewId.contains("action_bar")) {
                if (desc.isNotEmpty()) headerTitles.add(desc)
            }

            val combined = "$text $desc"
            if (FOCUS_GUARD_NAMES.any { combined.contains(it) }) {
                mentionsFocusGuardText = true
            }
            if ((appPkgLower.isNotEmpty() && combined.contains(appPkgLower)) ||
                combined.contains("contentblocker")
            ) {
                mentionsAppPkg = true
            }

            if (combined.contains("use focus guard") ||
                combined.contains("use service") ||
                combined.contains("allow focus guard") ||
                combined.contains("focus guard shortcut") ||
                combined.contains("stop focus guard") ||
                combined.contains("accessibility service")
            ) {
                hasUseServiceOrShortcut = true
            }

            if (combined.contains("device admin") ||
                combined.contains("deactivate this device admin") ||
                combined.contains("deactivate & uninstall")
            ) {
                hasDeviceAdminText = true
            }

            if (combined.contains("do you want to uninstall") ||
                combined.contains("force stop?") ||
                combined.contains("if you force stop") ||
                combined.contains("turn off focus guard")
            ) {
                hasDestructiveDialog = true
            }

            if (APP_MANAGEMENT_ACTIONS.any { text == it || text.startsWith(it) || desc == it }) {
                appManagementActionCount++
            }

            if (SAFE_MAIN_CATEGORY_TITLES.any { text == it || desc == it }) {
                safeCategoryCount++
            }

            if (viewId.contains("app_name") || viewId.contains("summary") || viewId.contains("list_item")) {
                appListItemCount++
            }

            val childCount = node.childCount
            for (i in childCount - 1 downTo 0) {
                val child = node.getChild(i) ?: continue
                stack.addLast(child to depth + 1)
            }
        }

        val isGenericAppList = appListItemCount >= 6 && appManagementActionCount == 0 && !hasDestructiveDialog

        return ScreenSnapshot(
            headerTitles = headerTitles,
            mentionsFocusGuard = mentionsFocusGuardText || mentionsAppPkg,
            hasAccessibilityToggleIndicators = hasUseServiceOrShortcut ||
                (hasSwitchWidget && headerTitles.any { it.contains("focus guard") }),
            hasDeviceAdminIndicators = hasDeviceAdminText,
            hasDestructiveDialog = hasDestructiveDialog,
            appManagementActionCount = appManagementActionCount,
            looksLikeSettingsHomepage = safeCategoryCount >= 3,
            looksLikeGenericAppList = isGenericAppList
        )
    }

    private data class ScreenSnapshot(
        val headerTitles: List<String>,
        val mentionsFocusGuard: Boolean,
        val hasAccessibilityToggleIndicators: Boolean,
        val hasDeviceAdminIndicators: Boolean,
        val hasDestructiveDialog: Boolean,
        val appManagementActionCount: Int,
        val looksLikeSettingsHomepage: Boolean,
        val looksLikeGenericAppList: Boolean
    )
}
