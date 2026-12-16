require('dotenv').config();
const express = require('express');
const cors = require('cors');
const admin = require('firebase-admin');
const { getFirestore } = require('firebase-admin/firestore');
const {
  ISSUER_ID,
  CLASS_ID,
  findServiceAccountKeyFile,
  generateWalletPassUrl,
  ensureLoyaltyClassExists,
} = require('./wallet-service');

const DATABASE_ID =
  process.env.FIRESTORE_DATABASE_ID ||
  'ai-studio-android-bestgrou-df5afb10-b34d-40ee-9167-c12ad5121ee5';

if (!admin.apps.length) {
  const keyInfo = findServiceAccountKeyFile();
  if (keyInfo && keyInfo.data) {
    admin.initializeApp({
      credential: admin.credential.cert(keyInfo.data),
      projectId: keyInfo.data.project_id || 'gen-lang-client-0453632710',
    });
  } else {
    admin.initializeApp({
      projectId: process.env.GOOGLE_CLOUD_PROJECT || 'gen-lang-client-0453632710',
    });
  }
}

const db = getFirestore(DATABASE_ID);

const app = express();
const PORT = process.env.PORT || 3000;

app.use(cors());
app.use(express.json());

const SUPER_ADMIN_EMAILS = ['elmarmmdov1@gmail.com', 'rzayevnicat00@gmail.com'];

function isVerifiedAdminToken(decoded) {
  if (!decoded) return false;
  if (decoded.role === 'admin' || decoded.admin === true) return true;
  if (decoded.email_verified === true && typeof decoded.email === 'string') {
    return SUPER_ADMIN_EMAILS.includes(decoded.email.toLowerCase().trim());
  }
  return false;
}

async function requireFirebaseAuth(req, res, next) {
  try {
    const authHeader = req.headers.authorization || '';
    const match = authHeader.match(/^Bearer\s+(.+)$/i);
    if (!match || !match[1]) {
      return res.status(401).json({
        success: false,
        error: 'İcazəsiz sorğu: Firebase Auth Bearer token tələb olunur.',
      });
    }
    const decoded = await admin.auth().verifyIdToken(match[1].trim());
    req.auth = decoded;
    next();
  } catch (error) {
    return res.status(401).json({
      success: false,
      error: 'Sessiya tokeni etibarsızdır və ya vaxtı bitib.',
    });
  }
}

async function requireAdminAuth(req, res, next) {
  await requireFirebaseAuth(req, res, () => {
    if (!isVerifiedAdminToken(req.auth)) {
      return res.status(403).json({
        success: false,
        error: 'Bu əməliyyat yalnız təsdiqlənmiş Admin üçün əlçatandır.',
      });
    }
    next();
  });
}

function calculateTierTitle(totalSpentAzn, completedOrdersCount) {
  if (totalSpentAzn >= 900 || completedOrdersCount >= 10) return 'Platinum';
  if (totalSpentAzn >= 400 || completedOrdersCount >= 5) return 'Gold';
  if (totalSpentAzn >= 150 || completedOrdersCount >= 2) return 'Silver';
  return 'Standard';
}

function generateDeterministicCardNumber(userId) {
  const prefix = '8620';
  let h1 = 0;
  for (let i = 0; i < userId.length; i++) {
    h1 = (Math.imul(31, h1) + userId.charCodeAt(i)) | 0;
  }
  const rev = userId.split('').reverse().join('');
  let h2 = 0;
  for (let i = 0; i < rev.length; i++) {
    h2 = (Math.imul(31, h2) + rev.charCodeAt(i)) | 0;
  }
  const digits = `${Math.abs(h1)}${Math.abs(h2)}`.replace(/\D/g, '').padEnd(11, '3').slice(0, 11);
  const base15 = `${prefix}${digits}`;
  let sum = 0;
  let alt = true;
  for (let i = base15.length - 1; i >= 0; i--) {
    let n = parseInt(base15[i], 10);
    if (alt) {
      n *= 2;
      if (n > 9) n -= 9;
    }
    sum += n;
    alt = !alt;
  }
  const checkDigit = (10 - (sum % 10)) % 10;
  return `${base15}${checkDigit}`;
}

/**
 * Health check & status endpoint (does not expose key file paths)
 */
app.get('/', (req, res) => {
  const keyInfo = findServiceAccountKeyFile();
  res.json({
    status: 'online',
    service: 'BestGroup.az Google Wallet Pass Generator',
    issuerId: ISSUER_ID,
    classId: CLASS_ID,
    serviceAccountConfigured: !!keyInfo,
  });
});

/**
 * POST /api/wallet/create-save-url & /api/wallet/generate-pass
 * Requires Firebase Auth ID token; fetches canonical Club balance & tier directly from Firestore.
 */
const handleGeneratePassRequest = async (req, res) => {
  try {
    const uid = req.auth.uid;
    const [userDoc, clubDoc] = await Promise.all([
      db.collection('users').doc(uid).get(),
      db.collection('users').doc(uid).collection('club').doc('membership').get(),
    ]);

    const userData = userDoc.exists ? userDoc.data() || {} : {};
    const clubData = clubDoc.exists ? clubDoc.data() || {} : {};

    const customerName = String(
      userData.fullName || userData.name || req.auth.name || req.auth.email || 'BestGroup Üzvü'
    ).trim();

    const totalSpent = Number(clubData.totalSpentAzn || 0);
    const completedOrders = Number(clubData.completedOrdersCount || 0);
    const balance = Number(clubData.bonusBalanceAzn || 0);
    const tier = calculateTierTitle(totalSpent, completedOrders);
    const referralCode = String(
      clubData.referralCode || `BG-${uid.replace(/[^a-zA-Z0-9]/g, '').slice(0, 5).toUpperCase()}`
    ).trim();
    const barcode = String(
      clubData.cardNumber || generateDeterministicCardNumber(uid)
    ).trim();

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
      objectId: result.objectId,
      customerName: result.customerName,
      balance: result.balance,
      barcode: result.barcode,
      tier,
    });
  } catch (error) {
    console.error('[GoogleWallet Error]', error.message);
    res.status(500).json({
      success: false,
      error: error.message,
    });
  }
};

app.post('/api/wallet/create-save-url', requireFirebaseAuth, handleGeneratePassRequest);
app.post('/api/wallet/generate-pass', requireFirebaseAuth, handleGeneratePassRequest);
app.post('/api/wallet/pass', requireFirebaseAuth, handleGeneratePassRequest);

/**
 * GET /api/wallet/test-pass
 * Restricted strictly to verified Admins
 */
app.get('/api/wallet/test-pass', requireAdminAuth, async (req, res) => {
  try {
    const result = await generateWalletPassUrl({
      customerName: req.query.name || 'BestGroup Admin',
      balance: 0,
      barcode: req.query.barcode || generateDeterministicCardNumber(req.auth.uid),
      tier: req.query.tier || 'Standard',
      referralCode: req.query.referral || 'BG-ADMIN',
    });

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
 * Restricted strictly to verified Admins
 */
app.get('/api/wallet/verify-class', requireAdminAuth, async (req, res) => {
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
  console.log(`BestGroup.az Google Wallet Server running on port ${PORT}`);
});
