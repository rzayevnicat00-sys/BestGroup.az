const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
let google;
try {
  google = require('googleapis').google;
} catch (_) {}

/**
 * BestGroup.az Google Wallet Issuer Credentials
 */
const ISSUER_ID = process.env.WALLET_ISSUER_ID || '338800000023224689';
const CLASS_ID = process.env.WALLET_CLASS_ID || '338800000023224689.en_yaxsi_grup_klubu_2026';

/**
 * Discovers the service account key file in the directory or environment.
 */
function findServiceAccountKeyFile() {
  const possiblePaths = [
    process.env.GOOGLE_APPLICATION_CREDENTIALS,
    path.join(__dirname, 'service-account.json'),
    path.join(__dirname, 'gen-lang-client-0453632710-51cb817bbc80.json'),
    path.join(__dirname, '..', 'service-account.json'),
    path.join(__dirname, '..', 'gen-lang-client-0453632710-51cb817bbc80.json'),
  ].filter(Boolean);

  for (const p of possiblePaths) {
    if (fs.existsSync(p)) {
      try {
        const raw = fs.readFileSync(p, 'utf8');
        const parsed = JSON.parse(raw);
        if (parsed.type === 'service_account' && parsed.private_key && parsed.client_email) {
          return { filePath: p, data: parsed };
        }
      } catch (_) {}
    }
  }

  // Scan current directory for any json matching service_account
  const files = fs.readdirSync(__dirname);
  for (const f of files) {
    if (f.endsWith('.json')) {
      const p = path.join(__dirname, f);
      try {
        const raw = fs.readFileSync(p, 'utf8');
        const parsed = JSON.parse(raw);
        if (parsed.type === 'service_account' && parsed.private_key && parsed.client_email) {
          return { filePath: p, data: parsed };
        }
      } catch (_) {}
    }
  }

  return null;
}

/**
 * Initializes Google Wallet API client with googleapis using the service account.
 */
function getWalletApiClient(keyFilePath) {
  const auth = new google.auth.GoogleAuth({
    keyFile: keyFilePath,
    scopes: ['https://www.googleapis.com/auth/wallet_object.issuer'],
  });

  return google.walletobjects({
    version: 'v1',
    auth: auth,
  });
}

/**
 * Signs a JWT with RS256 algorithm using the Service Account private key.
 * Uses native Node.js crypto module for 100% standard compliance and speed.
 */
function signGoogleWalletJwt(payloadClaims, privateKey) {
  const header = {
    alg: 'RS256',
    typ: 'JWT',
  };

  const encHeader = Buffer.from(JSON.stringify(header)).toString('base64url');
  const encPayload = Buffer.from(JSON.stringify(payloadClaims)).toString('base64url');
  const toSign = `${encHeader}.${encPayload}`;

  const signer = crypto.createSign('RSA-SHA256');
  signer.update(toSign);
  const signature = signer.sign(privateKey, 'base64url');

  return `${toSign}.${signature}`;
}

/**
 * Generates an official Google Wallet Save URL for BestGroup Club VIP member.
 *
 * @param {Object} options
 * @param {string} options.customerName - Məs: "Elmar Abdullayev"
 * @param {string|number} options.balance - Məs: "10.00 ₼" və ya 10.00
 * @param {string} options.barcode - Məs: "8620491036287154" və ya "BG-BG-1NRDL"
 * @param {string} [options.tier] - Məs: "Standard", "Silver", "Gold", "Platinum"
 * @param {string} [options.referralCode] - Məs: "BG-1NRDL"
 * @returns {Promise<{saveUrl: string, jwt: string, objectId: string}>}
 */
async function generateWalletPassUrl(options = {}) {
  // Extract dynamic parameters passed from client (no static/hardcoded defaults)
  const customerName = String(
    options.customerName || options.name || options.userName || ''
  ).trim();

  const rawBarcode = String(
    options.barcode || options.cardNumber || options.cardCode || ''
  ).trim();

  const tier = String(options.tier || options.tierTitle || 'Standard').trim();
  const referralCode = String(options.referralCode || '').trim();
  const rawBalance = options.balance;

  if (!customerName) {
    throw new Error('Müştəri adı (customerName) tələb olunur və boş ola bilməz.');
  }

  if (!rawBarcode) {
    throw new Error('Barkod və ya kart nömrəsi (barcode / cardNumber) tələb olunur və boş ola bilməz.');
  }

  const keyInfo = findServiceAccountKeyFile();
  if (!keyInfo) {
    throw new Error(
      'Service account JSON faylı tapılmadı! Zəhmət olmasa "service-account.json" və ya "gen-lang-client-0453632710-51cb817bbc80.json" faylını wallet-server qovluğuna yerləşdirin.'
    );
  }

  const { filePath, data: serviceAccount } = keyInfo;

  // Format clean barcode and safe unique object ID
  const cleanBarcode = rawBarcode.replace(/\s+/g, '');
  const safeObjectId = cleanBarcode.replace(/[^a-zA-Z0-9_\-.]/g, '_').toUpperCase();
  const loyaltyObjectId = `${ISSUER_ID}.obj_${safeObjectId}`;

  // Format balance dynamically with ₼ currency symbol
  let balanceStr = '0.00 ₼';
  if (typeof rawBalance === 'number') {
    balanceStr = `${rawBalance.toFixed(2)} ₼`;
  } else if (typeof rawBalance === 'string' && rawBalance.trim().length > 0) {
    const trimmed = rawBalance.trim();
    balanceStr = trimmed.includes('₼') ? trimmed : `${trimmed} ₼`;
  }

  // Format alternate text: if 16 digits, display nicely in chunks of 4
  const alternateText = (/^\d{16}$/.test(cleanBarcode))
    ? cleanBarcode.match(/.{1,4}/g).join('  ')
    : cleanBarcode;

  // Use standard CODE_128 for 1D loyalty card barcodes
  const barcodeType = 'CODE_128';

  // Construct official Google Wallet LoyaltyObject for the specific customer
  const loyaltyObject = {
    id: loyaltyObjectId,
    classId: CLASS_ID,
    state: 'ACTIVE',
    accountId: cleanBarcode,
    accountName: customerName.toUpperCase(),
    barcode: {
      type: barcodeType,
      value: cleanBarcode,
      alternateText: alternateText,
    },
    loyaltyPoints: {
      label: 'Coins (Bonus Balansı)',
      balance: {
        string: balanceStr,
      },
    },
    hexBackgroundColor: '#1B4F72',
    textModulesData: [
      {
        header: 'MÜŞTƏRİ ADI',
        body: customerName.toUpperCase(),
      },
      {
        header: 'ÜZVLÜK SƏVİYYƏSİ',
        body: `${tier} Üzv`,
      },
      {
        header: 'DƏVƏT / BARKOD KODU',
        body: referralCode || cleanBarcode,
      },
      {
        header: 'STATUS',
        body: 'Daimi Aktiv',
      },
    ],
    linksModuleData: {
      uris: [
        {
          uri: 'https://bestgroup.az',
          description: 'BestGroup.az Rəsmi Portal',
        },
        {
          uri: 'https://bestgroup.az/club',
          description: 'BestGroup Club İmtiyazları',
        },
      ],
    },
  };

  // Construct standard Google Wallet JWT claims
  const claims = {
    iss: serviceAccount.client_email,
    aud: 'google',
    origins: ['https://bestgroup.az', 'http://localhost:3000'],
    typ: 'savetowallet',
    iat: Math.floor(Date.now() / 1000),
    payload: {
      loyaltyObjects: [loyaltyObject],
    },
  };

  // Sign JWT with RS256 using private key from service account
  const jwt = signGoogleWalletJwt(claims, serviceAccount.private_key);
  const saveUrl = `https://pay.google.com/gp/v/save/${jwt}`;

  return {
    saveUrl,
    jwt,
    objectId: loyaltyObjectId,
    classId: CLASS_ID,
    issuerId: ISSUER_ID,
    customerName,
    balance: balanceStr,
    barcode: cleanBarcode,
  };
}

/**
 * Checks if the configured LoyaltyClass exists in Google Wallet API,
 * and creates it if not yet created.
 */
async function ensureLoyaltyClassExists() {
  const keyInfo = findServiceAccountKeyFile();
  if (!keyInfo) return { exists: false, error: 'Service account file not found' };

  try {
    const walletClient = getWalletApiClient(keyInfo.filePath);
    
    // Check if class already exists
    try {
      const existing = await walletClient.loyaltyclass.get({
        resourceId: CLASS_ID,
      });
      return { exists: true, data: existing.data };
    } catch (getErr) {
      if (getErr.code === 404) {
        console.log(`[GoogleWallet] Class ${CLASS_ID} tapılmadı, avtomatik yaradılır...`);
        const newClass = {
          id: CLASS_ID,
          issuerName: 'BestGroup.az',
          programName: 'BestGroup.az Club',
          reviewStatus: 'UNDER_REVIEW', // or APPROVED once verified
          hexBackgroundColor: '#1B4F72',
          programLogo: {
            sourceUri: {
              uri: 'https://bestgroup.az/logo.png',
            },
            contentDescription: {
              defaultValue: {
                language: 'az',
                value: 'BestGroup.az Loqosu',
              },
            },
          },
        };

        const created = await walletClient.loyaltyclass.insert({
          requestBody: newClass,
        });
        return { exists: true, created: true, data: created.data };
      }
      throw getErr;
    }
  } catch (error) {
    return { exists: false, error: error.message };
  }
}

module.exports = {
  ISSUER_ID,
  CLASS_ID,
  findServiceAccountKeyFile,
  generateWalletPassUrl,
  ensureLoyaltyClassExists,
  signGoogleWalletJwt,
};
