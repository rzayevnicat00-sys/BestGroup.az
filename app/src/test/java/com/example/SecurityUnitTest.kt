package com.example

import com.example.model.UserRole
import com.example.repository.BestGroupRepository
import com.example.services.club.GoogleWalletPassService
import com.example.services.firebase.AuthResult
import com.example.services.firebase.FirebaseAuthService
import com.example.services.firebase.FirebaseService
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityUnitTest {

    @Test
    fun namedFirestoreDatabaseIdResolvesToProvisionedDatabase() {
        val dbId = FirebaseService.resolveDatabaseId(null)
        assertEquals(
            "ai-studio-android-bestgrou-df5afb10-b34d-40ee-9167-c12ad5121ee5",
            dbId
        )
    }

    @Test
    fun googleWalletServiceContainsNoEmbeddedPrivateKeyAndRejectsUnauthenticatedRequests() = runTest {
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
            serverBaseUrl = "https://wallet.bestgroup.az"
        )
        assertTrue("Unauthenticated request must fail", result.isFailure)
    }

    @Test
    fun repositoryRejectsLegacyFakeAdminPrefixesAndBackdoorPhoneNumbers() = runTest {
        val repo = BestGroupRepository()

        val fakeAdminRes = repo.signIn("admin@fake.com", "anypass")
        assertTrue(fakeAdminRes is AuthResult.Success)
        assertEquals(UserRole.CUSTOMER, (fakeAdminRes as AuthResult.Success).data.role)

        val fakeStaffRes = repo.signIn("staff@bestgroup-fake.com", "anypass")
        assertTrue(fakeStaffRes is AuthResult.Success)
        assertEquals(UserRole.CUSTOMER, (fakeStaffRes as AuthResult.Success).data.role)

        val fakeManagerRes = repo.signIn("manager@fake.com", "anypass")
        assertTrue(fakeManagerRes is AuthResult.Success)
        assertEquals(UserRole.CUSTOMER, (fakeManagerRes as AuthResult.Success).data.role)

        val backdoorPhoneUser = repo.findUserByPhone("+994500000000")
        assertNull(backdoorPhoneUser)

        assertTrue(FirebaseAuthService.isSuperAdminEmail("rzayevnicat00@gmail.com"))
        assertTrue(FirebaseAuthService.isSuperAdminEmail("elmarmmdov1@gmail.com"))
        assertFalse(FirebaseAuthService.isSuperAdminEmail("attacker@gmail.com"))
    }

    @Test
    fun customerPreviewModeCanOnlyBeActivatedByGenuineStaff() = runTest {
        val repo = BestGroupRepository()

        repo.signIn("student@example.com", "password123")
        repo.setCustomerPreviewMode(true)
        assertFalse(repo.isCustomerPreviewMode.value)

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
    fun noParameterlessFirebaseFirestoreGetInstanceCallsRemainInMainSource() {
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
        assertEquals(
            "Unexpected parameterless FirebaseFirestore.getInstance() calls found: $offenders",
            emptyList<String>(),
            offenders
        )
    }
}
