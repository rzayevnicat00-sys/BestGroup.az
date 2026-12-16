package com.example.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import com.google.firebase.pnv.FirebasePhoneNumberVerification
import kotlinx.coroutines.tasks.await

/**
 * ChatViewModel handles chat-related operations and Firebase Phone Number Verification (PNV).
 */
class ChatViewModel(application: Application) : AndroidViewModel(application) {

    val context: Context?
        get() = getApplication<Application>()

    suspend fun verifyPhoneNumber(activityContext: Context? = null, debugTestToken: String? = null): String {
        val fpnv = FirebasePhoneNumberVerification.getInstance()

        if (com.example.BuildConfig.DEBUG && !debugTestToken.isNullOrBlank()) {
            fpnv.enableTestSession(debugTestToken)
        }

        val targetContext = activityContext ?: context!!
        val response = fpnv.getVerifiedPhoneNumber(targetContext).await()
        return response.getPhoneNumber()
    }
}
