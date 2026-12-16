package com.example.services.firebase

import android.content.Context
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage

class FirebaseService(private val context: Context) {

    val auth: FirebaseAuth by lazy {
        FirebaseAuth.getInstance()
    }

    val firestore: FirebaseFirestore by lazy {
        val databaseId = resolveDatabaseId(context)
        val app = FirebaseApp.getInstance()
        FirebaseFirestore.getInstance(app, databaseId)
    }

    val storage: FirebaseStorage by lazy {
        try {
            val app = FirebaseApp.getInstance()
            FirebaseStorage.getInstance(app, STORAGE_BUCKET_URL)
        } catch (_: Exception) {
            try {
                FirebaseStorage.getInstance(STORAGE_BUCKET_URL)
            } catch (_: Exception) {
                FirebaseStorage.getInstance()
            }
        }
    }

    companion object {
        const val FIRESTORE_DATABASE_ID = "ai-studio-android-bestgrou-df5afb10-b34d-40ee-9167-c12ad5121ee5"
        const val STORAGE_BUCKET_URL = "gs://gen-lang-client-0453632710.firebasestorage.app"

        fun resolveDatabaseId(context: Context? = null): String {
            return try {
                val configured = context?.getString(R.string.firestore_database_id)?.trim()
                if (!configured.isNullOrBlank()) configured else FIRESTORE_DATABASE_ID
            } catch (_: Throwable) {
                FIRESTORE_DATABASE_ID
            }
        }

        /**
         * Always returns the named BestGroup Firestore database instance instead of "(default)".
         * Returns null safely in uninitialized unit-test environments.
         */
        fun getNamedFirestore(context: Context? = null): FirebaseFirestore? {
            return try {
                val app = if (context != null && FirebaseApp.getApps(context).isEmpty()) {
                    FirebaseApp.initializeApp(context) ?: return null
                } else {
                    FirebaseApp.getInstance()
                }
                FirebaseFirestore.getInstance(app, resolveDatabaseId(context))
            } catch (_: Throwable) {
                null
            }
        }
    }
}
