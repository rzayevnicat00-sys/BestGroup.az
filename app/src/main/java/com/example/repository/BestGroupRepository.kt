package com.example.repository

import android.app.Activity
import android.content.Context
import com.example.localization.Language
import com.example.localization.LocalizationManager
import com.example.model.*
import com.example.services.firebase.*
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import androidx.fragment.app.FragmentActivity
import com.example.services.security.*
import com.example.model.AutoLockTimeout
import com.example.model.DeviceSession
import com.example.model.LoginHistoryItem
import com.example.model.TwoFactorMethod
import com.example.model.AdminAuditLog

private const val UPDATE_SNOOZE_DURATION_MS = 24 * 60 * 60 * 1000L

class BestGroupRepository(
    val authService: FirebaseAuthService? = null,
    val orderService: FirestoreOrderService? = null,
    val chatService: FirestoreChatService? = null,
    val storageService: FirebaseStorageService? = null,
    val serviceCatalogService: FirestoreServiceCatalogService? = null,
    val appUpdateService: FirestoreAppUpdateService? = null,
    val storyService: FirestoreStoryService? = null,
    private val context: android.content.Context? = null
) {

    // Onboarding local completion state
    private val sharedPrefs by lazy {
        context?.getSharedPreferences("bestgroup_prefs", android.content.Context.MODE_PRIVATE)
    }

    private val _isOnboardingCompleted = MutableStateFlow(
        sharedPrefs?.getBoolean("onboarding_completed", false) ?: false
    )
    val isOnboardingCompleted: StateFlow<Boolean> = _isOnboardingCompleted.asStateFlow()

    fun completeOnboarding() {
        sharedPrefs?.edit()?.putBoolean("onboarding_completed", true)?.apply()
        _isOnboardingCompleted.value = true
    }

    // Remember me preference
    fun isRememberMeEnabled(): Boolean {
        return sharedPrefs?.getBoolean("remember_me", false) ?: false
    }

    fun setRememberMe(enabled: Boolean) {
        sharedPrefs?.edit()?.putBoolean("remember_me", enabled)?.apply()
    }

    // Current User Session
    private val _currentUser = MutableStateFlow<User?>(null)
    val currentUser: StateFlow<User?> = _currentUser.asStateFlow()

    // Security & Session Services
    val securityManager by lazy {
        context?.let { AppSecurityManager(it) }
    }

    val sessionService by lazy {
        authService?.firestoreInstance?.let { DeviceSessionService(it) }
    }

    val loginHistoryService by lazy {
        authService?.firestoreInstance?.let { LoginHistoryService(it) }
    }

    val twoFactorService by lazy {
        if (authService != null) {
            val fbAuth = com.google.firebase.auth.FirebaseAuth.getInstance()
            TwoFactorAuthService(fbAuth, authService.firestoreInstance)
        } else null
    }

    val adminAuditService by lazy {
        authService?.firestoreInstance?.let { AdminAuditService(it) }
    }

    val academicToolsService = com.example.services.academic.AcademicToolsService()
    val priceCalculatorService = com.example.services.academic.PriceCalculatorService()
    val aiService = com.example.services.ai.BestGroupAiService()

    val academyService by lazy {
        val fs = authService?.firestoreInstance ?: context?.let { FirebaseService.getNamedFirestore(it) }
        com.example.services.academy.AcademyService(fs)
    }

    val clubService by lazy {
        val fs = authService?.firestoreInstance ?: context?.let { FirebaseService.getNamedFirestore(it) }
        com.example.services.club.BestGroupClubService(fs)
    }

    val crmService by lazy {
        val fs = authService?.firestoreInstance ?: context?.let { FirebaseService.getNamedFirestore(it) }
        com.example.services.admin.CrmAndStaffService(fs)
    }

    private val _activeDeviceSessions = MutableStateFlow<List<DeviceSession>>(emptyList())
    val activeDeviceSessions: StateFlow<List<DeviceSession>> = _activeDeviceSessions.asStateFlow()

    private val _loginHistory = MutableStateFlow<List<LoginHistoryItem>>(emptyList())
    val loginHistory: StateFlow<List<LoginHistoryItem>> = _loginHistory.asStateFlow()

    private val _isTwoFactorEnabled = MutableStateFlow(
        sharedPrefs?.getBoolean("two_factor_enabled", false) ?: false
    )
    val isTwoFactorEnabled: StateFlow<Boolean> = _isTwoFactorEnabled.asStateFlow()

    private val _twoFactorMethod = MutableStateFlow(
        run {
            val saved = sharedPrefs?.getString("two_factor_method", TwoFactorMethod.SMS.name)
            try { TwoFactorMethod.valueOf(saved ?: TwoFactorMethod.SMS.name) } catch (_: Exception) { TwoFactorMethod.SMS }
        }
    )
    val twoFactorMethod: StateFlow<TwoFactorMethod> = _twoFactorMethod.asStateFlow()

    // Auth state loading
    private val _isAuthLoading = MutableStateFlow(false)
    val isAuthLoading: StateFlow<Boolean> = _isAuthLoading.asStateFlow()

    // App Preferences (Persisted across app restarts)
    private val _themeMode = MutableStateFlow(
        run {
            val saved = sharedPrefs?.getString("theme_mode", ThemeMode.SYSTEM.name)
            try {
                ThemeMode.valueOf(saved ?: ThemeMode.SYSTEM.name)
            } catch (_: Exception) {
                ThemeMode.SYSTEM
            }
        }
    )
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        sharedPrefs?.edit()?.putString("theme_mode", mode.name)?.commit()
        _themeMode.value = mode
        val uid = _currentUser.value?.id ?: authService?.currentUserId
        if (uid != null && authService != null) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                try {
                    val themeStr = when (mode) {
                        ThemeMode.DARK -> "dark"
                        ThemeMode.LIGHT -> "light"
                        ThemeMode.SYSTEM -> "system"
                    }
                    authService.updateUserTheme(uid, themeStr)
                } catch (_: Exception) {}
            }
        }
    }

    // Persisted Read Notifications State
    private val _readNotificationIds = MutableStateFlow<Set<String>>(
        sharedPrefs?.getStringSet("read_notification_ids", emptySet())?.toSet() ?: emptySet()
    )

    // Customer preview toggle for already-authenticated staff (never mutates user role in live Firebase mode)
    private val _isCustomerPreviewMode = MutableStateFlow(false)
    val isCustomerPreviewMode: StateFlow<Boolean> = _isCustomerPreviewMode.asStateFlow()

    fun setCustomerPreviewMode(enabled: Boolean) {
        val user = _currentUser.value
        val isGenuineStaff = user?.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR) ||
            FirebaseAuthService.isSuperAdminEmail(user?.email)
        _isCustomerPreviewMode.value = if (isGenuineStaff) enabled else false
    }

    // Role switcher: in offline unit-test mode (authService == null), switches session role;
    // in live Firebase mode, only toggles Customer Preview without mutating the authenticated role.
    fun switchUserRole(newRole: UserRole) {
        if (authService == null) {
            _currentUser.value = _currentUser.value?.copy(role = newRole)
        } else {
            val user = _currentUser.value
            val isGenuineStaff = user?.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR) ||
                FirebaseAuthService.isSuperAdminEmail(user?.email)
            if (isGenuineStaff) {
                _isCustomerPreviewMode.value = (newRole == UserRole.CUSTOMER)
            }
        }
    }

    suspend fun saveUserProfile(
        fullName: String,
        phone: String,
        university: String,
        faculty: String,
        degreeLevel: String,
        avatarUrl: String? = null
    ): Result<User> {
        val current = _currentUser.value ?: return Result.failure(IllegalStateException("İstifadəçi təsdiqlənməyib."))
        val uid = current.id
        if (uid.isBlank()) {
            return Result.failure(IllegalStateException("İstifadəçi ID tapılmadı."))
        }

        val trimmedName = fullName.trim()
        if (trimmedName.length < 3) {
            return Result.failure(IllegalArgumentException("Ad və soyad ən azı 3 hərfdən ibarət olmalıdır."))
        }

        val cleanPhone = phone.trim()
        if (cleanPhone.isNotEmpty() && !cleanPhone.matches(Regex("^[+0-9\\s()\\-]{7,20}$"))) {
            return Result.failure(IllegalArgumentException("Telefon nömrəsi düzgün formatda deyil (məsələn: +994 50 123 45 67)."))
        }

        // Strictly preserve existing role and ID to prevent privilege escalation!
        val updatedUser = current.copy(
            fullName = trimmedName,
            phone = cleanPhone,
            university = university.trim(),
            faculty = faculty.trim(),
            degreeLevel = degreeLevel.trim(),
            avatarUrl = avatarUrl ?: current.avatarUrl
        )

        // Write directly to real Firestore database
        if (authService != null) {
            val firestoreRes = authService.updateUserProfile(
                userId = uid,
                fullName = updatedUser.fullName,
                phone = updatedUser.phone,
                university = updatedUser.university,
                faculty = updatedUser.faculty,
                educationLevel = updatedUser.degreeLevel,
                avatarUrl = updatedUser.avatarUrl
            )
            if (firestoreRes.isFailure) {
                return Result.failure(firestoreRes.exceptionOrNull() ?: Exception("Məlumatlar Firestore-da saxlanıla bilmədi."))
            }
        }

        // Persist to local storage so it survives app restarts
        try {
            sharedPrefs?.edit()
                ?.putString("user_fullname", updatedUser.fullName)
                ?.putString("user_phone", updatedUser.phone)
                ?.putString("user_university", updatedUser.university)
                ?.putString("user_faculty", updatedUser.faculty)
                ?.putString("user_degree", updatedUser.degreeLevel)
                ?.apply()
        } catch (_: Exception) {}

        _currentUser.value = updatedUser
        return Result.success(updatedUser)
    }

    fun updateUserProfile(fullName: String, phone: String, university: String, faculty: String, degreeLevel: String) {
        _currentUser.value = _currentUser.value?.copy(
            fullName = fullName,
            phone = phone,
            university = university,
            faculty = faculty,
            degreeLevel = degreeLevel
        )
    }

    // Real Firestore Catalog Services
    private val _catalogServices = MutableStateFlow<List<ServiceCatalogItem>>(getDefaultCatalogServices())
    val catalogServices: StateFlow<List<ServiceCatalogItem>> = _catalogServices.asStateFlow()

    // Legacy Services Catalog (for backwards compatibility)
    private val _services = MutableStateFlow(
        ServiceType.values().map { type ->
            ServiceItem(
                id = "srv_${type.name.lowercase()}",
                type = type,
                isFavorite = type in listOf(ServiceType.DIPLOMA, ServiceType.MASTER, ServiceType.ARTICLE)
            )
        }
    )
    val services: StateFlow<List<ServiceItem>> = _services.asStateFlow()

    fun toggleFavoriteService(serviceId: String) {
        _services.value = _services.value.map { item ->
            if (item.id == serviceId) item.copy(isFavorite = !item.isFavorite) else item
        }
    }

    // Orders Database
    private val _orders = MutableStateFlow<List<Order>>(emptyList())
    val orders: StateFlow<List<Order>> = _orders.asStateFlow()

    // Chat Conversations & Messages
    private val _conversations = MutableStateFlow<List<ChatConversation>>(emptyList())
    val conversations: StateFlow<List<ChatConversation>> = _conversations.asStateFlow()

    private val _messages = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
    val messages: StateFlow<Map<String, List<ChatMessage>>> = _messages.asStateFlow()

    // Notifications
    private val _notifications = MutableStateFlow<List<NotificationItem>>(
        listOf(
            NotificationItem(
                id = "n_1",
                title = "BestGroup.az platformasına xoş gəlmisiniz",
                body = "Firebase bulud bazası və təhlükəsizlik qaydaları aktivləşdirildi.",
                category = NotificationCategory.SYSTEM,
                timestamp = "İndicə",
                isRead = _readNotificationIds.value.contains("n_1")
            ),
            NotificationItem(
                id = "n_2",
                title = "Payız Kampaniyası: Magistraturaya 15% Endirim",
                body = "Bütün dissertasiya və elmi məqalə sifarişlərinə 15% güzəşt tətbiq olunur.",
                category = NotificationCategory.CAMPAIGNS,
                timestamp = "Dünən",
                isRead = true
            )
        )
    )
    val notifications: StateFlow<List<NotificationItem>> = _notifications.asStateFlow()

    // FAQ items
    private val _faqs = MutableStateFlow(
        listOf(
            FaqItem(
                id = "faq_1",
                category = FaqCategory.QUALITY,
                questionAz = "Hazırlanan elmi işlərdə anti-plagiat yoxlanışı necə aparılır?",
                questionEn = "How is anti-plagiarism verification carried out?",
                questionRu = "Как проводится проверка на антиплагиат?",
                answerAz = "Bütün akademik işlər təhvil verilməzdən əvvəl beynəlxalq 'Turnitin' və rəsmi Azərbaycan AAK anti-plagiat sistemlərində yoxlanılır. Sifarişlə birlikdə rəsmi faiz hesabatı təqdim edilir.",
                answerEn = "All academic works are verified using Turnitin and official databases before delivery. An official plagiarism certificate is provided with the final order.",
                answerRu = "Все академические работы проверяются через Turnitin и официальные системы ВАК перед сдачей. Вместе с работой выдается официальный отчет об оригинальности."
            ),
            FaqItem(
                id = "faq_2",
                category = FaqCategory.ORDERING,
                questionAz = "Müəllim və ya kafedra tərəfindən düzəliş tələb olunarsa, bu pulsuzdurmu?",
                questionEn = "Are revisions free of charge if requested by my professor?",
                questionRu = "Бесплатны ли доработки по замечаниям научного руководителя?",
                answerAz = "Bəli! İlkin razılaşdırılmış plana və metodikaya uyğun olaraq elmi rəhbərin bütün tövsiyə və qeydləri üzrə düzəlişlər 100% pulsuz və operativ şəkildə həyata keçirilir.",
                answerEn = "Yes! All revisions aligned with the initial scope and supervisor guidelines are executed 100% free of charge and with highest priority.",
                answerRu = "Да! Все доработки по замечаниям научного руководителя в рамках согласованного плана выполняются абсолютно бесплатно и в кратчайшие сроки."
            ),
            FaqItem(
                id = "faq_3",
                category = FaqCategory.PAYMENT,
                questionAz = "Ödəniş prosesi necə həyata keçirilir?",
                questionEn = "How is the payment processed?",
                questionRu = "Как происходит процесс оплаты?",
                answerAz = "Ödəniş 2 mərhələdə həyata keçirilir: 50% ilkin beh sifariş təsdiqləndikdən sonra, qalan 50% isə işin yekun qaralamasını görüb razı qaldıqdan sonra ödənilir.",
                answerEn = "Payment is divided into two phases: 50% advance upon order approval, and the remaining 50% only after reviewing the draft and final approval.",
                answerRu = "Оплата разделена на 2 этапа: 50% предоплата после подтверждения заказа и остальные 50% после ознакомления с готовой работой."
            ),
            FaqItem(
                id = "faq_4",
                category = FaqCategory.PRIVACY,
                questionAz = "Şəxsi məlumatlarım və sifariş etdiyim mövzu məxfi saxlanılırmı?",
                questionEn = "Are my personal details and project confidential?",
                questionRu = "Остаются ли мои персональные данные и тема конфиденциальными?",
                answerAz = "BestGroup.az 100% məxfilik müqaviləsi ilə fəaliyyət göstərir. Sizin adınız, əlaqə vasitələriniz və universitetiniz heç vaxt üçüncü tərəflərə ötürülmür.",
                answerEn = "BestGroup operates under strict non-disclosure terms. Your identity, contact numbers, and university data are strictly protected and never shared.",
                answerRu = "BestGroup гарантирует 100% конфиденциальность. Ваши контактные данные, имя и название вуза строго защищены и никогда не передаются третьим лицам."
            )
        )
    )
    val faqs: StateFlow<List<FaqItem>> = _faqs.asStateFlow()

    // Admin Dashboard Statistics
    private val _adminStats = MutableStateFlow(
        AdminDashboardStats(
            todayOrdersCount = 0,
            activeOrdersCount = 0,
            totalOrdersCount = 0,
            pendingOrdersCount = 0,
            acceptedOrdersCount = 0,
            inProgressOrdersCount = 0,
            readyOrdersCount = 0,
            cancelledOrdersCount = 0,
            totalCustomersCount = 0,
            waitingSupportMessagesCount = 0,
            waitingOrderMessagesCount = 0,
            monthlyRevenueAzn = 0,
            newUsersCount = 0
        )
    )
    val adminStats: StateFlow<AdminDashboardStats> = _adminStats.asStateFlow()

    // All Registered Users for Admin Panel & Admin Profile
    private val _allRegisteredUsers = MutableStateFlow<List<User>>(emptyList())
    val allRegisteredUsers: StateFlow<List<User>> = _allRegisteredUsers.asStateFlow()

    // Real Customers for Admin Panel
    private val _adminCustomers = MutableStateFlow<List<User>>(emptyList())
    val adminCustomers: StateFlow<List<User>> = _adminCustomers.asStateFlow()

    // Stories for Home Screen
    private val _stories = MutableStateFlow<List<StoryItem>>(emptyList())
    val stories: StateFlow<List<StoryItem>> = _stories.asStateFlow()

    private val fcmTokenManager by lazy {
        context?.let { FcmTokenManager(it) }
    }

    // App Updates & Version Control
    val currentAppVersionCode: Int = try { com.example.BuildConfig.VERSION_CODE } catch (_: Throwable) { 1 }
    val currentAppVersionName: String = try { com.example.BuildConfig.VERSION_NAME } catch (_: Throwable) { "1.0" }

    private val _latestAppUpdate = MutableStateFlow<AppUpdateInfo?>(
        AppUpdateInfo(
            id = "update",
            latestVersionCode = 2L,
            latestVersionName = "2.0.0",
            apkDownloadUrl = FirestoreAppUpdateService.GITHUB_DIRECT_APK_URL,
            releaseNotes = "BestGroup.az 2.0: Tətbiqdaxili avtomatik yenilənmə sistemi, real SMS OTP təhlükəsizlik qaydaları və profil şəkillərinin sinxronizasiyası.",
            isUpdateAvailable = true,
            isForceUpdate = false,
            minimumSupportedVersionCode = 1L,
            updatedAt = System.currentTimeMillis()
        )
    )
    val latestAppUpdate: StateFlow<AppUpdateInfo?> = _latestAppUpdate.asStateFlow()

    private val _allAppUpdates = MutableStateFlow<List<AppUpdateInfo>>(emptyList())
    val allAppUpdates: StateFlow<List<AppUpdateInfo>> = _allAppUpdates.asStateFlow()

    private val _isUpdateDismissed = MutableStateFlow(false)
    val isUpdateDismissed: StateFlow<Boolean> = _isUpdateDismissed.asStateFlow()

    fun dismissUpdateForNow(versionCode: Int? = null) {
        _isUpdateDismissed.value = true
        val targetCode = versionCode ?: _latestAppUpdate.value?.versionCode ?: 0
        context?.getSharedPreferences("bestgroup_prefs", Context.MODE_PRIVATE)
            ?.edit()
            ?.putInt("dismissed_update_version_code", targetCode)
            ?.putLong("dismissed_update_timestamp", System.currentTimeMillis())
            ?.apply()
    }

    fun checkOrShowUpdate() {
        _isUpdateDismissed.value = false
    }

    fun isUpdateAvailable(updateInfo: AppUpdateInfo?): Boolean {
        if (updateInfo == null) return false
        if (!updateInfo.isUpdateAvailable) return false
        val hasNewer = updateInfo.versionCode > currentAppVersionCode
        if (!hasNewer) return false
        if (_isUpdateDismissed.value && !isMandatoryUpdate(updateInfo)) return false
        return true
    }

    fun isMandatoryUpdate(updateInfo: AppUpdateInfo?): Boolean {
        if (updateInfo == null) return false
        return updateInfo.isMandatory || currentAppVersionCode < updateInfo.minSupportedVersionCode
    }

    suspend fun publishAppUpdate(
        versionCode: Int,
        versionName: String,
        releaseNotesAz: String,
        releaseNotesEn: String = "",
        releaseNotesRu: String = "",
        downloadUrl: String = FirestoreAppUpdateService.GITHUB_DIRECT_APK_URL,
        githubReleaseUrl: String = FirestoreAppUpdateService.GITHUB_RELEASES_URL,
        isMandatory: Boolean = false,
        minSupportedVersionCode: Int = 1,
        isUpdateAvailable: Boolean = true,
        apkSizeMb: Double = 31.0
    ): Result<String> {
        val adminName = _currentUser.value?.fullName ?: "BestGroup.az Admin"
        val effectiveNotes = releaseNotesAz.ifBlank { "BestGroup.az 2.0 tətbiqinin yeni versiyası yayımlandı." }
        val effectiveUrl = downloadUrl.ifBlank { FirestoreAppUpdateService.GITHUB_DIRECT_APK_URL }

        val info = AppUpdateInfo(
            id = "update",
            latestVersionCode = versionCode.toLong(),
            latestVersionName = versionName,
            apkDownloadUrl = effectiveUrl,
            releaseNotes = effectiveNotes,
            isUpdateAvailable = isUpdateAvailable,
            isForceUpdate = isMandatory,
            minimumSupportedVersionCode = minSupportedVersionCode.toLong(),
            updatedAt = System.currentTimeMillis(),
            legacyVersionCode = versionCode,
            legacyVersionName = versionName,
            releaseNotesAz = effectiveNotes,
            releaseNotesEn = releaseNotesEn,
            releaseNotesRu = releaseNotesRu,
            downloadUrl = effectiveUrl,
            githubReleaseUrl = githubReleaseUrl,
            legacyIsMandatory = isMandatory,
            legacyMinSupportedVersionCode = minSupportedVersionCode,
            publishedAtMillis = System.currentTimeMillis(),
            publishedBy = adminName,
            apkSizeMb = apkSizeMb
        )

        return if (appUpdateService != null) {
            appUpdateService.publishUpdate(info)
        } else {
            _latestAppUpdate.value = info
            _allAppUpdates.value = listOf(info) + _allAppUpdates.value
            Result.success("update")
        }
    }

    // --- Real Phone Authentication & SMS Verification ---

    suspend fun findUserByPhone(phoneOrEmail: String): User? {
        val cleanInput = phoneOrEmail.trim()
        var user = authService?.findUserByPhone(cleanInput)
        if (user == null) {
            user = _allRegisteredUsers.value.find { u ->
                FirebaseAuthService.matchesPhoneNumber(u.phone, cleanInput) ||
                u.email.equals(cleanInput, ignoreCase = true) ||
                (cleanInput.filter { it.isDigit() }.length >= 7 &&
                 u.phone.filter { it.isDigit() }.endsWith(cleanInput.filter { it.isDigit() }))
            }
        }
        // Offline local fallback only when running without Firebase (e.g. Robolectric unit tests)
        if (authService == null && user == null && cleanInput.contains("@") && FirebaseAuthService.isSuperAdminEmail(cleanInput)) {
            user = User(
                id = "admin_${cleanInput.substringBefore("@")}",
                fullName = "Nicat Rzayev",
                email = cleanInput,
                phone = "",
                university = "BestGroup.az",
                faculty = "Admin",
                degreeLevel = "Bakalavriat",
                role = UserRole.ADMIN,
                phoneVerified = true,
                isOnline = true
            )
        }
        return user
    }

    suspend fun signInWithPhone(phone: String, pass: String, rememberMe: Boolean = false): AuthResult<User> {
        val user = findUserByPhone(phone)
            ?: return AuthResult.Error("Bu telefon nömrəsi ilə qeydiyyatdan keçmiş istifadəçi tapılmadı.")
        val emailToUse = user.email.ifBlank { "${user.phone.filter { it.isDigit() }}@bestgroup.az" }
        return signIn(emailToUse, pass, rememberMe)
    }

    fun startPhoneSmsVerification(
        activity: Activity,
        phone: String,
        onCodeSent: (verificationId: String) -> Unit,
        onError: (String) -> Unit
    ) {
        val formatted = com.example.services.firebase.FirebaseAuthService.formatToE164(phone)
        if (authService != null) {
            authService.startPhoneVerification(
                activity = activity,
                phoneNumber = formatted,
                onCodeSent = { verificationId ->
                    onCodeSent(verificationId)
                },
                onAutoVerified = { _ ->
                    // Auto-verified on device via Google Play Services
                },
                onFailed = { err ->
                    onError(err)
                }
            )
        } else {
            onError("Firebase Auth xidməti aktiv deyil.")
        }
    }

    fun verifyPhoneSmsOtp(
        verificationId: String,
        smsCode: String
    ): Result<Unit> {
        val service = authService ?: return Result.failure(IllegalStateException("Firebase Auth xidməti aktiv deyil."))
        val credRes = service.createPhoneCredential(verificationId, smsCode.trim())
        if (credRes.isFailure) {
            return Result.failure(credRes.exceptionOrNull() ?: Exception("Daxil edilən OTP kodu yanlışdır."))
        }
        return Result.success(Unit)
    }

    suspend fun completePhonePasswordReset(
        userId: String,
        newPass: String
    ): Result<Unit> {
        if (newPass.length < 6) {
            return Result.failure(IllegalStateException("Yeni şifrə ən azı 6 simvoldan ibarət olmalıdır."))
        }
        val success = authService?.updateUserPasswordInFirestore(userId, newPass) ?: false
        return if (success) Result.success(Unit) else Result.failure(Exception("Şifrə yenilənmədi."))
    }

    // --- Firebase Initialization & Synchronization ---

    fun initFirebaseObservers(scope: CoroutineScope) {
        if (appUpdateService != null) {
            scope.launch {
                appUpdateService.getLatestUpdateFlow().collect { update ->
                    _latestAppUpdate.value = update
                }
            }
            scope.launch {
                appUpdateService.getAllUpdatesFlow().collect { list ->
                    _allAppUpdates.value = list
                }
            }
        }

        if (authService == null) {
            initSampleDataIfEmpty()
            return
        }

        scope.launch {
            authService.authStateFlow().collect { fbUser ->
                if (fbUser != null) {
                    val verifiedSuperAdmin = fbUser.isEmailVerified && FirebaseAuthService.isSuperAdminEmail(fbUser.email)
                    val profile = authService.fetchUserProfile(fbUser.uid)
                    val isStaff = verifiedSuperAdmin || profile?.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR)
                    if (profile != null) {
                        _currentUser.value = when {
                            verifiedSuperAdmin -> profile.copy(role = UserRole.ADMIN, isTwoFactorEnabled = false)
                            isStaff -> profile.copy(isTwoFactorEnabled = false)
                            else -> profile
                        }
                    } else {
                        _currentUser.value = User(
                            id = fbUser.uid,
                            fullName = fbUser.displayName ?: "İstifadəçi",
                            email = fbUser.email ?: "",
                            phone = "",
                            university = "",
                            faculty = "",
                            degreeLevel = "Bakalavriat",
                            role = if (verifiedSuperAdmin) UserRole.ADMIN else UserRole.CUSTOMER,
                            isTwoFactorEnabled = false
                        )
                    }
                    if (isStaff) {
                        _isTwoFactorEnabled.value = false
                        sharedPrefs?.edit()?.putBoolean("two_factor_enabled", false)?.commit()
                    }
                    // Register FCM push token for this user safely
                    try {
                        fcmTokenManager?.registerCurrentToken(fbUser.uid)
                    } catch (_: Throwable) {
                        // Safe non-blocking fallback
                    }
                    // Restore user's persisted theme preference if saved on account using the named Firestore instance
                    try {
                        val remoteDoc = authService.firestoreInstance
                            .collection("users").document(fbUser.uid).get().await()
                        val remoteTheme = remoteDoc.getString("theme")
                        if (!remoteTheme.isNullOrBlank()) {
                            val targetMode = when (remoteTheme.lowercase()) {
                                "dark" -> ThemeMode.DARK
                                "light" -> ThemeMode.LIGHT
                                else -> ThemeMode.SYSTEM
                            }
                            sharedPrefs?.edit()?.putString("theme_mode", targetMode.name)?.commit()
                            _themeMode.value = targetMode
                        }
                    } catch (_: Exception) {}
                    observeFirestoreData(scope, fbUser.uid)
                } else {
                    dataObservationJob?.cancel()
                    _currentUser.value = null
                    _orders.value = emptyList()
                    _conversations.value = emptyList()
                    _adminCustomers.value = emptyList()
                    _allRegisteredUsers.value = emptyList()
                }
            }
        }
    }

    private var dataObservationJob: kotlinx.coroutines.Job? = null

    fun reobserveData(scope: CoroutineScope) {
        val uid = _currentUser.value?.id ?: authService?.currentUserId ?: ""
        if (uid.isNotBlank()) {
            observeFirestoreData(scope, uid)
        }
    }

    fun setOrdersDirectly(newOrders: List<Order>) {
        _orders.value = newOrders.sortedByDescending { it.createdAt }
        recalculateAdminStats()
    }

    fun setConversationsDirectly(newConvs: List<ChatConversation>) {
        _conversations.value = newConvs
        recalculateAdminStats()
    }

    private fun observeFirestoreData(scope: CoroutineScope, userId: String) {
        dataObservationJob?.cancel()
        dataObservationJob = scope.launch {
            val isStaff = _currentUser.value?.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR) ||
                          FirebaseAuthService.isSuperAdminEmail(_currentUser.value?.email) ||
                          FirebaseAuthService.isSuperAdminEmail(authService?.currentUser?.email)

            if (serviceCatalogService != null) {
                launch {
                    try {
                        serviceCatalogService.seedDefaultServicesIfEmpty()
                    } catch (_: Exception) {}
                    serviceCatalogService.getServicesFlow(onlyActive = !isStaff).collect { remoteServices ->
                        if (remoteServices.isNotEmpty()) {
                            _catalogServices.value = remoteServices
                        }
                    }
                }
            }

            if (orderService != null) {
                launch {
                    orderService.getOrdersFlow(userId, isStaff).collect { remoteOrders ->
                        _orders.value = remoteOrders
                        recalculateAdminStats()
                    }
                }
            }

            if (chatService != null) {
                launch {
                    chatService.getConversationsFlow(userId, isStaff).collect { remoteConvs ->
                        _conversations.value = remoteConvs
                        recalculateAdminStats()
                    }
                }
            }

            if (storyService != null) {
                launch {
                    try {
                        storyService.getActiveStoriesFlow().collect { activeStories ->
                            _stories.value = activeStories
                        }
                    } catch (_: Exception) {}
                }
            }

            val sessService = sessionService
            if (sessService != null) {
                val currentSessionId = securityManager?.getDeviceSessionId() ?: ""
                launch {
                    try {
                        sessService.getActiveSessionsFlow(userId, currentSessionId).collect { sessions ->
                            _activeDeviceSessions.value = sessions
                        }
                    } catch (_: Exception) {}
                }
                sessService.startListeningToCurrentSession(userId, currentSessionId, onSessionRevoked = {
                    signOut()
                })
            }

            val histService = loginHistoryService
            if (histService != null) {
                launch {
                    try {
                        histService.getLoginHistoryFlow(userId).collect { history ->
                            _loginHistory.value = history
                        }
                    } catch (_: Exception) {}
                }
            }

            // Load all registered users and customers from the configured Firestore users collection
            if (authService != null) {
                launch {
                    try {
                        authService.getAllUsersFlow().collect { allUsersList ->
                            val enrichedList = allUsersList.map { u ->
                                val cOrdersCount = _orders.value.count { it.userId == u.id }
                                u.copy(orderCount = cOrdersCount)
                            }
                            _allRegisteredUsers.value = enrichedList
                            _adminCustomers.value = enrichedList.filter { it.role == UserRole.CUSTOMER }
                            recalculateAdminStats()
                        }
                    } catch (_: Exception) {}
                }
            }

            launch {
                try {
                    clubService.loadClubData(userId)
                    academyService.loadUserProgress(userId)
                } catch (_: Exception) {}
            }
        }
    }

    suspend fun addOrderDocumentVersion(
        orderId: String,
        fileName: String,
        fileUrl: String,
        sizeBytes: Long,
        notes: String,
        uploaderName: String,
        isStaff: Boolean
    ) {
        val version = OrderDocumentVersion(
            id = java.util.UUID.randomUUID().toString(),
            orderId = orderId,
            fileName = fileName,
            fileUrl = fileUrl,
            fileSizeBytes = sizeBytes,
            fileExtension = fileName.substringAfterLast('.', "docx"),
            uploadedBy = uploaderName,
            uploaderRole = if (isStaff) "admin" else "customer",
            uploadedAt = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date()),
            uploadedAtEpoch = System.currentTimeMillis(),
            isLatest = true,
            isArchived = false,
            changeNotes = notes
        )
        orderService?.addDocumentVersion(orderId, version)
    }

    suspend fun updateOrderLiveStage(
        orderId: String,
        stage: OrderStage,
        note: String,
        actorName: String
    ) {
        orderService?.updateLiveStage(orderId, stage, note, actorName)
    }

    suspend fun assignOrderStaff(orderId: String, staffId: String, staffName: String) {
        crmService.assignOrderToStaff(orderId, staffId, staffName)
    }

    suspend fun addOrderTask(orderId: String, title: String, staffName: String, deadline: String) {
        crmService.addTaskToOrder(orderId, title, staffName, deadline)
    }

    suspend fun toggleOrderTask(orderId: String, taskId: String, currentStatus: Boolean) {
        crmService.toggleTaskCompletion(orderId, taskId, currentStatus)
    }

    private fun recalculateAdminStats() {
        val allOrders = _orders.value
        val allConvs = _conversations.value
        val customersCount = _adminCustomers.value.size

        val pending = allOrders.count { it.status == OrderStatus.PENDING }
        val accepted = allOrders.count { it.status == OrderStatus.ACCEPTED }
        val inProgress = allOrders.count { it.status == OrderStatus.IN_PROGRESS }
        val ready = allOrders.count { it.status == OrderStatus.READY }
        val cancelled = allOrders.count { it.status == OrderStatus.CANCELLED }

        val supportConvs = allConvs.filter { it.orderId == null }
        val orderConvs = allConvs.filter { it.orderId != null }

        val waitingSupport = supportConvs.count { it.getEffectiveUnreadCount(isStaff = true) > 0 }
        val waitingOrder = orderConvs.count { it.getEffectiveUnreadCount(isStaff = true) > 0 }

        val revenue = allOrders.filter { it.status != OrderStatus.CANCELLED }.sumOf { it.estimatedPriceAzn }

        _adminStats.value = AdminDashboardStats(
            totalOrdersCount = allOrders.size,
            pendingOrdersCount = pending,
            acceptedOrdersCount = accepted,
            inProgressOrdersCount = inProgress,
            readyOrdersCount = ready,
            cancelledOrdersCount = cancelled,
            totalCustomersCount = customersCount,
            waitingSupportMessagesCount = waitingSupport,
            waitingOrderMessagesCount = waitingOrder,
            todayOrdersCount = allOrders.count { it.status == OrderStatus.PENDING || it.status == OrderStatus.ACCEPTED },
            activeOrdersCount = pending + accepted + inProgress,
            monthlyRevenueAzn = revenue,
            newUsersCount = customersCount
        )
    }

    private fun initSampleDataIfEmpty() {
        if (_orders.value.isEmpty()) {
            _orders.value = listOf(
                Order(
                    id = "ord_101",
                    orderNumber = "BG-2026-8492",
                    serviceType = ServiceType.MASTER,
                    topic = "Süni İntellekt və Böyük Verilənlərin Maliyyə Risklərinin Modelləşdirilməsində Tətbiqi",
                    scopeDescription = "Bank sektorunda kredit risklərinin təhlili, maşın öyrənməsi alqoritmləri ilə skorinq modellərinin qurulması və empirik nəticələr.",
                    university = "Azərbaycan Dövlət İqtisad Universiteti (UNEC)",
                    faculty = "Maliyyə və Mühasibat",
                    academicLevel = "Magistratura",
                    language = "Azərbaycan dili",
                    pageCount = 85,
                    deadline = "15 Oktyabr 2026",
                    priority = OrderPriority.HIGH,
                    formattingStandard = "APA 7th Edition",
                    specialNotes = "Fəsil 2-də Python ilə reqressiya analizi qrafikləri və interpretasiyaları ətraflı göstərilməlidir.",
                    status = OrderStatus.IN_PROGRESS,
                    progressPercent = 65,
                    createdAt = "12 Sentyabr 2026",
                    updatedAt = "27 Sentyabr 2026",
                    files = listOf(
                        OrderAttachedFile("f1", "Metodik_Gosteris_UNEC_2026.pdf", 2450000, "pdf"),
                        OrderAttachedFile("f2", "Data_Bank_Risks_Sample.xlsx", 890000, "xlsx"),
                        OrderAttachedFile("f3", "Dissertasiya_Plan_Layihəsi.docx", 450000, "docx")
                    ),
                    statusHistory = listOf(
                        OrderStatusHistoryItem(OrderStatus.PENDING, "12 Sentyabr 2026, 14:30", "Sifariş müştəri tərəfindən qeydə alındı."),
                        OrderStatusHistoryItem(OrderStatus.ACCEPTED, "13 Sentyabr 2026, 10:15", "Akademik şura tərəfindən təsdiqləndi və ixtisas kuratoru təyin olundu.", "M. İsmayılov (Aparıcı Mütəxəssis)"),
                        OrderStatusHistoryItem(OrderStatus.IN_PROGRESS, "18 Sentyabr 2026, 16:40", "1-ci və 2-ci fəsillər yazılır, məlumat bazası strukturlaşdırıldı.", "A. Qasımov (Elmi Kurator)")
                    ),
                    estimatedPriceAzn = 480
                )
            )
        }

        if (_conversations.value.isEmpty()) {
            _conversations.value = listOf(
                ChatConversation(
                    id = "conv_1",
                    title = "BG-2026-8492 Kuratorluğu",
                    orderId = "ord_101",
                    curatorName = "Məmməd İsmayılov",
                    curatorRole = "Böyük Elmi Kurator",
                    lastMessageText = "Fəsil 2-nin ilkin qaralamasını nəzərdən keçirə bilərsiniz.",
                    lastMessageTime = "14:20",
                    unreadCount = 1,
                    isOnline = true
                ),
                ChatConversation(
                    id = "conv_2",
                    title = "Ümumi Akademik Dəstək",
                    orderId = null,
                    curatorName = "BestGroup Müştəri Xidmətləri",
                    curatorRole = "Dəstək Operatoru",
                    lastMessageText = "Salam, sizə necə kömək edə bilərik?",
                    lastMessageTime = "Dünən",
                    unreadCount = 0,
                    isOnline = true
                )
            )

            _messages.value = mapOf(
                "conv_1" to listOf(
                    ChatMessage("m1", "conv_1", "Məmməd İsmayılov", false, "Salam! Mövzu və metodik göstərişləriniz təsdiqləndi.", "10:15"),
                    ChatMessage("m2", "conv_1", "İstifadəçi", true, "Salam Məmməd müəllim, çox sağ olun. Reqressiya analizi üçün bazanı da əlavə etmişdim.", "10:20"),
                    ChatMessage("m3", "conv_1", "Məmməd İsmayılov", false, "Bəli, məlumat bazası yoxlanıldı, STATA modelləşdirməsi tam qaydasındadır.", "10:25"),
                    ChatMessage("m4", "conv_1", "Məmməd İsmayılov", false, "Fəsil 2-nin ilkin qaralamasını nəzərdən keçirə bilərsiniz.", "14:20")
                ),
                "conv_2" to listOf(
                    ChatMessage("m5", "conv_2", "BestGroup Müştəri Xidmətləri", false, "Salam! BestGroup.az-a xoş gəlmisiniz. 24/7 dəstək xidməti aktivdir.", "09:00"),
                    ChatMessage("m6", "conv_2", "BestGroup Müştəri Xidmətləri", false, "Salam, sizə necə kömək edə bilərik?", "Dünən")
                )
            )
        }
    }

    // --- Authentication Operations ---

    suspend fun signIn(email: String, pass: String, rememberMe: Boolean = false): AuthResult<User> {
        _isAuthLoading.value = true
        return try {
            if (authService != null) {
                val res = authService.signIn(email, pass)
                if (res is AuthResult.Success) {
                    setRememberMe(rememberMe)
                    val isSuperAdmin = FirebaseAuthService.isSuperAdminEmail(res.data.email)
                    val isStaff = isSuperAdmin || res.data.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR)
                    val finalUser = when {
                        isSuperAdmin -> res.data.copy(role = UserRole.ADMIN, isTwoFactorEnabled = false)
                        isStaff -> res.data.copy(isTwoFactorEnabled = false)
                        else -> res.data
                    }
                    if (isStaff) {
                        _isTwoFactorEnabled.value = false
                        sharedPrefs?.edit()?.putBoolean("two_factor_enabled", false)?.commit()
                    }
                    _currentUser.value = finalUser
                    _isCustomerPreviewMode.value = false

                    val sessionId = securityManager?.getDeviceSessionId() ?: UUID.randomUUID().toString()
                    val devName = DeviceSessionService.getDeviceDisplayName()
                    sessionService?.registerOrUpdateSession(finalUser.id, sessionId)
                    loginHistoryService?.recordLoginEvent(finalUser.id, devName, "Uğurlu giriş")
                    loginHistoryService?.checkAndAlertIfNewDevice(finalUser.id, devName, sessionId)
                }
                res
            } else {
                setRememberMe(rememberMe)
                val isSuperAdmin = FirebaseAuthService.isSuperAdminEmail(email)
                val fallbackUser = User(
                    id = "usr_${UUID.randomUUID()}",
                    fullName = email.substringBefore("@").replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() },
                    email = email,
                    phone = "",
                    university = "",
                    faculty = "",
                    degreeLevel = "Bakalavriat",
                    role = if (isSuperAdmin) UserRole.ADMIN else UserRole.CUSTOMER,
                    isTwoFactorEnabled = false
                )
                if (isSuperAdmin) {
                    _isTwoFactorEnabled.value = false
                    sharedPrefs?.edit()?.putBoolean("two_factor_enabled", false)?.commit()
                }
                _currentUser.value = fallbackUser
                _isCustomerPreviewMode.value = false
                val sessionId = securityManager?.getDeviceSessionId() ?: UUID.randomUUID().toString()
                val devName = DeviceSessionService.getDeviceDisplayName()
                sessionService?.registerOrUpdateSession(fallbackUser.id, sessionId)
                loginHistoryService?.recordLoginEvent(fallbackUser.id, devName, "Uğurlu giriş")
                AuthResult.Success(fallbackUser)
            }
        } finally {
            _isAuthLoading.value = false
        }
    }

    suspend fun signUp(
        email: String,
        pass: String,
        fullName: String,
        phone: String,
        university: String,
        faculty: String,
        educationLevel: String,
        phoneVerified: Boolean = false
    ): AuthResult<User> {
        _isAuthLoading.value = true
        return try {
            if (authService != null) {
                val res = authService.signUp(email, pass, fullName, phone, university, faculty, educationLevel, phoneVerified)
                if (res is AuthResult.Success) {
                    _currentUser.value = res.data
                    val sessionId = securityManager?.getDeviceSessionId() ?: UUID.randomUUID().toString()
                    val devName = DeviceSessionService.getDeviceDisplayName()
                    sessionService?.registerOrUpdateSession(res.data.id, sessionId)
                    loginHistoryService?.recordLoginEvent(res.data.id, devName, "Yeni qeydiyyat və giriş")
                }
                res
            } else {
                val fallbackUser = User(
                    id = "usr_${UUID.randomUUID()}",
                    fullName = fullName,
                    email = email,
                    phone = phone,
                    university = university,
                    faculty = faculty,
                    degreeLevel = educationLevel,
                    role = UserRole.CUSTOMER,
                    phoneVerified = phoneVerified
                )
                _currentUser.value = fallbackUser
                val sessionId = securityManager?.getDeviceSessionId() ?: UUID.randomUUID().toString()
                val devName = DeviceSessionService.getDeviceDisplayName()
                sessionService?.registerOrUpdateSession(fallbackUser.id, sessionId)
                loginHistoryService?.recordLoginEvent(fallbackUser.id, devName, "Yeni qeydiyyat və giriş")
                AuthResult.Success(fallbackUser)
            }
        } finally {
            _isAuthLoading.value = false
        }
    }

    suspend fun sendPasswordReset(email: String): AuthResult<Unit> {
        return authService?.sendPasswordReset(email) ?: AuthResult.Success(Unit)
    }

    suspend fun resendVerificationEmail(): AuthResult<Unit> {
        return authService?.resendVerificationEmail() ?: AuthResult.Success(Unit)
    }

    suspend fun checkEmailVerified(): Boolean {
        return authService?.checkEmailVerification() ?: true
    }

    fun isEmailVerified(): Boolean {
        return authService?.isEmailVerified ?: true
    }

    fun isUserLoggedIn(): Boolean {
        return _currentUser.value != null || (authService?.isUserLoggedIn == true)
    }

    val currentUserId: String
        get() = _currentUser.value?.id ?: authService?.currentUserId ?: ""

    fun signOut() {
        sessionService?.stopListeningToCurrentSession()
        val uid = _currentUser.value?.id ?: authService?.currentUserId
        if (uid != null && authService != null) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                try {
                    fcmTokenManager?.deactivateToken(uid)
                } catch (_: Throwable) {}
            }
        }
        setRememberMe(false)
        authService?.signOut()
        _currentUser.value = null
        _isCustomerPreviewMode.value = false
        _orders.value = emptyList()
        _conversations.value = emptyList()
        _adminCustomers.value = emptyList()
        _allRegisteredUsers.value = emptyList()
        _activeDeviceSessions.value = emptyList()
        _loginHistory.value = emptyList()
    }

    suspend fun setTwoFactorEnabled(enabled: Boolean) {
        sharedPrefs?.edit()?.putBoolean("two_factor_enabled", enabled)?.apply()
        _isTwoFactorEnabled.value = enabled
        val uid = _currentUser.value?.id ?: authService?.currentUserId
        if (uid != null && authService != null) {
            try {
                authService.firestoreInstance.collection("users").document(uid)
                    .set(mapOf("isTwoFactorEnabled" to enabled), com.google.firebase.firestore.SetOptions.merge())
                    .await()
            } catch (_: Exception) {}
        }
    }

    suspend fun setTwoFactorMethod(method: TwoFactorMethod) {
        sharedPrefs?.edit()?.putString("two_factor_method", method.name)?.apply()
        _twoFactorMethod.value = method
        val uid = _currentUser.value?.id ?: authService?.currentUserId
        if (uid != null && authService != null) {
            try {
                authService.firestoreInstance.collection("users").document(uid)
                    .set(mapOf("twoFactorMethod" to method.name), com.google.firebase.firestore.SetOptions.merge())
                    .await()
            } catch (_: Exception) {}
        }
    }

    suspend fun changePassword(oldPass: String, newPass: String): Result<Unit> {
        val uid = _currentUser.value?.id ?: authService?.currentUserId ?: return Result.failure(IllegalStateException("İstifadəçi tapılmadı."))
        val email = _currentUser.value?.email ?: authService?.currentUser?.email ?: ""
        if (newPass.length < 6) {
            return Result.failure(IllegalArgumentException("Yeni şifrə ən azı 6 simvoldan ibarət olmalıdır."))
        }

        val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
        val fbUser = auth.currentUser
        if (fbUser != null && email.isNotBlank()) {
            try {
                val credential = com.google.firebase.auth.EmailAuthProvider.getCredential(email, oldPass)
                fbUser.reauthenticate(credential).await()
                fbUser.updatePassword(newPass).await()
            } catch (e: Exception) {
                return Result.failure(Exception(e.localizedMessage ?: "Cari şifrə yanlışdır və ya şifrə yenilənmədi."))
            }
        }

        authService?.updateUserPasswordInFirestore(uid, newPass)
        loginHistoryService?.recordLoginEvent(
            userId = uid,
            deviceName = DeviceSessionService.getDeviceDisplayName(),
            status = "Şifrə uğurla yeniləndi",
            eventType = "PASSWORD_CHANGED"
        )
        return Result.success(Unit)
    }

    suspend fun revokeDeviceSession(sessionId: String): Result<Unit> {
        val uid = _currentUser.value?.id ?: authService?.currentUserId ?: return Result.failure(IllegalStateException("İstifadəçi tapılmadı."))
        val res = sessionService?.revokeSession(uid, sessionId) ?: Result.success(Unit)
        if (res.isSuccess) {
            _activeDeviceSessions.value = _activeDeviceSessions.value.filter { it.sessionId != sessionId }
        }
        return res
    }

    suspend fun revokeAllOtherSessions(): Result<Int> {
        val uid = _currentUser.value?.id ?: authService?.currentUserId ?: return Result.failure(IllegalStateException("İstifadəçi tapılmadı."))
        val currentSessionId = securityManager?.getDeviceSessionId() ?: ""
        val res = sessionService?.revokeAllOtherSessions(uid, currentSessionId) ?: Result.success(0)
        if (res.isSuccess) {
            _activeDeviceSessions.value = _activeDeviceSessions.value.filter { it.sessionId == currentSessionId }
        }
        return res
    }

    suspend fun logoutAllDevices(): Result<Unit> {
        val uid = _currentUser.value?.id ?: authService?.currentUserId ?: return Result.failure(IllegalStateException("İstifadəçi tapılmadı."))
        sessionService?.revokeAllSessions(uid)
        securityManager?.removePin()
        securityManager?.setBiometricEnabled(false)
        loginHistoryService?.recordLoginEvent(
            userId = uid,
            deviceName = DeviceSessionService.getDeviceDisplayName(),
            status = "Bütün cihazlardan çıxış",
            eventType = "LOGOUT_ALL"
        )
        signOut()
        return Result.success(Unit)
    }

    suspend fun verifyPasswordAndResetPin(password: String): Result<Unit> {
        val email = _currentUser.value?.email ?: authService?.currentUser?.email ?: ""
        if (email.isBlank()) {
            securityManager?.removePin()
            securityManager?.resetLockout()
            return Result.success(Unit)
        }
        return try {
            val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
            val fbUser = auth.currentUser
            if (fbUser != null) {
                val credential = com.google.firebase.auth.EmailAuthProvider.getCredential(email, password)
                fbUser.reauthenticate(credential).await()
            }
            securityManager?.removePin()
            securityManager?.resetLockout()
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(Exception("Daxil edilən hesab şifrəsi yanlışdır."))
        }
    }

    suspend fun logAdminAction(action: String, targetUserId: String? = null, details: String = "") {
        val adminId = _currentUser.value?.id ?: authService?.currentUserId ?: "admin"
        val adminEmail = _currentUser.value?.email ?: authService?.currentUser?.email ?: "admin@bestgroup.az"
        adminAuditService?.logAction(adminId, adminEmail, action, targetUserId, details)
    }

    // --- Order Operations ---

    suspend fun createOrder(
        serviceType: ServiceType,
        topic: String,
        scopeDescription: String,
        university: String,
        faculty: String,
        academicLevel: String,
        language: String,
        pageCount: Int,
        deadline: String,
        priority: OrderPriority,
        formattingStandard: String,
        specialNotes: String,
        files: List<OrderAttachedFile> = emptyList(),
        serviceId: String = "",
        serviceName: String = "",
        serviceCatalogItem: ServiceCatalogItem? = null,
        isAakVerification: Boolean = false
    ): Order {
        val currentUid = authService?.currentUserId ?: _currentUser.value?.id ?: ""
        if (currentUid.isBlank()) {
            throw IllegalStateException("Sifariş yaratmaq üçün zəhmət olmasa daxil olun.")
        }

        com.example.services.firebase.FirestoreOrderService.validateDeadlineNotInPast(deadline)

        val resolvedServiceItem = serviceCatalogItem
            ?: _catalogServices.value.find { it.serviceId == serviceId }
            ?: _catalogServices.value.find { it.serviceId.equals(serviceType.name, ignoreCase = true) }

        if (resolvedServiceItem != null && !resolvedServiceItem.active) {
            throw IllegalStateException("Seçilmiş xidmət hazırda aktiv deyil.")
        }

        val custName = _currentUser.value?.fullName ?: "İstifadəçi"
        val custPhone = _currentUser.value?.phone ?: ""
        val custEmail = _currentUser.value?.email ?: ""

        val createdOrder = if (orderService != null) {
            orderService.createOrder(
                userId = currentUid,
                serviceId = serviceId.ifBlank { resolvedServiceItem?.serviceId ?: serviceType.name.lowercase() },
                serviceName = serviceName.ifBlank { resolvedServiceItem?.nameAz ?: serviceType.name },
                serviceType = serviceType,
                topic = topic,
                scopeDescription = scopeDescription,
                university = university,
                faculty = faculty,
                academicLevel = academicLevel,
                language = language,
                pageCount = pageCount,
                deadline = deadline,
                priority = priority,
                formattingStandard = formattingStandard,
                specialNotes = specialNotes,
                files = files,
                serviceCatalogItem = resolvedServiceItem,
                customerName = custName,
                customerPhone = custPhone,
                customerEmail = custEmail,
                isAakVerification = isAakVerification
            )
        } else {
            val dateFmt = SimpleDateFormat("dd MMMM yyyy", Locale("az"))
            val now = dateFmt.format(Date())
            val orderNum = "#BG-${SimpleDateFormat("yyyy", Locale.US).format(Date())}-${(1000..9999).random()}"
            val calculatedPrice = when {
                resolvedServiceItem != null -> {
                    when {
                        resolvedServiceItem.priceType.equals("quote", ignoreCase = true) -> 0
                        resolvedServiceItem.unit.equals("page", ignoreCase = true) || resolvedServiceItem.priceUnit.equals("page", ignoreCase = true) -> {
                            val total = resolvedServiceItem.startingPriceAzn * (if (pageCount > 0) pageCount else 1)
                            Math.max(1, Math.round(total).toInt())
                        }
                        else -> resolvedServiceItem.startingPriceAzn.toInt()
                    }
                }
                serviceType == ServiceType.INDEPENDENT_WORK || serviceType == ServiceType.REPORT || serviceType == ServiceType.ESSAY -> {
                    Math.max(1, Math.round(0.50 * (if (pageCount > 0) pageCount else 1)).toInt())
                }
                else -> serviceType.startingPriceAzn
            }
            Order(
                id = "ord_${UUID.randomUUID()}",
                orderNumber = orderNum,
                userId = currentUid,
                serviceId = serviceId.ifBlank { resolvedServiceItem?.serviceId ?: serviceType.name.lowercase() },
                serviceName = serviceName.ifBlank { resolvedServiceItem?.nameAz ?: serviceType.name },
                serviceType = serviceType,
                topic = topic,
                scopeDescription = scopeDescription,
                university = university,
                faculty = faculty,
                academicLevel = academicLevel,
                language = language,
                pageCount = pageCount,
                deadline = deadline,
                priority = priority,
                formattingStandard = formattingStandard,
                specialNotes = specialNotes,
                additionalNotes = specialNotes,
                status = OrderStatus.PENDING,
                progressPercent = 15,
                createdAt = now,
                updatedAt = now,
                files = files,
                statusHistory = listOf(
                    OrderStatusHistoryItem(OrderStatus.PENDING, "$now, 10:00", "Sifariş qəbul edildi və nəzərdən keçirilməyə göndərildi.", "Sistem")
                ),
                estimatedPriceAzn = calculatedPrice,
                customerName = custName,
                customerPhone = custPhone,
                customerEmail = custEmail,
                isAakVerification = isAakVerification
            )
        }

        _orders.value = listOf(createdOrder) + _orders.value.filter { it.id != createdOrder.id }

        // 1. Notification for customer only
        addNotification(
            NotificationItem(
                id = "notif_${UUID.randomUUID()}",
                title = "Sifarişiniz qeydə alındı (${createdOrder.orderNumber})",
                body = "'${createdOrder.topic}' mövzulu sifarişiniz qəbul edildi. Tezliklə kurator sizinlə əlaqə quracaq.",
                category = NotificationCategory.ORDERS,
                timestamp = "İndicə",
                targetOrderId = createdOrder.id,
                forAdmin = false,
                targetUserId = currentUid
            )
        )

        // 2. Notification for admin only (avoids cluttering customer's inbox and gives admin prompt notice)
        addNotification(
            NotificationItem(
                id = "notif_admin_${UUID.randomUUID()}",
                title = "Yeni sifariş daxil oldu (${createdOrder.orderNumber})",
                body = "Müştəri: ${custName.ifBlank { "İstifadəçi" }} | Mövzu: '${createdOrder.topic}'",
                category = NotificationCategory.ORDERS,
                timestamp = "İndicə",
                targetOrderId = createdOrder.id,
                forAdmin = true
            )
        )

        return createdOrder
    }

    suspend fun uploadOrderFiles(
        orderId: String,
        files: List<OrderAttachedFile>,
        onProgress: ((fileId: String, progress: Float) -> Unit)? = null
    ): List<OrderAttachedFile> {
        val currentUid = _currentUser.value?.id ?: authService?.currentUserId ?: "guest"
        val updatedFiles = mutableListOf<OrderAttachedFile>()

        for (file in files) {
            if (file.localUri != null && storageService != null) {
                try {
                    val uploaded = storageService.uploadOrderFileWithUri(
                        userId = currentUid,
                        orderId = orderId,
                        uri = android.net.Uri.parse(file.localUri),
                        originalFileName = file.name,
                        sizeBytes = file.sizeBytes,
                        mimeType = file.mimeType,
                        fileId = file.id,
                        onProgress = { p -> onProgress?.invoke(file.id, p) }
                    )
                    updatedFiles.add(uploaded)
                } catch (e: Exception) {
                    updatedFiles.add(
                        file.copy(
                            state = FileUploadState.FAILED,
                            progress = 0f,
                            errorMessage = FirebaseStorageService.mapStorageError(e)
                        )
                    )
                }
            } else if (file.localUri != null && storageService == null) {
                val ext = file.extension.ifBlank { FirebaseStorageService.extractExtension(file.name) }
                updatedFiles.add(
                    file.copy(
                        state = FileUploadState.UPLOADED,
                        progress = 1.0f,
                        storagePath = "users/$currentUid/orders/$orderId/files/${file.id}.$ext"
                    )
                )
            } else {
                updatedFiles.add(file)
            }
        }

        if (orderService != null) {
            try {
                orderService.updateOrderFiles(orderId, updatedFiles)
            } catch (_: Exception) {}
        }

        _orders.value = _orders.value.map { order ->
            if (order.id == orderId) {
                order.copy(files = updatedFiles)
            } else order
        }

        return updatedFiles
    }

    suspend fun retryFileUpload(
        orderId: String,
        fileId: String,
        onProgress: ((progress: Float) -> Unit)? = null
    ): OrderAttachedFile? {
        val currentUid = _currentUser.value?.id ?: authService?.currentUserId ?: "guest"
        val order = _orders.value.find { it.id == orderId } ?: return null
        val targetFile = order.files.find { it.id == fileId } ?: return null

        val updatedFile = if (targetFile.localUri != null && storageService != null) {
            try {
                storageService.uploadOrderFileWithUri(
                    userId = currentUid,
                    orderId = orderId,
                    uri = android.net.Uri.parse(targetFile.localUri),
                    originalFileName = targetFile.name,
                    sizeBytes = targetFile.sizeBytes,
                    mimeType = targetFile.mimeType,
                    fileId = targetFile.id,
                    onProgress = onProgress
                )
            } catch (e: Exception) {
                targetFile.copy(
                    state = FileUploadState.FAILED,
                    errorMessage = FirebaseStorageService.mapStorageError(e)
                )
            }
        } else {
            targetFile.copy(state = FileUploadState.UPLOADED, progress = 1f)
        }

        val newFiles = order.files.map { if (it.id == fileId) updatedFile else it }
        if (orderService != null) {
            try {
                orderService.updateOrderFiles(orderId, newFiles)
            } catch (_: Exception) {}
        }
        _orders.value = _orders.value.map { if (it.id == orderId) it.copy(files = newFiles) else it }
        return updatedFile
    }

    fun cancelFileUpload(fileId: String): Boolean {
        return storageService?.cancelUpload(fileId) ?: false
    }

    suspend fun getFileDownloadUrl(storagePath: String): String? {
        return try {
            storageService?.getFileDownloadUrl(storagePath)
        } catch (_: Exception) {
            null
        }
    }

    suspend fun createCatalogService(service: ServiceCatalogItem) {
        serviceCatalogService?.createService(service)
    }

    suspend fun updateCatalogService(serviceId: String, updates: Map<String, Any>) {
        serviceCatalogService?.updateService(serviceId, updates)
    }

    suspend fun toggleServiceActive(serviceId: String, active: Boolean) {
        serviceCatalogService?.toggleServiceActive(serviceId, active)
    }

    suspend fun updateOrderStatus(orderId: String, newStatus: OrderStatus, note: String, actor: String = "Admin") {
        if (orderService != null) {
            orderService.updateOrderStatus(orderId, newStatus, note, actor)
        }
        val dateFmt = SimpleDateFormat("dd MMMM yyyy, HH:mm", Locale("az"))
        val now = dateFmt.format(Date())
        _orders.value = _orders.value.map { order ->
            if (order.id == orderId) {
                val newHistory = order.statusHistory + OrderStatusHistoryItem(newStatus, now, note, actor)
                val newProgress = when (newStatus) {
                    OrderStatus.PENDING -> 15
                    OrderStatus.ACCEPTED -> 35
                    OrderStatus.IN_PROGRESS -> 70
                    OrderStatus.READY -> 100
                    OrderStatus.CANCELLED -> 0
                }
                order.copy(
                    status = newStatus,
                    progressPercent = newProgress,
                    statusHistory = newHistory,
                    updatedAt = now
                )
            } else order
        }

        val targetOrder = _orders.value.find { it.id == orderId }
        if (targetOrder != null) {
            if (newStatus == OrderStatus.READY) {
                try {
                    val estimatedAmount = (targetOrder.pageCount * 5.0).coerceAtLeast(35.0)
                    clubService.awardOrderCompletionBonus(
                        userId = targetOrder.userId,
                        orderId = targetOrder.id,
                        orderAmountAzn = estimatedAmount
                    )
                } catch (_: Exception) {}
            }
            // Notification for customer only
            addNotification(
                NotificationItem(
                    id = "notif_${UUID.randomUUID()}",
                    title = "Sifarişinizin statusu dəyişdi (${targetOrder.orderNumber})",
                    body = "Yeni status: ${newStatus.name}. $note",
                    category = NotificationCategory.ORDERS,
                    timestamp = "İndicə",
                    targetOrderId = targetOrder.id,
                    forAdmin = false,
                    targetUserId = targetOrder.userId
                )
            )
            // Notification for admin only
            addNotification(
                NotificationItem(
                    id = "notif_admin_${UUID.randomUUID()}",
                    title = "Status yeniləndi (${targetOrder.orderNumber})",
                    body = "Status '${newStatus.name}' olaraq dəyişdirildi. Qeyd: $note",
                    category = NotificationCategory.ORDERS,
                    timestamp = "İndicə",
                    targetOrderId = targetOrder.id,
                    forAdmin = true
                )
            )
        }
    }

    suspend fun updateOrderPriority(orderId: String, newPriority: OrderPriority) {
        if (orderService != null) {
            orderService.updateOrderPriority(orderId, newPriority)
        }
        _orders.value = _orders.value.map { order ->
            if (order.id == orderId) order.copy(priority = newPriority) else order
        }
    }

    suspend fun submitOrderReview(orderId: String, rating: Int, comment: String) {
        if (orderService != null) {
            orderService.submitOrderReview(orderId, rating, comment)
        }
        val dateFmt = SimpleDateFormat("dd MMMM yyyy", Locale("az"))
        val now = dateFmt.format(Date())
        _orders.value = _orders.value.map { order ->
            if (order.id == orderId) {
                order.copy(review = OrderReview(rating, comment, now))
            } else order
        }
    }

    private var activeChatJob: kotlinx.coroutines.Job? = null

    suspend fun getOrCreateConversationForOrder(order: Order): ChatConversation {
        val currentUid = authService?.currentUserId ?: _currentUser.value?.id ?: ""
        if (currentUid.isBlank()) {
            throw IllegalStateException("Söhbətə daxil olmaq üçün zəhmət olmasa sistemə daxil olun.")
        }
        if (order.userId.isNotBlank() && currentUid.isNotBlank() && order.userId != currentUid) {
            throw IllegalStateException("Bu sifarişə və onun söhbətinə giriş icazəniz yoxdur.")
        }

        val convId = FirestoreChatService.deterministicOrderConversationId(order.id)

        if (chatService != null) {
            try {
                val conv = chatService.getOrCreateConversationForOrder(
                    orderId = order.id,
                    orderNumber = order.orderNumber,
                    topic = order.topic,
                    customerId = currentUid,
                    customerName = _currentUser.value?.fullName ?: "Müştəri"
                )
                val existing = _conversations.value.find { it.id == conv.id }
                if (existing == null) {
                    _conversations.value = listOf(conv) + _conversations.value
                } else {
                    _conversations.value = _conversations.value.map { if (it.id == conv.id) conv else it }
                }
                return conv
            } catch (_: Exception) {
                // fall through to local fallback on network issue
            }
        }

        val existing = _conversations.value.find { it.id == convId }
        if (existing != null) return existing

        val newConv = ChatConversation(
            id = convId,
            customerId = currentUid,
            orderId = order.id,
            title = "${order.orderNumber} Kuratorluğu",
            lastMessage = "",
            lastMessageAt = "İndicə",
            unreadForCustomer = 0,
            unreadForStaff = 0,
            curatorName = "Akademik Şura Kuratoru",
            curatorRole = "Elmi Məsləhətçi",
            isOnline = true
        )
        _conversations.value = listOf(newConv) + _conversations.value
        return newConv
    }

    suspend fun getOrCreateGeneralSupportConversation(
        targetCustomerId: String? = null,
        targetCustomerName: String? = null
    ): ChatConversation {
        val resolvedCustomerId = targetCustomerId?.ifBlank { null }
            ?: authService?.currentUserId
            ?: _currentUser.value?.id
            ?: ""
        if (resolvedCustomerId.isBlank()) {
            throw IllegalStateException("Müştəri xidmətləri ilə əlaqə saxlamaq üçün zəhmət olmasa sistemə daxil olun.")
        }
        val resolvedName = targetCustomerName?.ifBlank { null }
            ?: (if (resolvedCustomerId == _currentUser.value?.id) _currentUser.value?.fullName else null)
            ?: "Müştəri"

        val convId = FirestoreChatService.deterministicSupportConversationId(resolvedCustomerId)

        if (chatService != null) {
            try {
                val conv = chatService.getOrCreateSupportConversation(
                    customerId = resolvedCustomerId,
                    customerName = resolvedName
                )
                val existing = _conversations.value.find { it.id == conv.id }
                if (existing == null) {
                    _conversations.value = listOf(conv) + _conversations.value
                } else {
                    _conversations.value = _conversations.value.map { if (it.id == conv.id) conv else it }
                }
                return conv
            } catch (_: Exception) {
                // fall through to local fallback on network issue
            }
        }

        val existing = _conversations.value.find { it.id == convId }
        if (existing != null) return existing

        val newConv = ChatConversation(
            id = convId,
            customerId = resolvedCustomerId,
            orderId = null,
            title = if (targetCustomerId != null) resolvedName else "BestGroup.az Müştəri Xidmətləri",
            lastMessage = "",
            lastMessageAt = "İndicə",
            unreadForCustomer = 0,
            unreadForStaff = 0,
            curatorName = "Baş Admin (Müştəri Xidmətləri)",
            curatorRole = "Müştəri Xidmətləri",
            isOnline = true
        )
        _conversations.value = listOf(newConv) + _conversations.value
        return newConv
    }

    fun listenToConversationMessages(conversationId: String, scope: CoroutineScope) {
        activeChatJob?.cancel()
        if (conversationId.isBlank()) return

        if (chatService != null) {
            activeChatJob = scope.launch {
                chatService.getMessagesFlow(conversationId).collect { remoteMsgs ->
                    val updated = _messages.value.toMutableMap()
                    updated[conversationId] = remoteMsgs
                    _messages.value = updated
                }
            }
        }
    }

    private fun createChatConversationForOrder(order: Order) {
        val currentUid = authService?.currentUserId ?: _currentUser.value?.id ?: ""
        val convId = FirestoreChatService.deterministicOrderConversationId(order.id)
        val existing = _conversations.value.find { it.id == convId }
        if (existing != null) return

        val newConv = ChatConversation(
            id = convId,
            customerId = currentUid,
            orderId = order.id,
            title = "${order.orderNumber} Kuratorluğu",
            curatorName = "Akademik Şura Kuratoru",
            curatorRole = "Elmi Məsləhətçi",
            lastMessage = "",
            lastMessageAt = "İndicə",
            unreadForCustomer = 0,
            unreadForStaff = 0,
            isOnline = true
        )
        _conversations.value = listOf(newConv) + _conversations.value
    }

    suspend fun sendMessage(conversationId: String, text: String, attachedFileName: String? = null): ChatMessage {
        val currentUid = _currentUser.value?.id ?: authService?.currentUserId ?: ""
        if (currentUid.isBlank()) {
            throw IllegalStateException("Mesaj göndərmək üçün sistemə daxil olun.")
        }
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Boş mesaj göndərilə bilməz.")
        }

        val sender = _currentUser.value?.fullName ?: "İstifadəçi"
        val isStaff = _currentUser.value?.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR) ||
                      FirebaseAuthService.isSuperAdminEmail(_currentUser.value?.email) ||
                      FirebaseAuthService.isSuperAdminEmail(authService?.currentUser?.email)
        val role = if (isStaff) "staff" else "customer"

        val userAvatar = _currentUser.value?.avatarUrl

        val sentMessage = if (chatService != null) {
            chatService.sendMessage(
                conversationId = conversationId,
                senderId = currentUid,
                senderName = sender,
                senderRole = role,
                text = trimmed,
                attachedFileName = attachedFileName,
                senderAvatar = userAvatar
            )
        } else {
            val dateFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
            val now = dateFmt.format(Date())
            ChatMessage(
                id = "m_${UUID.randomUUID()}",
                conversationId = conversationId,
                senderId = currentUid,
                senderRole = role,
                senderName = sender,
                isFromUser = !isStaff,
                text = trimmed,
                timestamp = now,
                isRead = false,
                status = MessageDeliveryStatus.SENT,
                attachedFileName = attachedFileName,
                senderAvatar = userAvatar
            )
        }

        val updatedMap = _messages.value.toMutableMap()
        val currentList = updatedMap[conversationId] ?: emptyList()
        if (currentList.none { it.id == sentMessage.id }) {
            updatedMap[conversationId] = currentList + sentMessage
            _messages.value = updatedMap
        }

        _conversations.value = _conversations.value.map { conv ->
            if (conv.id == conversationId) {
                conv.copy(lastMessage = trimmed, lastMessageAt = sentMessage.timestamp)
            } else conv
        }

        if (!isStaff) {
            val convTitle = _conversations.value.find { it.id == conversationId }?.title ?: "Müştəri Xidmətləri"
            addNotification(
                NotificationItem(
                    id = "notif_msg_${UUID.randomUUID()}",
                    title = "Yeni müştəri mesajı: $sender",
                    body = "$convTitle: $trimmed",
                    category = NotificationCategory.MESSAGES,
                    timestamp = "İndicə",
                    targetChatId = conversationId,
                    forAdmin = true
                )
            )
        }

        return sentMessage
    }

    suspend fun markConversationAsRead(conversationId: String) {
        val isStaff = _currentUser.value?.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR) ||
                      FirebaseAuthService.isSuperAdminEmail(_currentUser.value?.email) ||
                      FirebaseAuthService.isSuperAdminEmail(authService?.currentUser?.email)
        if (chatService != null) {
            try {
                chatService.markConversationAsRead(conversationId, isStaff)
            } catch (_: Exception) {}
        }
        _conversations.value = _conversations.value.map { conv ->
            if (conv.id == conversationId) {
                if (isStaff) {
                    conv.copy(unreadForStaff = 0, unreadCount = 0)
                } else {
                    conv.copy(unreadForCustomer = 0, unreadCount = 0)
                }
            } else conv
        }
        // Mark messages as read in memory immediately
        val msgs = _messages.value[conversationId]
        if (!msgs.isNullOrEmpty()) {
            val updatedMap = _messages.value.toMutableMap()
            updatedMap[conversationId] = msgs.map { it.copy(isRead = true, status = MessageDeliveryStatus.READ) }
            _messages.value = updatedMap
        }
    }

    fun markNotificationAsRead(id: String) {
        val updated = _readNotificationIds.value + id
        _readNotificationIds.value = updated
        sharedPrefs?.edit()?.putStringSet("read_notification_ids", updated)?.apply()
        _notifications.value = _notifications.value.map {
            if (it.id == id) it.copy(isRead = true) else it
        }
    }

    fun markAllNotificationsAsRead() {
        val allIds = _notifications.value.map { it.id }.toSet()
        val updated = _readNotificationIds.value + allIds
        _readNotificationIds.value = updated
        sharedPrefs?.edit()?.putStringSet("read_notification_ids", updated)?.apply()
        _notifications.value = _notifications.value.map { it.copy(isRead = true) }
    }

    fun addNotification(item: NotificationItem) {
        val isReadPersisted = _readNotificationIds.value.contains(item.id) || item.isRead
        val finalItem = item.copy(isRead = isReadPersisted)
        _notifications.value = listOf(finalItem) + _notifications.value.filter { it.id != item.id }
    }

    // --- Story Methods ---

    private fun compressImageToDataUrl(bytes: ByteArray, maxWidth: Int = 512, maxHeight: Int = 512, quality: Int = 85): String {
        return try {
            val original = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (original != null) {
                val width = original.width
                val height = original.height
                val ratio = minOf(maxWidth.toFloat() / width, maxHeight.toFloat() / height, 1.0f)
                val targetWidth = (width * ratio).toInt().coerceAtLeast(1)
                val targetHeight = (height * ratio).toInt().coerceAtLeast(1)
                val scaled = if (ratio < 1.0f) {
                    android.graphics.Bitmap.createScaledBitmap(original, targetWidth, targetHeight, true)
                } else original

                val baos = java.io.ByteArrayOutputStream()
                scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, baos)
                val compressedBytes = baos.toByteArray()
                "data:image/jpeg;base64," + android.util.Base64.encodeToString(compressedBytes, android.util.Base64.NO_WRAP)
            } else {
                "data:image/jpeg;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            }
        } catch (_: Exception) {
            "data:image/jpeg;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        }
    }

    suspend fun publishStory(mediaBytes: ByteArray, caption: String, mimeType: String = "image/jpeg"): Result<StoryItem> {
        val user = _currentUser.value ?: return Result.failure(IllegalStateException("Yalnız təsdiqlənmiş istifadəçi story paylaşa bilər."))
        val isStaff = user.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR) ||
                      FirebaseAuthService.isSuperAdminEmail(user.email)
        if (!isStaff) {
            return Result.failure(IllegalStateException("Yalnız idarə heyəti və adminlər story paylaşa bilər."))
        }

        val mediaUrl = if (storageService != null) {
            try {
                storageService.uploadStoryMedia(user.id, mediaBytes, mimeType)
            } catch (_: Exception) {
                compressImageToDataUrl(mediaBytes, maxWidth = 800, maxHeight = 1200, quality = 80)
            }
        } else {
            compressImageToDataUrl(mediaBytes, maxWidth = 800, maxHeight = 1200, quality = 80)
        }

        val storyId = "story_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        val now = System.currentTimeMillis()
        val expiresAt = now + (24 * 60 * 60 * 1000L) // 24 hours

        val storyItem = StoryItem(
            id = storyId,
            createdBy = user.id,
            creatorName = user.fullName.ifBlank { "BestGroup.az Admin" },
            mediaUrl = mediaUrl,
            mediaType = if (mimeType.contains("video", ignoreCase = true) || mimeType.contains("mp4", ignoreCase = true)) "VIDEO" else "IMAGE",
            caption = caption.trim(),
            createdAtMillis = now,
            expiresAtMillis = expiresAt,
            isActive = true,
            viewedUserIds = emptyList()
        )

        if (storyService != null) {
            try {
                storyService.publishStory(storyItem)
            } catch (e: Exception) {
                return Result.failure(e)
            }
        }

        _stories.value = listOf(storyItem) + _stories.value.filter { it.id != storyId }
        return Result.success(storyItem)
    }

    suspend fun markStoryViewed(storyId: String) {
        val uid = _currentUser.value?.id ?: authService?.currentUserId ?: return
        if (storyService != null) {
            try {
                storyService.markStoryViewed(storyId, uid)
            } catch (_: Exception) {}
        }
        _stories.value = _stories.value.map { story ->
            if (story.id == storyId && uid !in story.viewedUserIds) {
                story.copy(viewedUserIds = story.viewedUserIds + uid)
            } else story
        }
    }

    suspend fun deleteStory(storyId: String): Result<Unit> {
        val user = _currentUser.value ?: return Result.failure(IllegalStateException("İstifadəçi təsdiqlənməyib."))
        val isStaff = user.role in listOf(UserRole.ADMIN, UserRole.MANAGER, UserRole.OPERATOR) ||
                      FirebaseAuthService.isSuperAdminEmail(user.email)
        if (!isStaff) {
            return Result.failure(IllegalStateException("Yalnız idarə heyəti story-ni silə bilər."))
        }

        if (storyService != null) {
            try {
                storyService.deleteStory(storyId)
            } catch (e: Exception) {
                return Result.failure(e)
            }
        }
        _stories.value = _stories.value.filter { it.id != storyId }
        return Result.success(Unit)
    }

    // --- Presence & Profile Photo Methods ---

    suspend fun updateUserPresence(isOnline: Boolean) {
        val uid = _currentUser.value?.id ?: authService?.currentUserId ?: return
        val now = System.currentTimeMillis()
        if (authService != null) {
            try {
                authService.updateUserPresence(uid, isOnline)
            } catch (_: Exception) {}
        }
        _currentUser.value = _currentUser.value?.copy(
            isOnline = isOnline,
            lastActiveAtMillis = now
        )
        _allRegisteredUsers.value = _allRegisteredUsers.value.map {
            if (it.id == uid) it.copy(isOnline = isOnline, lastActiveAtMillis = now) else it
        }
    }

    suspend fun uploadProfilePhoto(bytes: ByteArray, mimeType: String = "image/jpeg"): Result<String> {
        val user = _currentUser.value ?: return Result.failure(IllegalStateException("Zəhmət olmasa profil şəkli yükləmək üçün daxil olun."))
        val uid = user.id

        val downloadUrl = try {
            if (storageService != null) {
                storageService.uploadProfileImage(uid, bytes, mimeType)
            } else {
                compressImageToDataUrl(bytes, maxWidth = 400, maxHeight = 400, quality = 82)
            }
        } catch (_: Exception) {
            compressImageToDataUrl(bytes, maxWidth = 400, maxHeight = 400, quality = 82)
        }

        // Update auth service and user profile in Firestore
        authService?.updateProfilePhoto(uid, downloadUrl)

        _currentUser.value = _currentUser.value?.copy(avatarUrl = downloadUrl)
        
        // Sync to all collections so admin and other users immediately see the new profile photo
        _adminCustomers.value = _adminCustomers.value.map { c ->
            if (c.id == uid) c.copy(avatarUrl = downloadUrl) else c
        }
        _allRegisteredUsers.value = _allRegisteredUsers.value.map { u ->
            if (u.id == uid) u.copy(avatarUrl = downloadUrl) else u
        }
        _conversations.value = _conversations.value.map { conv ->
            if (conv.customerId == uid) conv.copy(customerAvatar = downloadUrl) else conv
        }
        try {
            chatService?.updateConversationCustomerAvatar(uid, downloadUrl)
        } catch (_: Exception) {}

        try {
            sharedPrefs?.edit()?.putString("user_avatar_url", downloadUrl)?.apply()
        } catch (_: Exception) {}
        return Result.success(downloadUrl)
    }

    companion object {
        fun getDefaultCatalogServices(): List<ServiceCatalogItem> {
            return listOf(
                ServiceCatalogItem(
                    serviceId = "independent_work",
                    nameAz = "Sərbəst iş / Referat / Esse",
                    nameEn = "Independent Work / Report / Essay",
                    nameRu = "Самостоятельная работа / Реферат / Эссе",
                    descriptionAz = "Tələbə və magistrantlar üçün mövzu üzrə fərdi tapşırıq, referat və esselərin peşəkar standartlara uyğun yazılması.",
                    descriptionEn = "Individual academic assignments, reports and essays written according to strict university standards.",
                    descriptionRu = "Подготовка самостоятельных работ, рефератов и эссе по стандартам высших учебных заведений.",
                    startingPriceAzn = 0.50,
                    maxPriceAzn = 0.0,
                    basePrice = 0.50,
                    priceType = "starting_from",
                    unit = "page",
                    priceUnit = "page",
                    currency = "AZN",
                    estimatedDuration = "1-3 gün",
                    active = true,
                    icon = "assignment",
                    sortOrder = 1
                ),
                ServiceCatalogItem(
                    serviceId = "presentation",
                    nameAz = "Təqdimat / Slayd",
                    nameEn = "Presentation / Slides",
                    nameRu = "Презентация / Слайды",
                    descriptionAz = "PowerPoint və Canva ilə müasir vizual dizayn, infoqrafika və aydın struktura malik akademik və biznes təqdimatları.",
                    descriptionEn = "High-impact visual presentations designed with infographics and structured delivery in PowerPoint/Canva.",
                    descriptionRu = "Профессионально оформленные слайды и презентации в PowerPoint/Canva с инфографикой.",
                    startingPriceAzn = 20.0,
                    maxPriceAzn = 0.0,
                    basePrice = 20.0,
                    priceType = "starting_from",
                    unit = "project",
                    priceUnit = "project",
                    currency = "AZN",
                    estimatedDuration = "1-2 gün",
                    active = true,
                    icon = "slideshow",
                    sortOrder = 2
                ),
                ServiceCatalogItem(
                    serviceId = "course_work",
                    nameAz = "Kurs işi",
                    nameEn = "Coursework",
                    nameRu = "Курсовая работа",
                    descriptionAz = "İxtisas fənləri üzrə nəzəri, təhlili və praktiki bölmələrdən ibarət yüksək keyfiyyətli akademik kurs işləri.",
                    descriptionEn = "Comprehensive academic coursework covering theoretical frameworks, applied research and literature review.",
                    descriptionRu = "Курсовые проекты по специальности с теоретической, практической и расчетной частями.",
                    startingPriceAzn = 30.0,
                    maxPriceAzn = 0.0,
                    basePrice = 30.0,
                    priceType = "starting_from",
                    unit = "project",
                    priceUnit = "project",
                    currency = "AZN",
                    estimatedDuration = "5-10 gün",
                    active = true,
                    icon = "menu_book",
                    sortOrder = 3
                ),
                ServiceCatalogItem(
                    serviceId = "project_work",
                    nameAz = "Layihə işi",
                    nameEn = "Project Work",
                    nameRu = "Проектная работа",
                    descriptionAz = "Mühəndislik, biznes, İT və iqtisadiyyat sahələrində tətbiqi layihələrin və keys araşdırmalarının hazırlanması.",
                    descriptionEn = "Practical projects, technical reports and case studies for engineering, IT, management and economics.",
                    descriptionRu = "Прикладные учебные и инженерные проекты, кейс-стади и практические отчеты.",
                    startingPriceAzn = 30.0,
                    maxPriceAzn = 0.0,
                    basePrice = 30.0,
                    priceType = "starting_from",
                    unit = "project",
                    priceUnit = "project",
                    currency = "AZN",
                    estimatedDuration = "5-12 gün",
                    active = true,
                    icon = "work",
                    sortOrder = 4
                ),
                ServiceCatalogItem(
                    serviceId = "article",
                    nameAz = "Elmi məqalə",
                    nameEn = "Scientific Article",
                    nameRu = "Научная статья",
                    descriptionAz = "Yerli və beynəlxalq indeksli jurnalların (Scopus, Web of Science, AAK) tələblərinə uyğun elmi məqalələrin tərtibi.",
                    descriptionEn = "Academic articles structured and referenced for indexed peer-reviewed scientific journals.",
                    descriptionRu = "Научные статьи для публикации в рецензируемых и индексируемых журналах ВАК и Scopus.",
                    startingPriceAzn = 25.0,
                    maxPriceAzn = 0.0,
                    basePrice = 25.0,
                    priceType = "starting_from",
                    unit = "project",
                    priceUnit = "project",
                    currency = "AZN",
                    estimatedDuration = "7-15 gün",
                    active = true,
                    icon = "article",
                    sortOrder = 5
                ),
                ServiceCatalogItem(
                    serviceId = "statistical_analysis",
                    nameAz = "Statistik analiz",
                    nameEn = "Statistical Analysis",
                    nameRu = "Статистический анализ",
                    descriptionAz = "SPSS, R, Python və Excel vasitəsilə empirik məlumatların emalı, hipotez sınaqları və reqressiya analizləri.",
                    descriptionEn = "Empirical data processing, correlation/regression modeling and hypothesis testing in SPSS, R, Python.",
                    descriptionRu = "Обработка статистических данных, корреляционный и регрессионный анализ в SPSS, R, Python.",
                    startingPriceAzn = 15.0,
                    maxPriceAzn = 0.0,
                    basePrice = 15.0,
                    priceType = "starting_from",
                    unit = "project",
                    priceUnit = "project",
                    currency = "AZN",
                    estimatedDuration = "3-7 gün",
                    active = true,
                    icon = "analytics",
                    sortOrder = 6
                ),
                ServiceCatalogItem(
                    serviceId = "editing",
                    nameAz = "Redaktə / Korrektə",
                    nameEn = "Editing / Proofreading",
                    nameRu = "Редактирование / Корректура",
                    descriptionAz = "Qrammatik, üslub, leksik və durğu işarələri xətalarının düzəldilməsi və mətnin akademik səliqəyə salınması.",
                    descriptionEn = "Professional copyediting and proofreading for academic style, grammar, syntax and punctuation.",
                    descriptionRu = "Вычитка и исправление грамматических, пунктуационных и стилистических ошибок.",
                    startingPriceAzn = 15.0,
                    maxPriceAzn = 0.0,
                    basePrice = 15.0,
                    priceType = "starting_from",
                    unit = "project",
                    priceUnit = "project",
                    currency = "AZN",
                    estimatedDuration = "1-3 gün",
                    active = true,
                    icon = "spellcheck",
                    sortOrder = 7
                ),
                ServiceCatalogItem(
                    serviceId = "formatting",
                    nameAz = "Formatlaşdırma",
                    nameEn = "Formatting",
                    nameRu = "Форматирование",
                    descriptionAz = "APA, MLA, Harvard, IEEE və GOST standartlarına əsasən şrift, paraqraf, cədvəl və ədəbiyyat siyahısı tərtibatı.",
                    descriptionEn = "Standard formatting for citations, bibliography, typography and margins in APA, MLA, Harvard, IEEE.",
                    descriptionRu = "Оформление списков литературы, таблиц и структуры текста по стандартам APA, MLA, ГОСТ.",
                    startingPriceAzn = 15.0,
                    maxPriceAzn = 0.0,
                    basePrice = 15.0,
                    priceType = "starting_from",
                    unit = "project",
                    priceUnit = "project",
                    currency = "AZN",
                    estimatedDuration = "1-2 gün",
                    active = true,
                    icon = "format_shapes",
                    sortOrder = 8
                ),
                ServiceCatalogItem(
                    serviceId = "diploma",
                    nameAz = "Diplom işi",
                    nameEn = "Bachelor's Thesis (Diploma)",
                    nameRu = "Дипломная работа (Бакалавриат)",
                    descriptionAz = "Bakalavr pilləsi üzrə metodiki göstərişlərə uyğun, 0% plagiat zəmanəti və elmi əsaslandırma ilə diplom işi.",
                    descriptionEn = "Bachelor's degree thesis compliant with university guidelines and complete originality guarantee.",
                    descriptionRu = "Написание бакалаврской дипломной работы по методическим указаниям с защитой от плагиата.",
                    startingPriceAzn = 400.0,
                    maxPriceAzn = 500.0,
                    basePrice = 400.0,
                    priceType = "range",
                    unit = "project",
                    priceUnit = "project",
                    currency = "AZN",
                    estimatedDuration = "15-25 gün",
                    active = true,
                    icon = "school",
                    sortOrder = 9
                ),
                ServiceCatalogItem(
                    serviceId = "master",
                    nameAz = "Magistr dissertasiyası",
                    nameEn = "Master's Dissertation",
                    nameRu = "Магистерская диссертация",
                    descriptionAz = "Dərin elmi tədqiqat, beynəlxalq ədəbiyyat icmalı və empirik metodologiyaya əsaslanan dissertasiya işi.",
                    descriptionEn = "Rigorous master's dissertation with in-depth literature review, empirical research and defense support.",
                    descriptionRu = "Магистерская диссертация с фундаментальным анализом литературы и практической базой.",
                    startingPriceAzn = 700.0,
                    maxPriceAzn = 800.0,
                    basePrice = 700.0,
                    priceType = "range",
                    unit = "project",
                    priceUnit = "project",
                    currency = "AZN",
                    estimatedDuration = "25-40 gün",
                    active = true,
                    icon = "psychology",
                    sortOrder = 10
                ),
                ServiceCatalogItem(
                    serviceId = "phd_dissertation",
                    nameAz = "Doktorantura dissertasiyası",
                    nameEn = "PhD Dissertation",
                    nameRu = "Докторская диссертация",
                    descriptionAz = "Doktorantura və dissertantura pillələri üçün fəlsəfə doktoru və elmlər doktoru dissertasiyaları üzrə akademik konsultasiya.",
                    descriptionEn = "Academic consulting and methodology support for PhD doctoral dissertations and research.",
                    descriptionRu = "Научно-консультационная поддержка диссертаций на соискание ученой степени доктора философии (PhD).",
                    startingPriceAzn = 0.0,
                    maxPriceAzn = 0.0,
                    basePrice = 0.0,
                    priceType = "quote",
                    unit = "quote",
                    priceUnit = "quote",
                    currency = "AZN",
                    estimatedDuration = "Fərdi",
                    active = true,
                    icon = "school",
                    sortOrder = 11
                ),
                ServiceCatalogItem(
                    serviceId = "other",
                    nameAz = "Digər",
                    nameEn = "Other Academic Service",
                    nameRu = "Другие услуги",
                    descriptionAz = "Kataloqda qeyd olunmayan digər bütün akademik və tədqiqat sorğuları üçün fərdi qiymətləndirmə.",
                    descriptionEn = "Individual assessment for customized academic and professional service requests.",
                    descriptionRu = "Индивидуальный расчет для нестандартных академических и профессиональных задач.",
                    startingPriceAzn = 0.0,
                    maxPriceAzn = 0.0,
                    basePrice = 0.0,
                    priceType = "quote",
                    unit = "quote",
                    priceUnit = "quote",
                    currency = "AZN",
                    estimatedDuration = "Fərdi",
                    active = true,
                    icon = "more_horiz",
                    sortOrder = 12
                )
            )
        }
    }
}
