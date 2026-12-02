# BestGroup.az - Google Wallet API Server və JWT Generasiyası

Bu layihə **Google Wallet API (REST v1)** üçün rəsmi `https://pay.google.com/gp/v/save/<jwt>` saxlama linklərini generasiya edən Node.js / Express server və skriptidir.

---

## 📌 Qeydiyyat Məlumatları
- **Emitent ID (Issuer ID):** `338800000023224689`
- **Class ID (Loyalty Class):** `338800000023224689.en_yaxsi_grup_klubu_2026`

---

## 🚀 Quraşdırma və İşə Salma

### 1. Açar faylını əlavə edin
Google Cloud Console-dan yüklədiyiniz xidmət hesabı (Service Account) faylını (`service-account.json` və ya `gen-lang-client-0453632710-51cb817bbc80.json`) bu qovluğa (`wallet-server/`) köçürün.

### 2. Asılılıqları quraşdırın
```bash
npm install
```

### 3. Test etmək (Terminaldan birbaşa)
Serveri açmadan, birbaşa terminalda test etmək üçün:
```bash
node generate-pass.js
```
Və ya xüsusi parametrlərlə:
```bash
node generate-pass.js "Elmar Abdullayev" "10.00 ₼" "BG-BG-1NRDL" "Standard"
```

Skript dərhal RS256 ilə imzalanmış rəsmi **Google Wallet linkini** terminala çıxaracaq:
```
https://pay.google.com/gp/v/save/eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9...
```

---

## 🌐 Express Serveri İşə Salmaq

Serveri işə salmaq üçün:
```bash
npm start
```
Server `http://localhost:3000` ünvanında işləyəcək.

---

## 📡 API Endpointləri

### 1. Rəsmi Save URL Generasiyası (POST)
**Endpoint:** `POST /api/wallet/create-save-url`  
**Headers:** `Content-Type: application/json`  
**Request Body:**
```json
{
  "customerName": "Elmar Abdullayev",
  "balance": "10.00 ₼",
  "barcode": "BG-BG-1NRDL",
  "tier": "Standard",
  "referralCode": "BG-1NRDL"
}
```

**Uğurlu Cavab (JSON):**
```json
{
  "success": true,
  "saveUrl": "https://pay.google.com/gp/v/save/eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9...",
  "jwt": "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9...",
  "objectId": "338800000023224689.obj_BG_BG_1NRDL",
  "classId": "338800000023224689.en_yaxsi_grup_klubu_2026",
  "issuerId": "338800000023224689",
  "customerName": "Elmar Abdullayev",
  "balance": "10.00 ₼",
  "barcode": "BG-BG-1NRDL"
}
```

### 2. Brauzerdə Test Etmək (GET)
Brauzerdə birbaşa açmaq üçün:
```
http://localhost:3000/api/wallet/test-pass
```
Və ya kartı birbaşa Google Wallet-də açmaq üçün yönləndirmə:
```
http://localhost:3000/api/wallet/test-pass?redirect=true
```

### 3. Class Vəziyyətini Yoxlamaq (GET)
googleapis vasitəsilə Google Wallet serverlərində `338800000023224689.en_yaxsi_grup_klubu_2026` sinfinin mövcudluğunu yoxlamaq:
```
http://localhost:3000/api/wallet/verify-class
```

---

## 🔒 Təhlükəsizlik və Memarlıq
1. Tokenlər Google Wallet API-nin tələb etdiyi kimi **RS256** alqoritmi və Service Account-un gizli açarı (`private_key`) ilə imzalanır.
2. Bu sayədə Android tətbiqində `com.google.android.gms.PayActivity` xətası baş vermir və kart rəsmi şəkildə Google Wallet-ə əlavə edilir.
