const express = require('express');
const cors = require('cors');
const {
  ISSUER_ID,
  CLASS_ID,
  findServiceAccountKeyFile,
  generateWalletPassUrl,
  ensureLoyaltyClassExists,
} = require('./wallet-service');

const app = express();
const PORT = process.env.PORT || 3000;

app.use(cors());
app.use(express.json());

/**
 * Health check & status endpoint
 */
app.get('/', (req, res) => {
  const keyInfo = findServiceAccountKeyFile();
  res.json({
    status: 'online',
    service: 'BestGroup.az Google Wallet Pass Generator',
    issuerId: ISSUER_ID,
    classId: CLASS_ID,
    serviceAccountConfigured: !!keyInfo,
    keyFileDetected: keyInfo ? keyInfo.filePath : 'Tapılmadı (service-account.json əlavə edin)',
    endpoints: {
      generatePassUrl: 'POST /api/wallet/create-save-url',
      testPass: 'GET /api/wallet/test-pass',
      verifyClass: 'GET /api/wallet/verify-class',
    },
  });
});

/**
 * POST /api/wallet/create-save-url
 *
 * Request Body:
 * {
 *   "customerName": "Elmar Abdullayev",
 *   "balance": "10.00 ₼",
 *   "barcode": "BG-BG-1NRDL",
 *   "tier": "Standard",
 *   "referralCode": "BG-1NRDL"
 * }
 *
 * Response:
 * {
 *   "success": true,
 *   "saveUrl": "https://pay.google.com/gp/v/save/<jwt>",
 *   "jwt": "...",
 *   "objectId": "338800000023224689.obj_BG_BG_1NRDL"
 * }
 */
/**
 * POST /api/wallet/create-save-url & /api/wallet/generate-pass
 * Accepts dynamic customer profile parameters from the Android app
 */
const handleGeneratePassRequest = async (req, res) => {
  try {
    const body = req.body || {};
    const customerName = (body.customerName || body.name || body.userName || '').trim();
    const barcode = (body.barcode || body.cardNumber || body.cardCode || '').trim();
    const balance = body.balance !== undefined ? body.balance : (body.bonusBalance || body.bonusBalanceAzn);
    const tier = (body.tier || body.tierTitle || 'Standard').trim();
    const referralCode = (body.referralCode || '').trim();

    if (!customerName) {
      return res.status(400).json({
        success: false,
        error: 'customerName (Müştəri adı) tələb olunur.',
      });
    }

    if (!barcode) {
      return res.status(400).json({
        success: false,
        error: 'barcode və ya cardNumber (16 rəqəmli kart kodu) tələb olunur.',
      });
    }

    console.log(`[GoogleWallet API] Dinamik pass sorğusu: ${customerName} | Balans: ${balance} | Barkod: ${barcode}`);

    // Call generateWalletPassUrl directly with the dynamic user data
    const result = await generateWalletPassUrl({
      customerName,
      balance,
      barcode,
      tier,
      referralCode,
    });

    res.json({
      success: true,
      saveUrl: result.saveUrl,
      jwt: result.jwt,
      objectId: result.objectId,
      customerName: result.customerName,
      balance: result.balance,
      barcode: result.barcode,
    });
  } catch (error) {
    console.error('[GoogleWallet Error]', error.message);
    res.status(500).json({
      success: false,
      error: error.message,
    });
  }
};

app.post('/api/wallet/create-save-url', handleGeneratePassRequest);
app.post('/api/wallet/generate-pass', handleGeneratePassRequest);
app.post('/api/wallet/pass', handleGeneratePassRequest);

/**
 * GET /api/wallet/test-pass
 * Convenience test route with sample customer data
 */
app.get('/api/wallet/test-pass', async (req, res) => {
  try {
    const result = await generateWalletPassUrl({
      customerName: req.query.name || 'Elmar Abdullayev',
      balance: req.query.balance || '10.00 ₼',
      barcode: req.query.barcode || 'BG-BG-1NRDL',
      tier: req.query.tier || 'Standard',
      referralCode: req.query.referral || 'BG-1NRDL',
    });

    // If query ?redirect=true is present, redirect directly to Google Wallet
    if (req.query.redirect === 'true') {
      return res.redirect(result.saveUrl);
    }

    res.json({
      success: true,
      message: 'Google Wallet rəsmi saxlama linki uğurla generasiya olundu!',
      ...result,
    });
  } catch (error) {
    res.status(500).json({
      success: false,
      error: error.message,
    });
  }
});

/**
 * GET /api/wallet/verify-class
 * Checks and verifies the LoyaltyClass on Google Wallet API via googleapis
 */
app.get('/api/wallet/verify-class', async (req, res) => {
  try {
    const result = await ensureLoyaltyClassExists();
    res.json({
      success: result.exists,
      classId: CLASS_ID,
      details: result,
    });
  } catch (error) {
    res.status(500).json({
      success: false,
      error: error.message,
    });
  }
});

app.listen(PORT, () => {
  console.log(`====================================================`);
  console.log(`🚀 BestGroup.az Google Wallet Server işə düşdü!`);
  console.log(`📡 Port: http://localhost:${PORT}`);
  console.log(`🆔 Emitent ID: ${ISSUER_ID}`);
  console.log(`🏷️ Class ID:   ${CLASS_ID}`);
  const key = findServiceAccountKeyFile();
  if (key) {
    console.log(`🔑 Açar faylı: ${key.filePath} (${key.data.client_email})`);
  } else {
    console.log(`⚠️ XƏBƏRDARLIQ: service-account.json faylı tapılmadı! Qovluğa əlavə edin.`);
  }
  console.log(`====================================================`);
});
