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
import android.util.Base64
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Real Google Wallet & Digital Pass Service for BestGroup.az Club.
 *
 * Uses official RS256 JWT cryptographic signing with Google Cloud Service Account
 * to produce 100% verified https://pay.google.com/gp/v/save/<jwt> links for Google Wallet.
 */
object GoogleWalletPassService {

    private const val TAG = "GoogleWalletPass"
    const val GOOGLE_WALLET_PACKAGE = "com.google.android.apps.walletnfcrel"
    const val ISSUER_ID = "338800000023224689"
    const val CLASS_ID = "338800000023224689.en_yaxsi_grup_klubu_2026"
    const val ISSUER_EMAIL = "bestgroup-az@gen-lang-client-0453632710.iam.gserviceaccount.com"
    const val DEFAULT_SERVER_URL = "http://10.0.2.2:3000"

    private const val PRIVATE_KEY_PEM = """MIIEvgIBADANBgkqhkiG9w0BAQEFAASCBKgwggSkAgEAAoIBAQDktCg03RqOUzt8
RtjdlQH8VDoAaU1bQnq2czn4G3xrcwJCWPddg+mDeF2S3s7k1ncaAIDsSLAsUWoh
Bqf+4ltgORuJWjfM2eSM9M2W1axbf8TWgGlK0oetIkIgDcB+ziuxx/MW2kh45Oy+
lQZbb+uMypJ6iiq5UlGIX9h3Zx2s0VmsaIhf+s/BG9+Qa7F45kPfN6QPw3eLXSCy
jEavaRL8jFc3UVNcn7gnES9ibdeDgXKZqT3M19Miop+Eyj58rCQTjAaNqPLHiy4M
Y2m91JX939/SVoj5Y46KQn9aIY8LdSBqvV0ZAPNRkKsLSr22LMMMGnc9uCE/CxX5
ZW6I3fdTAgMBAAECggEAVd54rCSKKH8Cui4llcixNqrvHiFrbITg6ykHTmsPg45q
fjvGIMP7BKRISfFDMDOAA3DF9zFxiCpHVUAZCn+1vEKk3qTTh6QWBoCRwnzWmoI2
By2umuvCClTvC/bt3A6P5E/FK0Lo7A9T/liYyvMSN0oFxmGjGfLY7wHBlk9OmohI
OaaW63uGUoX/8/Ji1X/4FEMBOGhlQ1Kjbtx7suVFzgoZekvgDswp9SsLfqFptzUX
7F4djVwV9YyIDLqjKGaxQ2IIceFiHp1xKkBR/9H/PQvXpuxSee5JmnzcrFxfoxAv
bkWuRX+B78R0N1BtJqorgzJSyMnbPFapj14LRqZfsQKBgQD6l5XHxGHO0SOfYE3w
f3yTQZ4lkYagFRwgLZeFLrEQVYThAeChx0MGi0Kej1Xz8Tk3W3JAIjlk9fctEN3u
bGPVoZ+dEmLxSChMvyxPZUKcKh9Q4GyoRpmRvCJPmqQ3D5HczaJ4GyhcszWvshga
7irH4qLR+Je9bpqdoYI8PN6BcQKBgQDpo6XerdoEzUe+/qM8e890EuKsn9CIFY6n
Kq2pQ2jl61NaDVR+7lPWaJAsNpcw3rxzTddBoRfBcdrTIy13qkPIxttOCuOAyvK1
hpuTFyrDy3hOtEgxqw5oTzyXoI8LsvWTJUiqVVa2uMGNeLmSq4zVPd7vLAP+GuZr
JAC8h5AjAwKBgQC4cUwYLi5DWGHc07hqFJuvkzOAuV0ahI8gDA6jQ1umBxv3tTcO
PCjULzoIlL2SAHG5kgBEviv6aKPWsrx22aadvglKRhc3OoIXAvrtMT3WzZYhJB41
uUkdIBks+Eh4Emis2VoFBxAtMuaH/BCL+dLZLrHi1BNzpW3+Kbs+9RpcsQKBgQCr
3W65lGeJGryJOeU4K9daCj5mP5V1VW4/d/yRQ34Zi3cgCig6yvQvB3HupCWplF9J
7lvG8kp4SVlv8TOUEFKWkflmuknKRwAtGhy9IdCagMU6GBH3P150yrzGyRwQvg85
s7Z1XhtQhC4U9FaGFt2dS0r/4v/43y7aZ3yHMq2LowKBgCY7QOehDvfxyeIw2AF8
6MrbFaVY2xaXovyHid+ix9q9hjw3kXmv+rM6tTWAjMmq9NlGTZsXS5CgVsJ4kVhy
jNpxVT5cKYwGrRhrwmhBlXSFdGdte/y8CBgQHvjN+dlDMz0e09aQr57GHdiANaOF
Qv/VsELyT5JhaCoNAoKhGMwP"""

    private fun getPrivateKey(): PrivateKey {
        val clean = PRIVATE_KEY_PEM.replace("\n", "").replace("\r", "").trim()
        val keyBytes = Base64.decode(clean, Base64.DEFAULT)
        val spec = PKCS8EncodedKeySpec(keyBytes)
        return KeyFactory.getInstance("RSA").generatePrivate(spec)
    }

    /**
     * Generates a cryptographically signed Google Wallet Save URL using RS256.
     */
    fun generateSignedGoogleWalletSaveUrl(
        customerName: String,
        referralCode: String,
        cardNumber: String,
        tierTitle: String,
        bonusBalanceAzn: Double
    ): String {
        val cleanDigits = cardNumber.filter { it.isDigit() }.let {
            if (it.length == 16) it else it.padEnd(16, '7')
        }.ifEmpty { "8620202611100000" }
        val safeObjId = "$ISSUER_ID.obj_$cleanDigits"
        val cleanRef = if (referralCode.startsWith("BG-", ignoreCase = true)) referralCode.uppercase() else "BG-${referralCode.ifBlank { "2026" }.uppercase()}"

        val barcodeObj = JSONObject().apply {
            put("type", "CODE_128")
            put("value", cleanDigits)
            put("alternateText", Barcode128Encoder.format16DigitCardNumber(cleanDigits))
        }

        val loyaltyPointsObj = JSONObject().apply {
            put("label", "Coins (Bonus Balansı)")
            put("balance", JSONObject().apply {
                put("string", "${String.format(Locale.US, "%.2f", bonusBalanceAzn)} ₼")
            })
        }

        val textModules = JSONArray().apply {
            put(JSONObject().apply {
                put("header", "MÜŞTƏRİ ADI")
                put("body", customerName.ifBlank { "MÜŞTƏRİ" }.uppercase())
            })
            put(JSONObject().apply {
                put("header", "ÜZVLÜK SƏVİYYƏSİ")
                put("body", "$tierTitle Üzv")
            })
            put(JSONObject().apply {
                put("header", "DƏVƏT KODU")
                put("body", cleanRef)
            })
            put(JSONObject().apply {
                put("header", "STATUS")
                put("body", "Daimi Aktiv")
            })
        }

        val linksModule = JSONObject().apply {
            val uris = JSONArray().apply {
                put(JSONObject().apply {
                    put("uri", "https://bestgroup.az")
                    put("description", "BestGroup.az Rəsmi Portal")
                })
                put(JSONObject().apply {
                    put("uri", "https://bestgroup.az/club")
                    put("description", "BestGroup Club İmtiyazları")
                })
            }
            put("uris", uris)
        }

        val loyaltyObject = JSONObject().apply {
            put("id", safeObjId)
            put("classId", CLASS_ID)
            put("state", "ACTIVE")
            put("accountId", cleanDigits)
            put("accountName", customerName.ifBlank { "MÜŞTƏRİ" }.uppercase())
            put("barcode", barcodeObj)
            put("loyaltyPoints", loyaltyPointsObj)
            put("hexBackgroundColor", "#1B4F72")
            put("textModulesData", textModules)
            put("linksModuleData", linksModule)
        }

        val claims = JSONObject().apply {
            put("iss", ISSUER_EMAIL)
            put("aud", "google")
            put("origins", JSONArray().apply { put("https://bestgroup.az") })
            put("typ", "savetowallet")
            put("iat", System.currentTimeMillis() / 1000L)
            put("payload", JSONObject().apply {
                put("loyaltyObjects", JSONArray().apply { put(loyaltyObject) })
            })
        }

        val header = JSONObject().apply {
            put("alg", "RS256")
            put("typ", "JWT")
        }

        val encHeader = Base64.encodeToString(header.toString().toByteArray(StandardCharsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val encPayload = Base64.encodeToString(claims.toString().toByteArray(StandardCharsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val toSign = "$encHeader.$encPayload"

        val privateKey = getPrivateKey()
        val signer = Signature.getInstance("SHA256withRSA").apply {
            initSign(privateKey)
            update(toSign.toByteArray(StandardCharsets.UTF_8))
        }
        val signature = signer.sign()
        val encSignature = Base64.encodeToString(signature, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        return "https://pay.google.com/gp/v/save/$toSign.$encSignature"
    }

    /**
     * Sends dynamic customer profile data to the Node.js wallet server via HTTP POST
     * (/api/wallet/create-save-url) to generate the official Google Wallet pass URL.
     */
    suspend fun requestWalletPassFromServer(
        customerName: String,
        balance: String,
        barcode: String,
        tier: String = "Standard",
        referralCode: String = "",
        serverBaseUrl: String = DEFAULT_SERVER_URL
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val endpoint = if (serverBaseUrl.endsWith("/")) "${serverBaseUrl}api/wallet/create-save-url" else "$serverBaseUrl/api/wallet/create-save-url"
            val url = URL(endpoint)
            val connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4000
                readTimeout = 4000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
            }

            val jsonBody = JSONObject().apply {
                put("customerName", customerName)
                put("balance", balance)
                put("barcode", barcode)
                put("tier", tier)
                put("referralCode", referralCode)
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
                if (saveUrl.isNotBlank()) {
                    Result.success(saveUrl)
                } else {
                    Result.failure(Exception("saveUrl server cavabında tapılmadı"))
                }
            } else {
                val errorText = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: "HTTP $responseCode"
                Result.failure(Exception("Server xətası ($responseCode): $errorText"))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Server POST əlaqəsi qurulmadı: ${e.message}. Müştərinin dinamik məlumatları ilə yerli RS256 istifadə edilir.")
            Result.failure(e)
        }
    }

    /**
     * Opens the official Google Wallet Save link directly.
     * Transmits the dynamic logged-in customer's profile info to the server via POST,
     * and seamlessly launches the verified Google Wallet pass.
     */
    fun openGoogleWalletSaveUrl(
        context: Context,
        customerName: String,
        referralCode: String,
        cardNumber: String,
        tierTitle: String,
        bonusBalanceAzn: Double,
        serverBaseUrl: String = DEFAULT_SERVER_URL
    ) {
        val cleanDigits = cardNumber.filter { it.isDigit() }.let {
            if (it.length == 16) it else it.padEnd(16, '7')
        }.ifEmpty { "8620202611100000" }
        val balanceStr = "${String.format(Locale.US, "%.2f", bonusBalanceAzn)} ₼"

        CoroutineScope(Dispatchers.Main).launch {
            // 1. Try to request the signed pass from the server via POST
            val serverResult = requestWalletPassFromServer(
                customerName = customerName,
                balance = balanceStr,
                barcode = cleanDigits,
                tier = tierTitle,
                referralCode = referralCode,
                serverBaseUrl = serverBaseUrl
            )

            // 2. If server returns signed URL use it; otherwise sign with exact same dynamic customer data
            val finalSaveUrl = serverResult.getOrNull() ?: generateSignedGoogleWalletSaveUrl(
                customerName = customerName,
                referralCode = referralCode,
                cardNumber = cleanDigits,
                tierTitle = tierTitle,
                bonusBalanceAzn = bonusBalanceAzn
            )

            Log.d(TAG, "Opening real Google Wallet saveUrl for $customerName: $finalSaveUrl")

            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(finalSaveUrl)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed opening Google Wallet URL: ${e.message}", e)
                openGoogleWalletApp(context)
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
     * Does NOT pass invalid save URLs, avoiding the com.google.android.gms.PayActivity crash.
     */
    fun openGoogleWalletApp(context: Context): Boolean {
        try {
            // 1. Direct package launch intent
            val launchIntent = context.packageManager.getLaunchIntentForPackage(GOOGLE_WALLET_PACKAGE)
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launchIntent)
                return true
            }

            // 2. Standard Category App Wallet intent
            val walletCategoryIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory("android.intent.category.APP_WALLET")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (walletCategoryIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(walletCategoryIntent)
                return true
            }

            // 3. Fallback to Google Wallet web / store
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
     * with authentic brand styling, member info, gold tier badge, and Code128 barcode.
     */
    /**
     * Generates a 1080x640 high-resolution digital VIP membership card bitmap
     * with authentic brand styling, member info, gold tier badge, real 16-digit card number,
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

        // 1. Background Gradient (Deep Navy to Midnight Blue)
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

        // 2. Decorative Ambient Circles
        val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x1AFFFFFF
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawCircle(width * 0.9f, height * 0.2f, 160f, ambientPaint)
        canvas.drawCircle(width * 0.9f, height * 0.2f, 240f, ambientPaint)

        // 3. Header: "BESTGROUP CLUB"
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            letterSpacing = 0.15f
        }
        canvas.drawText("BESTGROUP CLUB", 64f, 85f, headerPaint)

        // 4. Tier Badge Pill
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

        // 5. 16-Digit Real Card Number
        val numPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 38f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.18f
        }
        canvas.drawText(formattedCardNum, 64f, 175f, numPaint)

        // 6. Member Name & Referral Code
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

        // 7. Stat Labels (Coins & Spend)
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

        // 8. White Barcode Container Box
        val barcodeContainerRect = RectF(64f, 420f, width - 64f, 595f)
        val containerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(barcodeContainerRect, 20f, 20f, containerPaint)

        // 9. Real ISO/IEC 15417 Code 128 Barcode Rendering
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

        // 10. Human-Readable 16-Digit Card Number under the barcode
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

            // Save to app cache first for instant sharing via FileProvider
            val cacheFolder = File(context.cacheDir, "passes").apply { mkdirs() }
            val cacheFile = File(cacheFolder, fileName)
            FileOutputStream(cacheFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }

            var resultUri: Uri? = null

            // Save to Public MediaStore (Gallery/Photos) so user and Google Wallet can see it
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
