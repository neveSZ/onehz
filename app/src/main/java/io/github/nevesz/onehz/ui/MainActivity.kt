package io.github.nevesz.onehz.ui

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import io.github.nevesz.onehz.BuildConfig
import io.github.nevesz.onehz.R
import io.github.nevesz.onehz.core.LanguageManager
import io.github.nevesz.onehz.core.MasterPause
import io.github.nevesz.onehz.core.OneHzPreferences
import io.github.nevesz.onehz.core.ReleaseNotes
import io.github.nevesz.onehz.core.ThemeMode
import io.github.nevesz.onehz.core.backup.BackupManager
import io.github.nevesz.onehz.core.backup.ImportResult
import io.github.nevesz.onehz.core.profile.ProfileDefaults
import io.github.nevesz.onehz.core.profile.ProfileKind
import io.github.nevesz.onehz.core.profile.ProfileStore
import io.github.nevesz.onehz.core.update.UpdateCenter
import io.github.nevesz.onehz.engine.DozeController
import io.github.nevesz.onehz.engine.OneHzEngine
import io.github.nevesz.onehz.engine.OneHzKeepAliveService
import io.github.nevesz.onehz.ui.about.AboutScreen
import io.github.nevesz.onehz.ui.apps.AppsScreen
import io.github.nevesz.onehz.ui.components.ConfirmDialog
import io.github.nevesz.onehz.ui.components.rememberDisplayRates
import io.github.nevesz.onehz.ui.diagnostics.DiagnosticsScreen
import io.github.nevesz.onehz.ui.home.AodScreen
import io.github.nevesz.onehz.ui.home.HomeScreen
import io.github.nevesz.onehz.ui.home.SleepScreen
import io.github.nevesz.onehz.ui.icons.AppIcons
import io.github.nevesz.onehz.ui.profile.ProfileEditorScreen
import io.github.nevesz.onehz.ui.profile.ProfilesScreen
import io.github.nevesz.onehz.ui.settings.BackupScreen
import io.github.nevesz.onehz.ui.settings.ActivationRulesScreen
import io.github.nevesz.onehz.ui.settings.SettingsScreen
import io.github.nevesz.onehz.ui.settings.SystemChangesScreen
import io.github.nevesz.onehz.ui.settings.UsageScreen
import io.github.nevesz.onehz.ui.setup.SetupScreen
import io.github.nevesz.onehz.ui.whatsnew.WhatsNewDialog
import io.github.nevesz.onehz.ui.theme.OneHZTheme
import io.github.nevesz.onehz.ui.theme.OneHzAmoledBlack
import io.github.nevesz.onehz.ui.theme.OneHzBg
import io.github.nevesz.onehz.ui.theme.OneHzDarkBg
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {
    private var diagnosticsRequest by mutableIntStateOf(0)

    override fun onStart() {
        super.onStart()
        UpdateCenter.maybeCheckOnOpen(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcut(intent)
        // Consume the action so a later recreation (theme, language, rotation) does not replay it.
        intent.action = null
    }

    private fun handleShortcut(intent: Intent?) {
        when (intent?.action) {
            ACTION_PAUSE -> {
                val until = System.currentTimeMillis() + MasterPause.ONE_HOUR_MS
                OneHzPreferences.setMasterPausedUntil(this, until)
                OneHzEngine.pauseFor(MasterPause.ONE_HOUR_MS)
                Toast.makeText(this, R.string.shortcut_pause_done, Toast.LENGTH_SHORT).show()
            }

            ACTION_ECONOMY -> {
                val economy = ProfileStore.state(this).economyProfile()
                if (economy != null) {
                    ProfileStore.select(this, economy.id)
                    OneHzEngine.reapply()
                    Toast.makeText(this, R.string.shortcut_economy_done, Toast.LENGTH_SHORT).show()
                }
            }

            ACTION_DIAGNOSTICS -> diagnosticsRequest++
        }
    }

    override fun onResume() {
        super.onResume()
        OneHzEngine.onActivityResume()
        OneHzKeepAliveService.refreshIfRunning(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val initialMode = OneHzPreferences.themeMode(this)
        applyNightMode(initialMode)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applyWindowColors(initialMode)
        val launchAction = intent?.action
        val openDiagnostics = launchAction == ACTION_DIAGNOSTICS
        val fromShortcut = launchAction == ACTION_PAUSE ||
            launchAction == ACTION_ECONOMY ||
            launchAction == ACTION_DIAGNOSTICS
        if (!openDiagnostics) handleShortcut(intent)
        // Consume the action so a later recreation does not replay the shortcut.
        intent?.setAction(null)
        // A fresh install's onboarding is Setup; record the version so the notes do not show
        // once setup completes.
        if (!OneHzPreferences.setupCompleted(this)) {
            OneHzPreferences.setReleaseNotesSeenVersion(this, BuildConfig.VERSION_CODE)
        }

        setContent {
            var themeMode by remember { mutableStateOf(initialMode) }
            OneHZTheme(mode = themeMode) {
                ApplySystemBars(themeMode)
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    OneHzShell(
                        themeMode = themeMode,
                        openDiagnostics = openDiagnostics,
                        fromShortcut = fromShortcut,
                        diagnosticsRequest = diagnosticsRequest,
                        onThemeModeChange = { mode ->
                            OneHzPreferences.setThemeMode(this, mode)
                            applyNightMode(mode)
                            themeMode = mode
                            applyWindowColors(mode)
                        }
                    )
                }
            }
        }
    }

    private fun applyNightMode(mode: ThemeMode) {
        val target = when (mode) {
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK, ThemeMode.AMOLED -> AppCompatDelegate.MODE_NIGHT_YES
        }
        if (AppCompatDelegate.getDefaultNightMode() != target) {
            AppCompatDelegate.setDefaultNightMode(target)
        }
    }

    private fun systemDark(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun applyWindowColors(mode: ThemeMode) {
        applyWindowAppearance(window, mode, systemDark())
    }

    companion object {
        const val ACTION_PAUSE = "io.github.nevesz.onehz.action.PAUSE"
        const val ACTION_ECONOMY = "io.github.nevesz.onehz.action.ECONOMY"
        const val ACTION_DIAGNOSTICS = "io.github.nevesz.onehz.action.DIAGNOSTICS"
    }
}

private fun applyWindowAppearance(window: android.view.Window, mode: ThemeMode, systemDark: Boolean) {
    val dark = mode.isDark(systemDark)
    val color = when {
        mode == ThemeMode.AMOLED -> OneHzAmoledBlack
        dark -> OneHzDarkBg
        else -> OneHzBg
    }
    window.setBackgroundDrawable(color.toArgb().toDrawable())
    WindowCompat.getInsetsController(window, window.decorView).apply {
        isAppearanceLightStatusBars = !dark
        isAppearanceLightNavigationBars = !dark
    }
}

@Composable
private fun ApplySystemBars(mode: ThemeMode) {
    val view = LocalView.current
    val systemDark = isSystemInDarkTheme()
    SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        applyWindowAppearance(window, mode, systemDark)
    }
}

private fun editorProfileId(key: String?): String? =
    key?.takeIf { it.startsWith("profile:") }?.removePrefix("profile:")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OneHzShell(
    themeMode: ThemeMode,
    openDiagnostics: Boolean,
    fromShortcut: Boolean,
    diagnosticsRequest: Int,
    onThemeModeChange: (ThemeMode) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(if (openDiagnostics) 3 else 0) }
    var showLanguage by rememberSaveable { mutableStateOf(false) }
    var setupDone by remember { mutableStateOf(OneHzPreferences.setupCompleted(context)) }
    var showSetup by rememberSaveable { mutableStateOf(!setupDone) }
    var editorKey by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsPage by rememberSaveable {
        mutableStateOf<String?>(if (openDiagnostics) "diagnostics" else null)
    }
    var showProfiles by rememberSaveable { mutableStateOf(false) }
    var returnToProfiles by rememberSaveable { mutableStateOf(false) }
    var homePage by rememberSaveable { mutableStateOf<String?>(null) }
    var whatsNewNotes by rememberSaveable { mutableStateOf<String?>(null) }
    var dataVersion by remember { mutableIntStateOf(0) }
    var pendingImport by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(diagnosticsRequest) {
        if (diagnosticsRequest <= 0) return@LaunchedEffect
        showLanguage = false
        editorKey = null
        returnToProfiles = false
        showProfiles = false
        homePage = null
        if (setupDone) showSetup = false
        tab = 3
        settingsPage = "diagnostics"
    }
    var importResult by remember { mutableStateOf<ImportResult?>(null) }
    val rates = rememberDisplayRates(context).ifEmpty { ProfileDefaults.FALLBACK_RATES }
    val exportSuccessMessage = stringResource(R.string.backup_export_success)
    val exportFailedMessage = stringResource(R.string.backup_export_failed)

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    BackupManager.export(context, uri, rates)
                }
                Toast.makeText(
                    context,
                    if (ok) exportSuccessMessage else exportFailedMessage,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) pendingImport = uri
    }

    pendingImport?.let { uri ->
        ConfirmDialog(
            title = stringResource(R.string.backup_import_confirm_title),
            body = stringResource(R.string.backup_import_confirm_body) + " " +
                stringResource(R.string.backup_import_master_note),
            confirmLabel = stringResource(R.string.backup_import),
            onConfirm = {
                pendingImport = null
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        BackupManager.import(context, uri, rates)
                    }
                    importResult = result
                    dataVersion++
                    if (OneHzPreferences.isEnabled(context)) {
                        OneHzKeepAliveService.start(context)
                        OneHzEngine.start(context)
                        OneHzEngine.reapply()
                    } else {
                        OneHzEngine.stop()
                        OneHzKeepAliveService.stop(context)
                    }
                    DozeController.onPrefsChanged()
                }
            },
            onDismiss = { pendingImport = null }
        )
    }

    importResult?.let { result ->
        AlertDialog(
            onDismissRequest = { importResult = null },
            title = {
                Text(
                    stringResource(
                        if (result.success) R.string.backup_import_success_title
                        else R.string.backup_import_error_title
                    )
                )
            },
            text = { Text(importResultMessage(context, result)) },
            confirmButton = {
                TextButton(onClick = { importResult = null }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }

    BackHandler(enabled = showSetup && setupDone) { showSetup = false }

    if (showSetup) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { BrandTitle() },
                    navigationIcon = {
                        if (setupDone) {
                            IconButton(onClick = { showSetup = false }) {
                                Icon(AppIcons.close(), contentDescription = stringResource(R.string.close))
                            }
                        }
                    }
                )
            }
        ) { padding ->
            Surface(modifier = Modifier.padding(padding)) {
                SetupScreen(
                    context = context,
                    onDone = {
                        setupDone = true
                        showSetup = false
                        dataVersion++
                    }
                )
            }
        }
        return
    }

    val editingId = editorProfileId(editorKey)
    if (editingId != null) {
        val profile = ProfileStore.profile(context, editingId)
        if (profile == null) {
            LaunchedEffect(editingId) { editorKey = null }
            return
        }
        val defaultProfile = if (profile.isBuiltIn) {
            ProfileDefaults.forKind(profile.kind, rates)
        } else {
            null
        }
        ProfileEditorScreen(
            initial = profile,
            defaultProfile = defaultProfile,
            rates = rates,
            usageCount = ProfileStore.appsUsing(context, profile.id).size,
            onSave = { updated ->
                ProfileStore.updateProfile(context, updated)
                OneHzEngine.reapply()
                dataVersion++
                editorKey = null
                if (returnToProfiles) {
                    showProfiles = true
                    returnToProfiles = false
                }
            },
            onBack = {
                editorKey = null
                if (returnToProfiles) {
                    showProfiles = true
                    returnToProfiles = false
                }
            },
            onDelete = if (profile.kind == ProfileKind.CUSTOM) {
                {
                    ProfileStore.deleteProfile(context, profile.id)
                    OneHzEngine.reapply()
                    dataVersion++
                    editorKey = null
                    if (returnToProfiles) {
                        showProfiles = true
                        returnToProfiles = false
                    }
                }
            } else {
                null
            }
        )
        return
    }

    if (showProfiles) {
        ProfilesScreen(
            context = context,
            rates = rates,
            dataVersion = dataVersion,
            onBack = { showProfiles = false },
            onEdit = { profileId ->
                showProfiles = false
                returnToProfiles = true
                editorKey = "profile:$profileId"
            },
            onChanged = { dataVersion++ }
        )
        return
    }

    when (homePage) {
        "aod" -> {
            AodScreen(
                context = context,
                oneHzEnabled = OneHzPreferences.isEnabled(context),
                dataVersion = dataVersion,
                onBack = { homePage = null }
            )
            return
        }
        "sleep" -> {
            SleepScreen(
                context = context,
                masterEnabled = OneHzPreferences.isEnabled(context),
                dataVersion = dataVersion,
                onBack = { homePage = null },
                onOpenUsage = {
                    homePage = null
                    tab = 2
                    settingsPage = null
                },
                onOpenDiagnostics = {
                    homePage = null
                    tab = 3
                    settingsPage = "diagnostics"
                }
            )
            return
        }
    }

    val page = settingsPage
    if (page != null) {
        BackHandler { settingsPage = null }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            when (page) {
                                "about" -> stringResource(R.string.about_title)
                                "backup" -> stringResource(R.string.settings_backup)
                                "system" -> stringResource(R.string.system_changes_title)
                                "usage" -> stringResource(R.string.usage_title)
                                "rules" -> stringResource(R.string.rules_title)
                                else -> stringResource(R.string.settings_diagnostics)
                            }
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { settingsPage = null }) {
                            Icon(
                                AppIcons.arrowBack(),
                                contentDescription = stringResource(R.string.back)
                            )
                        }
                    }
                )
            }
        ) { padding ->
            Surface(modifier = Modifier.padding(padding)) {
                when (page) {
                    "about" -> AboutScreen()
                    "diagnostics" -> DiagnosticsScreen(
                        onOpenSleep = { homePage = "sleep" }
                    )
                    "system" -> SystemChangesScreen(
                        context = context,
                        dataVersion = dataVersion
                    )
                    "rules" -> ActivationRulesScreen(
                        context = context,
                        dataVersion = dataVersion
                    )
                    "backup" -> BackupScreen(
                        onExport = { exportLauncher.launch(backupFileName()) },
                        onImport = {
                            importLauncher.launch(
                                arrayOf("application/json", "text/plain", "application/octet-stream")
                            )
                        }
                    )
                }
            }
        }
        return
    }

    BackHandler(enabled = tab != 0) { tab = 0 }

    LaunchedEffect(Unit) {
        if (fromShortcut) return@LaunchedEffect
        val currentVersion = BuildConfig.VERSION_CODE
        val seenVersion = OneHzPreferences.releaseNotesSeenVersion(context)
        val decision = ReleaseNotes.initialDecision(
            seenVersion = seenVersion,
            currentVersion = currentVersion,
            setupCompleted = OneHzPreferences.setupCompleted(context)
        )
        when (decision) {
            ReleaseNotes.Decision.SHOW -> {
                val notes = ReleaseNotes.load(context)
                OneHzPreferences.setReleaseNotesSeenVersion(context, currentVersion)
                whatsNewNotes = notes
            }
            ReleaseNotes.Decision.MARK_SEEN ->
                OneHzPreferences.setReleaseNotesSeenVersion(context, currentVersion)
            ReleaseNotes.Decision.NONE -> Unit
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    when (tab) {
                        0 -> BrandTitle()
                        1 -> Text(stringResource(R.string.tab_apps))
                        2 -> Text(stringResource(R.string.usage_title))
                        else -> Text(stringResource(R.string.tab_settings))
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(AppIcons.home(), contentDescription = null) },
                    label = { NavBarLabel(stringResource(R.string.tab_home)) }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(AppIcons.list(), contentDescription = null) },
                    label = { NavBarLabel(stringResource(R.string.tab_apps)) }
                )
                NavigationBarItem(
                    selected = tab == 2,
                    onClick = { tab = 2 },
                    icon = { Icon(AppIcons.schedule(), contentDescription = null) },
                    label = { NavBarLabel(stringResource(R.string.usage_title)) }
                )
                NavigationBarItem(
                    selected = tab == 3,
                    onClick = { tab = 3 },
                    icon = { Icon(AppIcons.settings(), contentDescription = null) },
                    label = { NavBarLabel(stringResource(R.string.tab_settings)) }
                )
            }
        }
    ) { padding ->
        Surface(modifier = Modifier.padding(padding)) {
            when (tab) {
                0 -> HomeScreen(
                    context = context,
                    rates = rates,
                    dataVersion = dataVersion,
                    onEditProfile = { profileId ->
                        returnToProfiles = false
                        editorKey = "profile:$profileId"
                    },
                    onManageProfiles = { showProfiles = true },
                    onOpenAod = { homePage = "aod" },
                    onOpenSleep = { homePage = "sleep" },
                    onOpenRules = {
                        tab = 3
                        settingsPage = "rules"
                    }
                )
                1 -> AppsScreen(
                    context = context,
                    rates = rates,
                    dataVersion = dataVersion,
                    onEditProfile = { profileId ->
                        returnToProfiles = false
                        editorKey = "profile:$profileId"
                    }
                )
                2 -> UsageScreen(
                    context = context,
                    dataVersion = dataVersion,
                    onActivate = {
                        OneHzPreferences.setEnabled(context, true)
                        OneHzKeepAliveService.start(context)
                        OneHzEngine.start(context)
                        OneHzEngine.reapply()
                        dataVersion++
                    }
                )
                else -> SettingsScreen(
                    themeMode = themeMode,
                    onThemeModeChange = onThemeModeChange,
                    onOpenLanguage = { showLanguage = true },
                    onOpenSetup = { showSetup = true },
                    onOpenAbout = { settingsPage = "about" },
                    onOpenDiagnostics = { settingsPage = "diagnostics" },
                    onOpenSystemChanges = { settingsPage = "system" },
                    onOpenRules = { settingsPage = "rules" },
                    onOpenBackup = { settingsPage = "backup" }
                )
            }
        }
    }

    val notes = whatsNewNotes
    if (notes != null) {
        WhatsNewDialog(
            versionName = BuildConfig.VERSION_NAME,
            notes = notes,
            onDismiss = { whatsNewNotes = null }
        )
    }

    if (showLanguage) {
        LanguageDialog(onDismiss = { showLanguage = false })
    }
}

private fun importResultMessage(context: android.content.Context, result: ImportResult): String {
    if (!result.success) {
        return when (result.error) {
            "invalid-backup" -> context.getString(R.string.backup_error_invalid)
            else -> context.getString(R.string.backup_error_unreadable)
        }
    }
    return buildList {
        add(
            context.getString(
                R.string.backup_import_success,
                result.profiles,
                result.assignments
            )
        )
        if (result.adapted > 0) {
            add(context.getString(R.string.backup_import_adapted, result.adapted))
        }
        if (result.missingAssignments > 0) {
            add(context.getString(R.string.backup_import_missing, result.missingAssignments))
        }
        if (result.sleepIncluded) {
            add(context.getString(R.string.backup_import_sleep))
        } else {
            add(context.getString(R.string.backup_import_sleep_not_included))
        }
    }.joinToString(" ")
}

private fun backupFileName(): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
    return "onehz-backup-$stamp.json"
}

/**
 * Bottom-bar label that stays on one line. At large font scales (200%) "Settings" used to
 * wrap into "Setting" + "s" and overlap the content next to it.
 */
@Composable
private fun NavBarLabel(text: String) {
    Text(
        text = text,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun BrandTitle() {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Icon(
            painter = painterResource(R.drawable.ic_onehz_mark),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(30.dp)
        )
        Text(
            text = stringResource(R.string.app_name),
            modifier = Modifier.padding(start = 8.dp),
            style = MaterialTheme.typography.titleLarge
        )
    }
}

@Composable
private fun LanguageDialog(onDismiss: () -> Unit) {
    var selected by remember { mutableStateOf(LanguageManager.current()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.language)) },
        text = {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                listOf(
                    LanguageManager.SYSTEM to stringResource(R.string.language_system),
                    LanguageManager.PT to stringResource(R.string.language_pt),
                    LanguageManager.EN to stringResource(R.string.language_en),
                    LanguageManager.ES to stringResource(R.string.language_es),
                    LanguageManager.DE to stringResource(R.string.language_de),
                    LanguageManager.RU to stringResource(R.string.language_ru),
                    LanguageManager.ZH to stringResource(R.string.language_zh),
                    LanguageManager.ID to stringResource(R.string.language_id)
                ).forEach { (tag, label) ->
                    TextButton(
                        onClick = {
                            selected = tag
                            LanguageManager.set(tag)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    ) {
                        Text(text = label, modifier = Modifier.weight(1f))
                        if (selected == tag) {
                            Icon(
                                AppIcons.check(),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        }
    )
}
