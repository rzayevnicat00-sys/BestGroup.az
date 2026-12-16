package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextOverflow
import com.example.model.User
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.localization.Language
import com.example.localization.StringKey
import com.example.localization.localizedString
import com.example.model.UserRole
import com.example.services.club.GoogleWalletPassService
import com.example.ui.theme.*
import com.example.viewmodel.AppDestination
import com.example.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val user by viewModel.currentUser.collectAsState()
    val currentTheme by viewModel.themeMode.collectAsState()
    val currentLang by viewModel.currentLanguage.collectAsState()

    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var isUploadingPhoto by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            isUploadingPhoto = true
            coroutineScope.launch {
                try {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null && bytes.isNotEmpty()) {
                        val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                        viewModel.uploadProfilePhoto(bytes, mime) { success, urlOrErr ->
                            isUploadingPhoto = false
                            coroutineScope.launch {
                                if (success) {
                                    snackbarHostState.showSnackbar("Profil şəkli uğurla yeniləndi.")
                                } else {
                                    snackbarHostState.showSnackbar(urlOrErr ?: "Şəkil yüklənərkən xəta baş verdi.")
                                }
                            }
                        }
                    } else {
                        isUploadingPhoto = false
                        snackbarHostState.showSnackbar("Şəkil oxunmadı.")
                    }
                } catch (e: Exception) {
                    isUploadingPhoto = false
                    snackbarHostState.showSnackbar(e.localizedMessage ?: "Şəkil oxunarkən xəta.")
                }
            }
        }
    }

    var showEditProfileDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showTermsDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showRegisteredUsersDialog by remember { mutableStateOf(false) }
    var showAppUpdateInfoDialog by remember { mutableStateOf(false) }

    val allRegisteredUsers by viewModel.allRegisteredUsers.collectAsState()

    val isAuthorizedStaff = user?.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR) ||
                          com.example.services.firebase.FirebaseAuthService.isSuperAdminEmail(user?.email)
    val isCustomerPreviewMode by viewModel.isCustomerPreviewMode.collectAsState()

    LaunchedEffect(Unit, isAuthorizedStaff) {
        if (isAuthorizedStaff) {
            viewModel.ensureAdminDataObserved()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        com.example.ui.components.BestGroupLogoBadge(size = 32)
                        Text(
                            text = localizedString(StringKey.PROFILE_TITLE),
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // User Header Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(84.dp)
                                .clip(CircleShape)
                                .background(BirbankRedLight)
                                .border(2.dp, BirbankRed, CircleShape)
                                .clickable(enabled = !isUploadingPhoto) {
                                    photoPicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isUploadingPhoto) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    color = BirbankRed,
                                    strokeWidth = 2.5.dp
                                )
                            } else {
                                com.example.ui.components.SafeMediaImage(
                                    model = user?.avatarUrl,
                                    contentDescription = "Profil şəkli",
                                    fallbackInitial = user?.fullName,
                                    isAvatar = true,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        TextButton(
                            onClick = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = !isUploadingPhoto,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoCamera,
                                contentDescription = null,
                                tint = BirbankRed,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (user?.avatarUrl.isNullOrBlank()) "Şəkil əlavə et" else "Şəkli dəyiş",
                                color = BirbankRed,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = user?.fullName ?: "İstifadəçi",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = BirbankTextPrimary
                        )

                        Text(
                            text = user?.email ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = BirbankTextSecondary
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        // Role and University Badge
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = BirbankRedLight
                        ) {
                            val roleText = user?.role?.title ?: "Müştəri"
                            val uniText = user?.university?.takeIf { it.isNotBlank() } ?: "BestGroup.az"
                            val displayUni = if (uniText.length > 28) "${uniText.take(28)}..." else uniText
                            Text(
                                text = "$roleText • $displayUni",
                                style = MaterialTheme.typography.labelSmall,
                                color = BirbankRed,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        OutlinedButton(
                            onClick = { showEditProfileDialog = true },
                            border = androidx.compose.foundation.BorderStroke(1.dp, BirbankBorder),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp)
                                .testTag("edit_profile_header_btn")
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, tint = BirbankRed, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Profili Redaktə Et", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = BirbankTextPrimary)
                        }
                    }
                }
            }

            // Navigation into Admin Dashboard for authorized staff only
            if (isAuthorizedStaff) {
                // Registered Users Card for Admin Profile
                item {
                    val totalUsersCount = allRegisteredUsers.size
                    val customerCount = remember(allRegisteredUsers) { allRegisteredUsers.count { it.role == UserRole.CUSTOMER } }
                    val staffCount = totalUsersCount - customerCount
                    val onlineCount = remember(allRegisteredUsers) { allRegisteredUsers.count { it.isCurrentlyOnline } }

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { showRegisteredUsersDialog = true }
                            .border(1.dp, BirbankBorder, RoundedCornerShape(16.dp)),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(BirbankRedLight),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.PeopleAlt, contentDescription = null, tint = BirbankRed, modifier = Modifier.size(22.dp))
                                    }
                                    Column {
                                        Text(
                                            text = "Qeydiyyatdan Keçmiş İstifadəçilər",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = BirbankTextPrimary
                                        )
                                        Text(
                                            text = "Cəmi: $totalUsersCount qeydiyyatlı hesab",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = BirbankTextSecondary
                                        )
                                    }
                                }

                                Surface(
                                    color = BirbankRedLight,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = "$totalUsersCount",
                                        fontWeight = FontWeight.Bold,
                                        color = BirbankRed,
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            // Breakdown Pills
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = Color(0xFFF0FDF4),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text("🎓 Müştəri", fontSize = 11.sp, color = Color(0xFF15803D), fontWeight = FontWeight.Medium)
                                        Text("$customerCount", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF15803D))
                                    }
                                }

                                Surface(
                                    color = Color(0xFFF3E8FF),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text("👑 İdarəçi", fontSize = 11.sp, color = Color(0xFF7E22CE), fontWeight = FontWeight.Medium)
                                        Text("$staffCount", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF7E22CE))
                                    }
                                }

                                Surface(
                                    color = Color(0xFFEFF6FF),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text("🟢 Onlayn", fontSize = 11.sp, color = Color(0xFF1D4ED8), fontWeight = FontWeight.Medium)
                                        Text("$onlineCount", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1D4ED8))
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(12.dp))

                            Button(
                                onClick = { showRegisteredUsersDialog = true },
                                colors = ButtonDefaults.buttonColors(containerColor = BirbankRed, contentColor = Color.White),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.FormatListBulleted, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Bütün İstifadəçilərə Bax və Əlaqə Saxla", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }

                if (!isCustomerPreviewMode) {
                    item {
                        Button(
                            onClick = { viewModel.navigateTo(AppDestination.ADMIN_DASHBOARD) },
                            colors = ButtonDefaults.buttonColors(containerColor = BirbankRed, contentColor = Color.White),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("open_admin_dashboard_btn")
                        ) {
                            Icon(Icons.Default.Dashboard, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(localizedString(StringKey.ADMIN_TITLE), fontWeight = FontWeight.Bold)
                        }
                    }
                }

                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = Color.White),
                        border = androidx.compose.foundation.BorderStroke(1.dp, BirbankBorder)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = BirbankRed)
                                Text(
                                    text = "Görünüş Rejimi (Admin / Müştəri)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = BirbankTextPrimary
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Admin paneli ilə müştəri interfeysi arasında keçid edərək hər iki görünüşü canlı sınaqdan keçirə bilərsiniz (rolunuz dəyişmir).",
                                style = MaterialTheme.typography.bodySmall,
                                color = BirbankTextSecondary
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { viewModel.setCustomerPreviewMode(false) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (!isCustomerPreviewMode) BirbankRed else BirbankSearchBg,
                                        contentColor = if (!isCustomerPreviewMode) Color.White else BirbankTextPrimary
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("👑 Admin Rejimi", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                Button(
                                    onClick = { viewModel.setCustomerPreviewMode(true) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isCustomerPreviewMode) BirbankRed else BirbankSearchBg,
                                        contentColor = if (isCustomerPreviewMode) Color.White else BirbankTextPrimary
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("🎓 Müştəri Rejimi", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }

            // Menu Items List
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column {
                        ProfileMenuItem(
                            icon = Icons.Default.PersonOutline,
                            title = "Profili Redaktə Et",
                            subtitle = "Ad, telefon, universitet və fakültə",
                            onClick = { showEditProfileDialog = true },
                            tag = "profile_menu_edit"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.Translate,
                            title = localizedString(StringKey.PROFILE_LANGUAGE),
                            subtitle = "${currentLang.flag} ${currentLang.nativeName}",
                            onClick = { showLanguageDialog = true },
                            tag = "profile_menu_language"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.DarkMode,
                            title = localizedString(StringKey.PROFILE_THEME),
                            subtitle = when (currentTheme) {
                                ThemeMode.SYSTEM -> localizedString(StringKey.THEME_SYSTEM)
                                ThemeMode.LIGHT -> localizedString(StringKey.THEME_LIGHT)
                                ThemeMode.DARK -> localizedString(StringKey.THEME_DARK)
                            },
                            onClick = { showThemeDialog = true },
                            tag = "profile_menu_theme"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.HelpOutline,
                            title = localizedString(StringKey.PROFILE_HELP_SUPPORT),
                            subtitle = "FAQ və Dəstək",
                            onClick = { viewModel.navigateTo(AppDestination.SUPPORT_CENTER) },
                            tag = "profile_menu_support"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.Description,
                            title = localizedString(StringKey.PROFILE_TERMS),
                            onClick = { showTermsDialog = true },
                            tag = "profile_menu_terms"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.PrivacyTip,
                            title = localizedString(StringKey.PROFILE_PRIVACY),
                            onClick = { showPrivacyDialog = true },
                            tag = "profile_menu_privacy"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.WorkspacePremium,
                            title = "BestGroup Club",
                            subtitle = "Loyallıq səviyyəsi, bonus balansı və referal dəvət",
                            onClick = { viewModel.navigateTo(AppDestination.BESTGROUP_CLUB) },
                            tag = "profile_menu_club"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.AccountBalanceWallet,
                            title = "Google Wallet",
                            subtitle = "Google Wallet cüzdanına keçid və rəqəmsal kartlar",
                            onClick = { GoogleWalletPassService.openGoogleWalletApp(context) },
                            tag = "profile_menu_google_wallet"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.FolderSpecial,
                            title = "Şəxsi Akademik Kabinet",
                            subtitle = "Mənim materiallarım, sənədlər və qeydlər",
                            onClick = { viewModel.navigateTo(AppDestination.ACADEMIC_CABINET) },
                            tag = "profile_menu_cabinet"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.Security,
                            title = localizedString(StringKey.PROFILE_SECURITY_TITLE),
                            subtitle = "Barmaq izi, 4 rəqəmli PIN kod, avtomatik kilid, aktiv cihazlar",
                            onClick = { viewModel.navigateTo(AppDestination.SECURITY_SETTINGS) },
                            tag = "profile_menu_security"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        if (isAuthorizedStaff) {
                            ProfileMenuItem(
                                icon = Icons.Default.PeopleAlt,
                                title = "Qeydiyyatdan Keçmiş İstifadəçilər",
                                subtitle = "Cəmi ${allRegisteredUsers.size} hesab (bax və əlaqə saxla)",
                                onClick = { showRegisteredUsersDialog = true },
                                tag = "profile_menu_registered_users"
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                        }

                        val latestUpdate by viewModel.latestAppUpdate.collectAsState()
                        val isUpdateAvail by viewModel.isUpdateAvailable.collectAsState()
                        val currentVerName = viewModel.repository.currentAppVersionName
                        val latestVerName = latestUpdate?.versionName ?: "2.0.0"
                        val updateSubtitle = if (isUpdateAvail) {
                            "Son versiya: v$latestVerName (Cari: v$currentVerName) • Yenilənmə var"
                        } else {
                            "Cari versiya: v$currentVerName • Serverdəki son versiya: v$latestVerName"
                        }

                        ProfileMenuItem(
                            icon = Icons.Default.SystemUpdate,
                            title = "Tətbiq Yeniləməsi",
                            subtitle = updateSubtitle,
                            onClick = {
                                showAppUpdateInfoDialog = true
                            },
                            tag = "profile_menu_update"
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))

                        ProfileMenuItem(
                            icon = Icons.Default.Logout,
                            title = localizedString(StringKey.BTN_LOGOUT),
                            titleColor = MaterialTheme.colorScheme.error,
                            onClick = { showLogoutDialog = true },
                            tag = "profile_menu_logout"
                        )
                    }
                }
            }
        }
    }

    // Edit Profile Dialog
    if (showEditProfileDialog) {
        EditProfileDialog(
            user = user,
            viewModel = viewModel,
            onDismiss = {
                viewModel.clearProfileUpdateStatus()
                showEditProfileDialog = false
            },
            onSuccess = {
                showEditProfileDialog = false
                coroutineScope.launch {
                    snackbarHostState.showSnackbar("Profil məlumatlarınız uğurla yeniləndi.")
                }
            }
        )
    }

    // Language Selector Dialog
    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(localizedString(StringKey.PROFILE_LANGUAGE), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Language.values().forEach { lang ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    viewModel.setLanguage(lang)
                                    showLanguageDialog = false
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(lang.flag, fontSize = 22.sp)
                            Text(
                                text = lang.nativeName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (lang == currentLang) FontWeight.Bold else FontWeight.Normal,
                                color = if (lang == currentLang) BirbankRed else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text(localizedString(StringKey.BTN_CLOSE))
                }
            }
        )
    }

    // Theme Selector Dialog
    if (showThemeDialog) {
        AlertDialog(
            onDismissRequest = { showThemeDialog = false },
            title = { Text(localizedString(StringKey.PROFILE_THEME), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    ThemeMode.values().forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    viewModel.setThemeMode(mode)
                                    showThemeDialog = false
                                }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(
                                selected = mode == currentTheme,
                                onClick = {
                                    viewModel.setThemeMode(mode)
                                    showThemeDialog = false
                                }
                            )
                            Text(
                                text = when (mode) {
                                    ThemeMode.SYSTEM -> localizedString(StringKey.THEME_SYSTEM)
                                    ThemeMode.LIGHT -> localizedString(StringKey.THEME_LIGHT)
                                    ThemeMode.DARK -> localizedString(StringKey.THEME_DARK)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (mode == currentTheme) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showThemeDialog = false }) {
                    Text(localizedString(StringKey.BTN_CLOSE))
                }
            }
        )
    }

    // Terms Dialog
    if (showTermsDialog) {
        AlertDialog(
            onDismissRequest = { showTermsDialog = false },
            title = { Text(localizedString(StringKey.PROFILE_TERMS), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "BestGroup.az xidmətlərindən istifadə zamanı bütün akademik və hüquqi etik qaydalar qorunur. Hazırlanan elmi və analitik materiallar istinad və metodiki baza məqsədilə təqdim olunur. Şirkət orijinal məzmun, plagiat yoxlanışı və vaxtında təhvil zəmanəti verir.",
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { showTermsDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = BirbankRed, contentColor = Color.White)
                ) {
                    Text(localizedString(StringKey.BTN_CLOSE))
                }
            }
        )
    }

    // Privacy Dialog
    if (showPrivacyDialog) {
        AlertDialog(
            onDismissRequest = { showPrivacyDialog = false },
            title = { Text(localizedString(StringKey.PROFILE_PRIVACY), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "Məxfilik siyasətimiz istifadəçilərin şəxsi məlumatlarının, sifariş fayllarının və rabitə kanallarının 100% qorunmasını təmin edir. Məlumatlar heç bir halda üçüncü şəxslərə və ya təşkilatlara ötürülmür.",
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 20.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = { showPrivacyDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = BirbankRed, contentColor = Color.White)
                ) {
                    Text(localizedString(StringKey.BTN_CLOSE))
                }
            }
        )
    }

    // Logout Dialog
    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text(localizedString(StringKey.BTN_LOGOUT), fontWeight = FontWeight.Bold) },
            text = { Text(localizedString(StringKey.PROFILE_LOGOUT_CONFIRM)) },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        viewModel.logout()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(localizedString(StringKey.BTN_LOGOUT), color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text(localizedString(StringKey.BTN_CANCEL))
                }
            }
        )
    }

    // Registered Users Dialog for Admin
    if (showRegisteredUsersDialog) {
        AdminRegisteredUsersDialog(
            users = allRegisteredUsers,
            viewModel = viewModel,
            onDismiss = { showRegisteredUsersDialog = false }
        )
    }

    // App Update Info Dialog
    if (showAppUpdateInfoDialog) {
        val latestUpdate by viewModel.latestAppUpdate.collectAsState()
        val isUpdateAvail by viewModel.isUpdateAvailable.collectAsState()
        val currentVerName = viewModel.repository.currentAppVersionName
        val currentVerCode = viewModel.repository.currentAppVersionCode
        val latestVerName = latestUpdate?.versionName ?: "2.0.0"
        val latestVerCode = latestUpdate?.versionCode ?: 2L
        val downloadProgress by com.example.services.update.InAppUpdateInstaller.downloadState.collectAsState()

        AlertDialog(
            onDismissRequest = {
                if (!downloadProgress.isDownloading) {
                    showAppUpdateInfoDialog = false
                }
            },
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            icon = {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(BirbankRedLight),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.SystemUpdate,
                        contentDescription = "Tətbiq Yeniləməsi",
                        tint = BirbankRed,
                        modifier = Modifier.size(30.dp)
                    )
                }
            },
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (isUpdateAvail) "Yeni versiya mövcuddur!" else "Tətbiqiniz ən son versiyadadır",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        color = if (isUpdateAvail) BirbankRedLight else Color(0xFFF0FDF4),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = if (isUpdateAvail) {
                                "Cari: v$currentVerName (Build $currentVerCode) → Yeni: v$latestVerName (Build $latestVerCode)"
                            } else {
                                "Versiya: v$currentVerName (Build $currentVerCode) • Ən son"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isUpdateAvail) BirbankRed else Color(0xFF15803D),
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    val notes = latestUpdate?.effectiveReleaseNotes
                        ?: "BestGroup.az platformasının ən son versiyası bütün təhlükəsizlik yeniliklərini və optimallaşdırmaları əhatə edir."
                    Text(
                        text = notes,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp),
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Surface(
                        color = Color(0xFFF8FAFC),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Cari quraşdırılmış versiya:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BirbankTextSecondary
                                )
                                Text(
                                    "v$currentVerName ($currentVerCode)",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Serverdəki ən son versiya:",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = BirbankTextSecondary
                                )
                                Text(
                                    "v$latestVerName ($latestVerCode)",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = BirbankRed
                                )
                            }
                        }
                    }

                    // Download progress display
                    if (downloadProgress.isDownloading) {
                        Spacer(modifier = Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { downloadProgress.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = BirbankRed,
                            trackColor = BirbankRedLight
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Yüklənir: ${(downloadProgress.progress * 100).toInt()}%",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = BirbankRed
                            )
                            val downloadedMb = downloadProgress.downloadedBytes / (1024.0 * 1024.0)
                            val totalMb = if (downloadProgress.totalBytes > 0) {
                                downloadProgress.totalBytes / (1024.0 * 1024.0)
                            } else {
                                latestUpdate?.apkSizeMb ?: 15.0
                            }
                            Text(
                                text = "${String.format("%.1f", downloadedMb)} / ${String.format("%.1f", totalMb)} MB",
                                fontSize = 11.sp,
                                color = BirbankTextSecondary
                            )
                        }
                    } else if (downloadProgress.isCompleted && downloadProgress.downloadedFile != null) {
                        Surface(
                            color = Color(0xFFEFF6FF),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                        ) {
                            Text(
                                text = "Paket hazırdır və yoxlanıldı! Aşağıdakı düyməyə toxunaraq quraşdırın.",
                                fontSize = 11.sp,
                                color = Color(0xFF1D4ED8),
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    } else if (downloadProgress.errorMessage != null) {
                        Surface(
                            color = BirbankRedLight,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp)
                        ) {
                            Text(
                                text = downloadProgress.errorMessage ?: "Xəta baş verdi.",
                                fontSize = 11.sp,
                                color = BirbankRed,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                if (isUpdateAvail) {
                    Button(
                        onClick = {
                            if (downloadProgress.isCompleted && downloadProgress.downloadedFile != null) {
                                if (com.example.services.update.InAppUpdateInstaller.canInstallPackages(context)) {
                                    com.example.services.update.InAppUpdateInstaller.installApk(context, downloadProgress.downloadedFile!!)
                                } else {
                                    com.example.services.update.InAppUpdateInstaller.requestInstallPermission(context)
                                }
                            } else {
                                val url = latestUpdate?.apkDownloadUrl ?: ""
                                coroutineScope.launch {
                                    com.example.services.update.InAppUpdateInstaller.downloadApk(context, url)
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BirbankRed, contentColor = Color.White),
                        enabled = !downloadProgress.isDownloading,
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = if (downloadProgress.isCompleted && downloadProgress.downloadedFile != null) {
                                "Quraşdır"
                            } else if (downloadProgress.isDownloading) {
                                "Yüklənir..."
                            } else {
                                "İndi Yenilə"
                            },
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Button(
                        onClick = {
                            viewModel.repository.checkOrShowUpdate()
                            showAppUpdateInfoDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = BirbankRed, contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Tamam", fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showAppUpdateInfoDialog = false },
                    enabled = !downloadProgress.isDownloading
                ) {
                    Text(localizedString(StringKey.BTN_CLOSE))
                }
            }
        )
    }
}

@Composable
private fun ProfileMenuItem(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    titleColor: Color = Color.Unspecified,
    onClick: () -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (titleColor != Color.Unspecified) titleColor else BirbankRed,
                modifier = Modifier.size(22.dp)
            )
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (titleColor != Color.Unspecified) titleColor else MaterialTheme.colorScheme.onSurface
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Icon(
            imageVector = Icons.Default.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
private fun EditProfileDialog(
    user: com.example.model.User?,
    viewModel: MainViewModel,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit
) {
    var fullName by remember(user) { mutableStateOf(user?.fullName ?: "") }
    var phone by remember(user) { mutableStateOf(user?.phone ?: "") }
    var university by remember(user) { mutableStateOf(user?.university ?: "") }
    var faculty by remember(user) { mutableStateOf(user?.faculty ?: "") }
    var degreeLevel by remember(user) { mutableStateOf(user?.degreeLevel?.ifBlank { "Bakalavriat" } ?: "Bakalavriat") }
    var localError by remember { mutableStateOf<String?>(null) }

    val isUpdating = viewModel.isProfileUpdating.value
    val serverError = viewModel.profileUpdateError.value

    val degreeOptions = listOf("Bakalavriat", "Magistratura", "Doktorantura")

    AlertDialog(
        onDismissRequest = { if (!isUpdating) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Edit, contentDescription = null, tint = BirbankRed)
                Text("Profili Redaktə Et", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Server or local error feedback
                val activeError = localError ?: serverError
                if (activeError != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = activeError,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Ad və Soyad
                OutlinedTextField(
                    value = fullName,
                    onValueChange = {
                        fullName = it
                        localError = null
                    },
                    label = { Text("Ad və Soyad *") },
                    singleLine = true,
                    enabled = !isUpdating,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_profile_name_input")
                )

                // Telefon nömrəsi
                OutlinedTextField(
                    value = phone,
                    onValueChange = {
                        phone = it
                        localError = null
                    },
                    label = { Text("Telefon nömrəsi (məs: +994 50 123 45 67)") },
                    singleLine = true,
                    enabled = !isUpdating,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_profile_phone_input")
                )

                // Universitet
                OutlinedTextField(
                    value = university,
                    onValueChange = {
                        university = it
                        localError = null
                    },
                    label = { Text("Universitet / Təhsil müəssisəsi") },
                    singleLine = true,
                    enabled = !isUpdating,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_profile_uni_input")
                )

                // Fakültə
                OutlinedTextField(
                    value = faculty,
                    onValueChange = {
                        faculty = it
                        localError = null
                    },
                    label = { Text("Fakültə / İxtisas") },
                    singleLine = true,
                    enabled = !isUpdating,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_profile_faculty_input")
                )

                // Təhsil səviyyəsi
                Text(
                    text = "Təhsil səviyyəsi:",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    degreeOptions.forEach { opt ->
                        FilterChip(
                            selected = degreeLevel == opt,
                            onClick = { if (!isUpdating) degreeLevel = opt },
                            label = { Text(opt, fontSize = 11.sp) }
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                // Security-Locked Fields (UID, Email, Role)
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.outline
                            )
                            Text(
                                "Təhlükəsizlik sahələri (Dəyişdirilə bilməz):",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            "• E-mail: ${user?.email ?: "-"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "• Rol: ${user?.role?.title ?: "Müştəri"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "• Sistem ID: ${user?.id?.take(16) ?: "-"}...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (fullName.trim().length < 3) {
                        localError = "Ad və soyad ən azı 3 hərfdən ibarət olmalıdır."
                        return@Button
                    }
                    val cleanPhone = phone.trim()
                    if (cleanPhone.isNotEmpty() && !cleanPhone.matches(Regex("^[+0-9\\s()\\-]{7,20}$"))) {
                        localError = "Telefon nömrəsi düzgün formatda deyil."
                        return@Button
                    }

                    viewModel.saveUserProfile(
                        fullName = fullName,
                        phone = phone,
                        university = university,
                        faculty = faculty,
                        degreeLevel = degreeLevel,
                        onSuccess = {
                            onSuccess()
                        }
                    )
                },
                enabled = !isUpdating,
                colors = ButtonDefaults.buttonColors(containerColor = BirbankRed, contentColor = Color.White),
                modifier = Modifier.testTag("save_profile_btn")
            ) {
                if (isUpdating) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Color.White, strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Saxlanılır...")
                } else {
                    Text("Yadda saxla", fontWeight = FontWeight.Bold)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isUpdating
            ) {
                Text(localizedString(StringKey.FILE_ACTION_CANCEL))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminRegisteredUsersDialog(
    users: List<User>,
    viewModel: MainViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("all") } // "all", "customers", "staff", "online"

    val totalCount = users.size
    val customerCount = remember(users) { users.count { it.role == UserRole.CUSTOMER } }
    val staffCount = totalCount - customerCount
    val onlineCount = remember(users) { users.count { it.isCurrentlyOnline } }

    val filteredUsers = remember(users, searchQuery, selectedFilter) {
        users.filter { u ->
            val q = searchQuery.trim().lowercase()
            val matchesSearch = q.isBlank() ||
                u.fullName.lowercase().contains(q) ||
                u.email.lowercase().contains(q) ||
                u.phone.lowercase().contains(q) ||
                u.university.lowercase().contains(q) ||
                u.faculty.lowercase().contains(q) ||
                u.role.title.lowercase().contains(q)

            val matchesFilter = when (selectedFilter) {
                "customers" -> u.role == UserRole.CUSTOMER
                "staff" -> u.role != UserRole.CUSTOMER
                "online" -> u.isCurrentlyOnline
                else -> true
            }

            matchesSearch && matchesFilter
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top App Bar
                TopAppBar(
                    title = {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Qeydiyyatlı İstifadəçilər",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Surface(
                                    color = BirbankRedLight,
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = "${filteredUsers.size} / $totalCount",
                                        color = BirbankRed,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = "Bütün müştəri və idarəçi hesabları",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Bağla", tint = BirbankTextPrimary)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
                )

                // Search & Filter Header
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Ad, email, nömrə, universitet və ya rol...", fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null, tint = BirbankTextSecondary, modifier = Modifier.size(20.dp))
                            },
                            trailingIcon = {
                                if (searchQuery.isNotBlank()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(Icons.Default.Close, contentDescription = "Təmizlə", modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = BirbankRed,
                                cursorColor = BirbankRed
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                        )

                        // Filter Chips Row
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = selectedFilter == "all",
                                onClick = { selectedFilter = "all" },
                                label = { Text("Hamısı ($totalCount)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = BirbankRedLight,
                                    selectedLabelColor = BirbankRed
                                )
                            )
                            FilterChip(
                                selected = selectedFilter == "customers",
                                onClick = { selectedFilter = "customers" },
                                label = { Text("🎓 Müştərilər ($customerCount)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFDCFCE7),
                                    selectedLabelColor = Color(0xFF15803D)
                                )
                            )
                            FilterChip(
                                selected = selectedFilter == "staff",
                                onClick = { selectedFilter = "staff" },
                                label = { Text("👑 İdarə heyəti ($staffCount)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFF3E8FF),
                                    selectedLabelColor = Color(0xFF7E22CE)
                                )
                            )
                            FilterChip(
                                selected = selectedFilter == "online",
                                onClick = { selectedFilter = "online" },
                                label = { Text("🟢 Onlayn ($onlineCount)") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Color(0xFFEFF6FF),
                                    selectedLabelColor = Color(0xFF1D4ED8)
                                )
                            )
                        }
                    }
                }

                // User Cards List
                if (filteredUsers.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Default.PersonOff,
                                contentDescription = null,
                                tint = BirbankTextSecondary,
                                modifier = Modifier.size(56.dp)
                            )
                            Text(
                                text = "Heç bir istifadəçi tapılmadı",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = BirbankTextPrimary
                            )
                            Text(
                                text = "Axtarış sorğusunu və ya filtrləri dəyişərək yenidən yoxlayın.",
                                style = MaterialTheme.typography.bodySmall,
                                color = BirbankTextSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp),
                        contentPadding = PaddingValues(top = 12.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(filteredUsers, key = { it.id }) { u ->
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .border(1.dp, BirbankBorder, RoundedCornerShape(16.dp)),
                                colors = CardDefaults.cardColors(containerColor = Color.White),
                                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    // Top Row: Avatar + Name & Role + Online Status
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        // Avatar with Online indicator
                                        Box {
                                            com.example.ui.components.SafeMediaImage(
                                                model = u.avatarUrl,
                                                contentDescription = u.fullName,
                                                fallbackInitial = u.fullName,
                                                isAvatar = true,
                                                modifier = Modifier
                                                    .size(46.dp)
                                                    .clip(CircleShape)
                                            )
                                            // Online dot
                                            Box(
                                                modifier = Modifier
                                                    .size(12.dp)
                                                    .clip(CircleShape)
                                                    .background(if (u.isCurrentlyOnline) Color(0xFF10B981) else Color(0xFF9CA3AF))
                                                    .border(2.dp, Color.White, CircleShape)
                                                    .align(Alignment.BottomEnd)
                                            )
                                        }

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = u.fullName.ifBlank { "İstifadəçi" },
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = BirbankTextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )

                                            Spacer(modifier = Modifier.height(2.dp))

                                            // Role & Status Pill
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                val (roleBg, roleColor, roleLabel) = when (u.role) {
                                                    UserRole.ADMIN -> Triple(Color(0xFFFEE2E2), Color(0xFFDC2626), "👑 İdarəçi")
                                                    UserRole.MANAGER -> Triple(Color(0xFFFEF3C7), Color(0xFFD97706), "🛠️ Menecer")
                                                    UserRole.OPERATOR -> Triple(Color(0xFFDBEAFE), Color(0xFF2563EB), "🎧 Operator")
                                                    UserRole.CUSTOMER -> Triple(Color(0xFFDCFCE7), Color(0xFF16A34A), "🎓 Müştəri")
                                                }
                                                Surface(
                                                    color = roleBg,
                                                    shape = RoundedCornerShape(8.dp)
                                                ) {
                                                    Text(
                                                        text = roleLabel,
                                                        color = roleColor,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 11.sp,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                    )
                                                }

                                                Text(
                                                    text = if (u.isCurrentlyOnline) "🟢 Onlayn" else "⚪ Oflayn",
                                                    fontSize = 11.sp,
                                                    color = if (u.isCurrentlyOnline) Color(0xFF10B981) else Color(0xFF9CA3AF),
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = BirbankBorder)
                                    Spacer(modifier = Modifier.height(8.dp))

                                    // Email, Phone, University metadata
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(Icons.Default.Email, contentDescription = null, tint = BirbankTextSecondary, modifier = Modifier.size(15.dp))
                                            Text(
                                                text = u.email.ifBlank { "E-poçt qeyd edilməyib" },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = BirbankTextSecondary
                                            )
                                        }

                                        if (u.phone.isNotBlank()) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(Icons.Default.Phone, contentDescription = null, tint = BirbankTextSecondary, modifier = Modifier.size(15.dp))
                                                Text(
                                                    text = u.phone,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = BirbankTextPrimary
                                                )
                                            }
                                        }

                                        if (u.university.isNotBlank() || u.faculty.isNotBlank()) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(Icons.Default.School, contentDescription = null, tint = BirbankTextSecondary, modifier = Modifier.size(15.dp))
                                                Text(
                                                    text = listOf(u.university, u.faculty).filter { it.isNotBlank() }.joinToString(" • "),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = BirbankTextSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(10.dp))

                                    // Action buttons: Chat, Call, WhatsApp
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                viewModel.openSupportChatForCustomer(u)
                                                onDismiss()
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = BirbankRed, contentColor = Color.White),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Çatı Aç", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                        }

                                        if (u.phone.isNotBlank()) {
                                            // Call button
                                            IconButton(
                                                onClick = {
                                                    try {
                                                        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${u.phone.trim()}"))
                                                        context.startActivity(intent)
                                                    } catch (_: Exception) {}
                                                },
                                                modifier = Modifier
                                                    .size(40.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(Color(0xFFEFF6FF))
                                            ) {
                                                Icon(Icons.Default.Call, contentDescription = "Zəng et", tint = Color(0xFF2563EB), modifier = Modifier.size(18.dp))
                                            }

                                            // WhatsApp button
                                            val cleanPhone = u.phone.replace(Regex("[^0-9]"), "")
                                            if (cleanPhone.length >= 7) {
                                                IconButton(
                                                    onClick = {
                                                        try {
                                                            val waUrl = "https://wa.me/$cleanPhone"
                                                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(waUrl))
                                                            context.startActivity(intent)
                                                        } catch (_: Exception) {}
                                                    },
                                                    modifier = Modifier
                                                        .size(40.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(Color(0xFFDCFCE7))
                                                ) {
                                                    Icon(Icons.Default.Send, contentDescription = "WhatsApp", tint = Color(0xFF16A34A), modifier = Modifier.size(18.dp))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

