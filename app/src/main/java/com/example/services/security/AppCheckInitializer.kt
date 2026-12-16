package com.example.services.security

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

/**
 * Configures Firebase App Check early in MainActivity.onCreate() before any Firebase calls.
 * - Debug builds: Installs DebugAppCheckProviderFactory and persists debug token synchronously.
 * - Release builds: Installs RecaptchaAppCheckProviderFactory using the configured reCAPTCHA v3 site key.
 */
object AppCheckInitializer {

    private const val TAG = "AppCheckInitializer"
    private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store"
    private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

    fun configureAppCheck(context: Context, intent: Intent? = null) {
        try {
            val app = if (FirebaseApp.getApps(context).isEmpty()) {
                FirebaseApp.initializeApp(context)
            } else {
                FirebaseApp.getInstance()
            } ?: run {
                Log.w(TAG, "FirebaseApp unavailable; skipping App Check initialization.")
                return
            }

            val firebaseAppCheck = FirebaseAppCheck.getInstance(app)

            if (BuildConfig.DEBUG) {
                val debugToken = resolveDebugToken(context, intent)
                if (!debugToken.isNullOrBlank()) {
                    val prefsName = "$DEBUG_STORE_PREFIX.${app.persistenceKey}"
                    context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                        .edit()
                        .putString(DEBUG_SECRET_KEY, debugToken)
                        .commit()
                }
                firebaseAppCheck.installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
            } else {
                val siteKeyResId = context.resources.getIdentifier(
                    "recaptcha_site_key",
                    "string",
                    context.packageName
                )
                val siteKey = if (siteKeyResId != 0) {
                    context.getString(siteKeyResId).trim()
                } else {
                    ""
                }

                if (siteKey.isNotBlank() && !siteKey.contains("PLACEHOLDER", ignoreCase = true)) {
                    firebaseAppCheck.installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                } else {
                    Log.w(
                        TAG,
                        "Release recaptcha_site_key is not configured in strings.xml; App Check enforcement in production requires a valid reCAPTCHA v3 Enterprise site key."
                    )
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "App Check configuration skipped safely: ${t.message}")
        }
    }

    private fun resolveDebugToken(context: Context, intent: Intent?): String? {
        val fromIntent = intent?.getStringExtra("FIREBASE_APPCHECK_DEBUG_TOKEN")?.trim()
        if (!fromIntent.isNullOrBlank()) return fromIntent

        val fromBuildConfig = runCatching {
            val field = BuildConfig::class.java.getField("FIREBASE_APPCHECK_DEBUG_TOKEN")
            (field.get(null) as? String)?.trim()
        }.getOrNull()
        if (!fromBuildConfig.isNullOrBlank()) return fromBuildConfig

        val resId = context.resources.getIdentifier(
            "firebase_appcheck_debug_token",
            "string",
            context.packageName
        )
        if (resId != 0) {
            val fromRes = context.getString(resId).trim()
            if (fromRes.isNotBlank()) return fromRes
        }
        return null
    }
}
