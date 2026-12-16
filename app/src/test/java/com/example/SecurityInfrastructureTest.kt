package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.model.UserRole
import com.example.repository.BestGroupRepository
import com.example.services.club.GoogleWalletPassService
import com.example.services.firebase.AuthResult
import com.example.services.firebase.FirebaseAuthService
import com.example.services.firebase.FirebaseService
import com.example.services.security.AppCheckInitializer
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityInfrastructureTest {

    @Test
    fun `named firestore database id is consistently resolved`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbId = FirebaseService.resolveDatabaseId(context)
        assertEquals(
            "ai-studio-android-bestgrou-df5afb10-b34d-40ee-9167-c12ad5121ee5",
            dbId
        )
    }

    @Test
    fun `google wallet service contains no embedded private key and rejects unauthenticated requests`() = runTest {
        val walletSource = File("src/main/java/com/example/services/club/GoogleWalletPassService.kt")
            .takeIf { it.exists() }
            ?: File("app/src/main/java/com/example/services/club/GoogleWalletPassService.kt")

        assertTrue("GoogleWalletPassService.kt must exist", walletSource.exists())
        val content = walletSource.readText()
        assertFalse("Private key PEM must not be present in Android code", content.contains("BEGIN PRIVATE KEY"))
        assertFalse("RSA private key header must not be present", content.contains("PRIVATE_KEY_PEM"))
        assertFalse("Client-side RSA signing must not be present", content.contains("PKCS8EncodedKeySpec"))

        val result = GoogleWalletPassService.requestWalletPassFromServer(
            customerName = "Test User",
            balance = "5.00 ₼",
            barcode = "8620202611100001",
            serverBaseUrl = "http://insecure.example.com"
        )
        assertTrue("Unauthenticated request must fail", result.isFailure)
    }

    @Test
    fun `app check initializer persists debug token from intent safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:398613232510:android:0000000000000000")
                    .setApiKey("AIzaSyTestApiKeyForRobolectric123456789")
                    .setProjectId("gen-lang-client-0453632710")
                    .build()
            )
        }
        val app = FirebaseApp.getInstance()
        val intent = Intent().apply {
            putExtra("FIREBASE_APPCHECK_DEBUG_TOKEN", "debug-token-merhele-1")
        }

        AppCheckInitializer.configureAppCheck(context, intent)

        val prefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.${app.persistenceKey}",
            Context.MODE_PRIVATE
        )
        assertEquals(
            "debug-token-merhele-1",
            prefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null)
        )
    }

    @Test
    fun `repository rejects legacy fake admin prefixes and backdoor phone numbers`() = runTest {
        val repo = BestGroupRepository()

        // Fake admin/staff/manager/operator prefixes must NOT grant staff role anymore
        val fakeAdminRes = repo.signIn("admin@fake.com", "anypass")
        assertTrue(fakeAdminRes is AuthResult.Success)
        assertEquals(UserRole.CUSTOMER, (fakeAdminRes as AuthResult.Success).data.role)

        val fakeStaffRes = repo.signIn("staff@bestgroup-fake.com", "anypass")
        assertTrue(fakeStaffRes is AuthResult.Success)
        assertEquals(UserRole.CUSTOMER, (fakeStaffRes as AuthResult.Success).data.role)

        // Legacy backdoor admin phone number must return null
        val backdoorPhoneUser = repo.findUserByPhone("+994500000000")
        assertNull(backdoorPhoneUser)

        // Genuine superadmin check strictly recognizes configured superadmin emails only
        assertTrue(FirebaseAuthService.isSuperAdminEmail("rzayevnicat00@gmail.com"))
        assertTrue(FirebaseAuthService.isSuperAdminEmail("elmarmmdov1@gmail.com"))
        assertFalse(FirebaseAuthService.isSuperAdminEmail("attacker@gmail.com"))
    }

    @Test
    fun `customer preview mode can only be activated by genuine staff`() = runTest {
        val repo = BestGroupRepository()

        // Customer cannot activate customer preview mode
        repo.signIn("student@example.com", "password123")
        repo.setCustomerPreviewMode(true)
        assertFalse(repo.isCustomerPreviewMode.value)

        // Staff (verified superadmin in offline repository) CAN toggle preview mode safely
        val adminRes = repo.signIn("rzayevnicat00@gmail.com", "password123")
        assertEquals(UserRole.ADMIN, (adminRes as AuthResult.Success).data.role)
        repo.setCustomerPreviewMode(true)
        assertTrue(repo.isCustomerPreviewMode.value)
        assertEquals(UserRole.ADMIN, repo.currentUser.value?.role)

        repo.setCustomerPreviewMode(false)
        assertFalse(repo.isCustomerPreviewMode.value)
        assertNotNull(repo.currentUser.value)
    }

    @Test
    fun `no parameterless FirebaseFirestore getInstance calls remain in main source`() {
        val mainDir = File("src/main/java").takeIf { it.exists() } ?: File("app/src/main/java")
        assertTrue(mainDir.exists())
        val offenders = mainDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.name != "FirebaseService.kt" }
            .filter { file ->
                Regex("""FirebaseFirestore\.getInstance\(\s*\)""").containsMatchIn(file.readText())
            }
            .map { it.path }
            .toList()
        assertEquals("Unexpected parameterless FirebaseFirestore.getInstance() calls found: $offenders", emptyList<String>(), offenders)
    }
}
