package com.example.services.club

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Real Google Wallet & Digital Pass Service for BestGroup.az Club.
 *
 * SECURITY: No Service Account RSA private keys are ever stored or signed inside the Android app.
 * Signed Save-to-Google-Wallet JWT URLs are issued exclusively by authenticated backend endpoints
 * (Firebase Cloud Function `createGoogleWalletPassUrl` or configured HTTPS `WALLET_SERVER_URL`)
 * using server-verified Club membership data from Firestore.
 */
object GoogleWalletPassService {

    private const val TAG = "GoogleWalletPass"
    const val GOOGLE_WALLET_PACKAGE = "com.google.android.apps.walletnfcrel"
    const val ISSUER_ID = "338800000023224689"
    const val CLASS_ID = "338800000023224689.en_yaxsi_grup_klubu_2026"
    const val ISSUER_EMAIL = "bestgroup-az@gen-lang-client-0453632710.iam.gserviceaccount.com"
    private const val FUNCTIONS_REGION = "us-central1"
    private const val WALLET_CALLABLE_NAME = "createGoogleWalletPassUrl"

    private fun configuredServerUrl(): String? {
        return runCatching {
            val field = BuildConfig::class.java.getField("WALLET_SERVER_URL")
            (field.get(null) as? String)?.trim()?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    /**
     * Requests an official RS256-signed Google Wallet Save URL from the authenticated backend.
     * The server verifies the Firebase Auth ID token and fetches the user's real balance/tier from Firestore.
     */
    suspend fun requestWalletPassFromServer(
        customerName: String = "",
        balance: String = "",
        barcode: String = "",
        tier: String = "Standard",
        referralCode: String = "",
        serverBaseUrl: String? = configuredServerUrl()
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val authUser = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
                ?: return@withContext Result.failure(
                    IllegalStateException("Google Wallet kartı yaratmaq üçün sistemə daxil olmalısınız.")
                )

            val idToken = runCatching { authUser.getIdToken(false).await()?.token }.getOrNull()
                ?: return@withContext Result.failure(
                    IllegalStateException("İstifadəçi sessiyası təsdiqlənmədi. Yenidən daxil olun.")
                )

            val cleanBaseUrl = serverBaseUrl?.trim()?.takeIf { it.isNotBlank() }
            if (cleanBaseUrl != null) {
                val isSecureScheme = cleanBaseUrl.startsWith("https://", ignoreCase = true) ||
                    (BuildConfig.DEBUG && cleanBaseUrl.startsWith("http://", ignoreCase = true))
                if (!isSecureScheme) {
                    return@withContext Result.failure(
                        SecurityException("Təhlükəsiz olmayan server ünvanı bloklandı (yalnız HTTPS tələb olunur).")
                    )
                }

                val endpoint = if (cleanBaseUrl.endsWith("/")) {
                    "${cleanBaseUrl}api/wallet/create-save-url"
                } else {
                    "$cleanBaseUrl/api/wallet/create-save-url"
                }
                val url = URL(endpoint)
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("Authorization", "Bearer $idToken")
                }

                val jsonBody = JSONObject().apply {
                    if (barcode.isNotBlank()) put("barcode", barcode)
                    if (customerName.isNotBlank()) put("customerName", customerName)
                    if (tier.isNotBlank()) put("tier", tier)
                    if (referralCode.isNotBlank()) put("referralCode", referralCode)
                    if (balance.isNotBlank()) put("balance", balance)
                }

                connection.outputStream.use { os ->
                    val input = jsonBody.toString().toByteArray(StandardCharsets.UTF_8)
                    os.write(input, 0, input.size)
                }

                val responseCode = connection.responseCode
                if (responseCode in 200..299) {
                    val responseText = connection.inputStream.bufferedReader().use { it.readText() }
                    val jsonResponse = JSONObject(responseText)
                    val saveUrl = jsonResponse.optString("saveUrl")
                    return@withContext if (saveUrl.startsWith("https://pay.google.com/gp/v/save/")) {
                        Result.success(saveUrl)
                    } else {
                        Result.failure(Exception("Serverdən etibarlı Google Wallet linki alınmadı."))
                    }
                } else {
                    val errorText = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $responseCode"
                    return@withContext Result.failure(Exception("Server xətası ($responseCode): $errorText"))
                }
            }

            // Default secure path: Authenticated Firebase Cloud Function (attaches Auth + App Check automatically)
            val payload = hashMapOf(
                "cardNumber" to barcode,
                "customerName" to customerName
            )
            val callableResult = FirebaseFunctions.getInstance(FUNCTIONS_REGION)
                .getHttpsCallable(WALLET_CALLABLE_NAME)
                .call(payload)
                .await()

            val dataMap = callableResult.data as? Map<*, *>
            val saveUrl = (dataMap?.get("saveUrl") as? String)?.trim().orEmpty()
            if (saveUrl.startsWith("https://pay.google.com/gp/v/save/")) {
                Result.success(saveUrl)
            } else {
                Result.failure(IllegalStateException("Google Wallet server cavabı natamamdır."))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Google Wallet server pass request failed: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Requests a server-signed Google Wallet Save link and opens it securely.
     * Never signs JWTs locally on the device.
     */
    fun openGoogleWalletSaveUrl(
        context: Context,
        customerName: String,
        referralCode: String,
        cardNumber: String,
        tierTitle: String,
        bonusBalanceAzn: Double,
        serverBaseUrl: String? = configuredServerUrl(),
        onResult: ((Boolean, String?) -> Unit)? = null
    ) {
        val cleanDigits = cardNumber.filter { it.isDigit() }.let {
            if (it.length == 16) it else it.padEnd(16, '7')
        }.ifEmpty { "8620202611100000" }
        val balanceStr = "${String.format(Locale.US, "%.2f", bonusBalanceAzn)} ₼"

        CoroutineScope(Dispatchers.Main).launch {
            val serverResult = requestWalletPassFromServer(
                customerName = customerName,
                balance = balanceStr,
                barcode = cleanDigits,
                tier = tierTitle,
                referralCode = referralCode,
                serverBaseUrl = serverBaseUrl
            )

            serverResult.onSuccess { saveUrl ->
                try {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(saveUrl)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    onResult?.invoke(true, null)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed opening Google Wallet URL: ${e.message}", e)
                    openGoogleWalletApp(context)
                    onResult?.invoke(true, "Google Wallet tətbiqi açıldı.")
                }
            }.onFailure { err ->
                val msg = err.localizedMessage
                    ?: "Google Wallet linki server tərəfindən yaradıla bilmədi. Zəhmət olmasa sonra yenidən cəhd edin."
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                onResult?.invoke(false, msg)
            }
        }
    }

    /**
     * Checks if the native Google Wallet app is installed on the user's Android device.
     */
    fun isGoogleWalletInstalled(context: Context): Boolean {
        return try {
            val pm = context.packageManager
            pm.getPackageInfo(GOOGLE_WALLET_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Opens the Google Wallet app directly on the device.
     */
    fun openGoogleWalletApp(context: Context): Boolean {
        try {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(GOOGLE_WALLET_PACKAGE)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                return true
            }

            val walletCategoryIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory("android.intent.category.APP_WALLET")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (walletCategoryIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(walletCategoryIntent)
                return true
            }

            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wallet.google.com")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
            return true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch Google Wallet directly: ${e.message}")
            openGoogleWalletOnPlayStore(context)
            return false
        }
    }

    /**
     * Opens Google Wallet app page on Google Play Store.
     */
    fun openGoogleWalletOnPlayStore(context: Context) {
        try {
            val marketIntent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$GOOGLE_WALLET_PACKAGE")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(marketIntent)
        } catch (_: Exception) {
            val webIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$GOOGLE_WALLET_PACKAGE")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(webIntent)
        }
    }

    /**
     * Generates a 1080x640 high-resolution digital VIP membership card bitmap
     * with authentic brand styling, member info, tier badge, real 16-digit card number,
     * and authentic scannable ISO/IEC 15417 Code 128 barcode.
     */
    fun generatePassCardBitmap(
        userName: String,
        referralCode: String,
        cardNumber: String,
        tierTitle: String,
        bonusBalanceAzn: Double,
        totalSpentAzn: Double
    ): Bitmap {
        val width = 1080
        val height = 640
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val cleanDigits = cardNumber.filter { it.isDigit() }.let {
            if (it.length == 16) it else it.padEnd(16, '7')
        }.ifEmpty { "8620202611100000" }
        val formattedCardNum = Barcode128Encoder.format16DigitCardNumber(cleanDigits)

        val cleanName = userName.ifBlank { "TƏLƏBƏ ADI" }.uppercase()
        val cleanRef = if (referralCode.startsWith("BG-", ignoreCase = true)) referralCode.uppercase() else "BG-${referralCode.ifBlank { "2026" }.uppercase()}"

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(0xFF1B4F72.toInt(), 0xFF0B2545.toInt(), 0xFF14213D.toInt()),
                floatArrayOf(0f, 0.6f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val cardRect = RectF(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(cardRect, 44f, 44f, bgPaint)

        val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x1AFFFFFF
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawCircle(width * 0.9f, height * 0.2f, 160f, ambientPaint)
        canvas.drawCircle(width * 0.9f, height * 0.2f, 240f, ambientPaint)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.15f
        }
        canvas.drawText("BESTGROUP CLUB", 64f, 85f, headerPaint)

        val badgeText = "$tierTitle ÜZV"
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 26f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val badgeWidth = badgeTextPaint.measureText(badgeText) + 48f
        val badgeRect = RectF(width - 64f - badgeWidth, 50f, width - 64f, 102f)
        val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when {
                tierTitle.contains("PLATINUM", ignoreCase = true) -> 0x4D7986CB
                tierTitle.contains("GOLD", ignoreCase = true) -> 0x4DF59E0B
                tierTitle.contains("SILVER", ignoreCase = true) -> 0x4D94A3B8
                else -> 0x33FFFFFF
            }
            style = Paint.Style.FILL
        }
        val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x80FFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(badgeRect, 26f, 26f, badgeBgPaint)
        canvas.drawRoundRect(badgeRect, 26f, 26f, badgeBorderPaint)
        canvas.drawText(badgeText, badgeRect.left + 24f, 87f, badgeTextPaint)

        val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 38f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.18f
        }
        canvas.drawText(formattedCardNum, 64f, 175f, numPaint)

        val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 42f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.04f
        }
        canvas.drawText(cleanName, 64f, 235f, namePaint)

        val refPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCFFFFFF.toInt()
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            letterSpacing = 0.08f
        }
        canvas.drawText("Dəvət Kodu: $cleanRef", 64f, 275f, refPaint)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99FFFFFF.toInt()
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 32f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }

        canvas.drawText("BONUS BALANSI", 64f, 335f, labelPaint)
        canvas.drawText("${String.format(Locale.US, "%.2f", bonusBalanceAzn)} ₼ Coins", 64f, 375f, valuePaint)

        canvas.drawText("CƏMİ SİFARİŞ", 400f, 335f, labelPaint)
        canvas.drawText("${String.format(Locale.US, "%.0f", totalSpentAzn)} AZN", 400f, 375f, valuePaint)

        canvas.drawText("STATUS", 720f, 335f, labelPaint)
        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF86EFAC.toInt()
            textSize = 32f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("Daimi Aktiv", 720f, 375f, statusPaint)

        val barcodeContainerRect = RectF(64f, 420f, width - 64f, 595f)
        val containerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(barcodeContainerRect, 20f, 20f, containerPaint)

        val barcodePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0F172A.toInt()
            style = Paint.Style.FILL
        }
        val barTop = barcodeContainerRect.top + 22f
        val barHeight = 96f
        val sideMargin = 32f
        val barStartX = barcodeContainerRect.left + sideMargin
        val barEndX = barcodeContainerRect.right - sideMargin
        val availableWidth = barEndX - barStartX

        val modules = Barcode128Encoder.encodeCode128C(cleanDigits, quietZoneModules = 8)
        val moduleWidth = availableWidth / modules.size.toFloat()

        for (i in modules.indices) {
            if (modules[i]) {
                val x = barStartX + i * moduleWidth
                canvas.drawRect(x, barTop, x + moduleWidth, barTop + barHeight, barcodePaint)
            }
        }

        val barTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0F172A.toInt()
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.22f
        }
        canvas.drawText(
            formattedCardNum,
            barcodeContainerRect.centerX(),
            barcodeContainerRect.bottom - 16f,
            barTextPaint
        )

        return bitmap
    }

    /**
     * Saves the generated digital card directly to the device's Pictures/BestGroup_Club directory
     * and internal cache, making it instantly available in Gallery/Photos and for Google Wallet import.
     */
    fun savePassCardToGallery(
        context: Context,
        userName: String,
        referralCode: String,
        cardNumber: String,
        tierTitle: String,
        bonusBalanceAzn: Double,
        totalSpentAzn: Double
    ): Result<Uri> {
        return try {
            val bitmap = generatePassCardBitmap(
                userName = userName,
                referralCode = referralCode,
                cardNumber = cardNumber,
                tierTitle = tierTitle,
                bonusBalanceAzn = bonusBalanceAzn,
                totalSpentAzn = totalSpentAzn
            )

            val cleanDigits = cardNumber.filter { it.isDigit() }.takeLast(4).ifEmpty { "2026" }
            val fileName = "BestGroup_VIP_Card_$cleanDigits.png"

            val cacheFolder = File(context.cacheDir, "passes").apply { mkdirs() }
            val cacheFile = File(cacheFolder, fileName)
            FileOutputStream(cacheFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }

            var resultUri: Uri? = null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/BestGroup_Club")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }

                val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                val uri = context.contentResolver.insert(collection, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { outStream ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, outStream)
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                    resultUri = uri
                }
            } else {
                @Suppress("DEPRECATION")
                val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
                val clubDir = File(picturesDir, "BestGroup_Club").apply { mkdirs() }
                val targetFile = File(clubDir, fileName)
                FileOutputStream(targetFile).use { outStream ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, outStream)
                }
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(targetFile.absolutePath),
                    arrayOf("image/png")
                ) { _, uri ->
                    resultUri = uri
                }
            }

            val finalUri = resultUri ?: run {
                val authority = "${context.packageName}.fileprovider"
                FileProvider.getUriForFile(context, authority, cacheFile)
            }

            Log.d(TAG, "Digital VIP pass saved successfully: $finalUri")
            Result.success(finalUri)
        } catch (e: Exception) {
            Log.e(TAG, "Failed saving digital pass: ${e.message}", e)
            Result.failure(e)
        }
    }

    /**
     * Shares the official VIP Pass card image and details via Android share sheet.
     */
    fun sharePassCard(
        context: Context,
        userName: String,
        referralCode: String,
        cardNumber: String,
        tierTitle: String,
        bonusBalanceAzn: Double,
        totalSpentAzn: Double
    ) {
        try {
            val saveResult = savePassCardToGallery(
                context = context,
                userName = userName,
                referralCode = referralCode,
                cardNumber = cardNumber,
                tierTitle = tierTitle,
                bonusBalanceAzn = bonusBalanceAzn,
                totalSpentAzn = totalSpentAzn
            )

            val cleanDigits = cardNumber.filter { it.isDigit() }.takeLast(4).ifEmpty { "2026" }
            val formattedCardNum = Barcode128Encoder.format16DigitCardNumber(cardNumber)
            val authority = "${context.packageName}.fileprovider"
            val cacheFolder = File(context.cacheDir, "passes")
            val fileName = "BestGroup_VIP_Card_$cleanDigits.png"
            val cacheFile = File(cacheFolder, fileName)

            val shareUri: Uri = if (cacheFile.exists()) {
                FileProvider.getUriForFile(context, authority, cacheFile)
            } else {
                saveResult.getOrNull() ?: Uri.EMPTY
            }

            val cleanRef = if (referralCode.startsWith("BG-", ignoreCase = true)) referralCode else "BG-${referralCode.ifBlank { "2026" }}"
            val shareText = "BestGroup Club Rəqəmsal VIP Üzvlük Kartı:\n" +
                    "Üzv: $userName\n" +
                    "Səviyyə: $tierTitle Üzv\n" +
                    "Kart Nömrəsi: $formattedCardNum\n" +
                    "Dəvət Kodu: $cleanRef\n" +
                    "Coins Balansı: ${String.format(Locale.US, "%.2f", bonusBalanceAzn)} ₼\n" +
                    "Rəsmi Portal: https://bestgroup.az/club"

            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, shareUri)
                putExtra(Intent.EXTRA_TEXT, shareText)
                putExtra(Intent.EXTRA_SUBJECT, "BestGroup Club VIP Kartı - $userName")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val chooser = Intent.createChooser(sendIntent, "BestGroup VIP Kartını Paylaş")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            Log.e(TAG, "Share pass failed: ${e.message}", e)
        }
    }
}
