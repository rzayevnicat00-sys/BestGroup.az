/**
 * BestGroup.az - Firebase Cloud Functions
 * Handles Named-Database FCM Push Notifications, Server-Verified RBAC & Claims,
 * Atomic BestGroup Club Loyalty/Referral/Bonus Logic, Recovery Lookup, and Google Wallet JWT Signing.
 */

const { onDocumentCreated, onDocumentUpdated } = require("firebase-functions/v2/firestore");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const admin = require("firebase-admin");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");
const crypto = require("crypto");
const fs = require("fs");
const path = require("path");

admin.initializeApp();

const DATABASE_ID = "ai-studio-android-bestgrou-df5afb10-b34d-40ee-9167-c12ad5121ee5";
const db = getFirestore(DATABASE_ID);
const messaging = admin.messaging();

const SUPER_ADMIN_EMAILS = ["elmarmmdov1@gmail.com", "rzayevnicat00@gmail.com"];
const DEFAULT_ISSUER_ID = process.env.GOOGLE_WALLET_ISSUER_ID || "338800000023224689";
const DEFAULT_CLASS_ID = process.env.GOOGLE_WALLET_CLASS_ID || `${DEFAULT_ISSUER_ID}.en_yaxsi_grup_klubu_2026`;

function isSuperAdminEmail(email) {
  return SUPER_ADMIN_EMAILS.includes((email || "").trim().toLowerCase());
}

function isCallerSuperAdmin(auth) {
  return Boolean(
    auth &&
    auth.token &&
    auth.token.email_verified === true &&
    isSuperAdminEmail(auth.token.email)
  );
}

function isCallerAdmin(auth) {
  return Boolean(
    auth &&
    auth.token &&
    (isCallerSuperAdmin(auth) || auth.token.role === "admin" || auth.token.admin === true)
  );
}

function isCallerStaff(auth) {
  return Boolean(
    auth &&
    auth.token &&
    (
      isCallerAdmin(auth) ||
      auth.token.role === "manager" ||
      auth.token.role === "operator" ||
      auth.token.manager === true ||
      auth.token.operator === true
    )
  );
}

function generateReferralCode(userId) {
  const clean = (userId || "").replace(/[^a-zA-Z0-9]/g, "").slice(0, 5).toUpperCase();
  return clean ? `BG-${clean}` : `BG-${Math.floor(1000 + Math.random() * 9000)}`;
}

function generate16DigitCardNumber(userId) {
  const prefix = "8620";
  const cleanUser = userId || "BESTGROUP";
  let h1 = 0;
  for (let i = 0; i < cleanUser.length; i++) {
    h1 = (Math.imul(31, h1) + cleanUser.charCodeAt(i)) | 0;
  }
  let h2 = 0;
  for (let i = cleanUser.length - 1; i >= 0; i--) {
    h2 = (Math.imul(31, h2) + cleanUser.charCodeAt(i)) | 0;
  }
  const combined = `${Math.abs(h1)}${Math.abs(h2)}`.replace(/\D/g, "").padEnd(11, "3");
  const base15 = `${prefix}${combined.slice(0, 11)}`;
  let sum = 0;
  let alternate = true;
  for (let i = base15.length - 1; i >= 0; i--) {
    let n = parseInt(base15[i], 10);
    if (alternate) {
      n *= 2;
      if (n > 9) n -= 9;
    }
    sum += n;
    alternate = !alternate;
  }
  const checkDigit = (10 - (sum % 10)) % 10;
  return `${base15}${checkDigit}`;
}

function calculateTier(totalSpentAzn, completedOrdersCount) {
  if (totalSpentAzn >= 900 || completedOrdersCount >= 10) return { name: "PLATINUM", rate: 0.10 };
  if (totalSpentAzn >= 400 || completedOrdersCount >= 5) return { name: "GOLD", rate: 0.06 };
  if (totalSpentAzn >= 150 || completedOrdersCount >= 2) return { name: "SILVER", rate: 0.04 };
  return { name: "STANDARD", rate: 0.02 };
}

function formatAzTimestamp(epoch) {
  const d = new Date(epoch);
  const pad = (n) => String(n).padStart(2, "0");
  return `${pad(d.getDate())}.${pad(d.getMonth() + 1)}.${d.getFullYear()} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function formatAzDate(epoch) {
  const d = new Date(epoch);
  const pad = (n) => String(n).padStart(2, "0");
  return `${pad(d.getDate())}.${pad(d.getMonth() + 1)}.${d.getFullYear()}`;
}

function normalizePhoneLast9(raw) {
  const digits = String(raw || "").replace(/\D/g, "");
  return digits.length >= 9 ? digits.slice(-9) : digits;
}

/**
 * Helper: Send Push Notification to all active devices of target user(s)
 */
async function sendPushToUsers(userIds, payload) {
  if (!userIds || userIds.length === 0) return;

  const tokens = [];
  for (const uid of userIds) {
    const devicesSnap = await db.collection("users").doc(uid).collection("devices").where("active", "==", true).get();
    devicesSnap.forEach((doc) => {
      const data = doc.data();
      if (data.token) {
        tokens.push(data.token);
      }
    });
  }

  if (tokens.length === 0) return;

  const message = {
    notification: {
      title: payload.title,
      body: payload.body,
    },
    data: payload.data || {},
    tokens: tokens,
  };

  try {
    const response = await messaging.sendEachForMulticast(message);
    response.responses.forEach(async (resp, idx) => {
      if (!resp.success && resp.error) {
        const errCode = resp.error.code;
        if (
          errCode === "messaging/invalid-registration-token" ||
          errCode === "messaging/registration-token-not-registered"
        ) {
          const badToken = tokens[idx];
          for (const uid of userIds) {
            const badDevs = await db.collection("users").doc(uid).collection("devices").where("token", "==", badToken).get();
            badDevs.forEach((d) => d.ref.update({ active: false }));
          }
        }
      }
    });
  } catch (err) {
    console.error("Error sending push notification:", err);
  }
}

/**
 * Helper: Find all Admin, Manager, and Operator User IDs
 */
async function getStaffUserIds() {
  const staffIds = new Set();
  try {
    const staffSnap = await db.collection("users")
      .where("role", "in", ["admin", "manager", "operator", "ADMIN", "MANAGER", "OPERATOR"])
      .get();
    for (const doc of staffSnap.docs) {
      staffIds.add(doc.id);
    }

    const superSnap = await db.collection("users")
      .where("email", "in", SUPER_ADMIN_EMAILS)
      .get();
    for (const doc of superSnap.docs) {
      staffIds.add(doc.id);
    }
  } catch (e) {
    console.error("Failed to query staff IDs:", e);
  }
  return Array.from(staffIds);
}

/**
 * Idempotent internal order completion bonus award
 */
async function awardOrderBonusInternal(userId, orderId, orderAmountAzn) {
  if (!userId || !orderId || !(orderAmountAzn > 0)) return { awarded: false };

  const userRef = db.collection("users").doc(userId);
  const membershipRef = userRef.collection("club").doc("membership");
  const txId = `order_bonus_${orderId}`;
  const txRef = userRef.collection("bonus_transactions").doc(txId);

  let bonusMultiplier = 1.0;
  try {
    const campSnap = await db.collection("club_campaigns")
      .where("isActive", "==", true)
      .where("type", "==", "DOUBLE_BONUS")
      .limit(1)
      .get();
    if (!campSnap.empty) {
      const m = Number(campSnap.docs[0].data().bonusMultiplier || 1.0);
      if (m > 1.0) bonusMultiplier = m;
    }
  } catch (_) {}

  return await db.runTransaction(async (tx) => {
    const existingTx = await tx.get(txRef);
    if (existingTx.exists) {
      return { awarded: false, reason: "already_awarded" };
    }

    const memSnap = await tx.get(membershipRef);
    const epoch = Date.now();
    const curData = memSnap.exists ? memSnap.data() : {
      totalSpentAzn: 0,
      bonusBalanceAzn: 0,
      completedOrdersCount: 0,
      referralCode: generateReferralCode(userId),
      cardNumber: generate16DigitCardNumber(userId),
      referredUsersCount: 0,
      totalReferralBonusAzn: 0,
      tier: "STANDARD",
      createdAt: epoch,
    };

    const prevTierName = curData.tier || calculateTier(curData.totalSpentAzn || 0, curData.completedOrdersCount || 0).name;
    const prevTierInfo = calculateTier(curData.totalSpentAzn || 0, curData.completedOrdersCount || 0);
    const effectiveRate = prevTierInfo.rate * bonusMultiplier;
    const earnedBonus = Math.round(orderAmountAzn * effectiveRate * 100) / 100;

    const newTotalSpent = Math.round(((curData.totalSpentAzn || 0) + orderAmountAzn) * 100) / 100;
    const newCompletedCount = (curData.completedOrdersCount || 0) + 1;
    const newTier = calculateTier(newTotalSpent, newCompletedCount);

    let upgradeBonus = 0;
    if (newTier.name !== prevTierName) {
      if (newTier.name === "SILVER") upgradeBonus = 5.0;
      else if (newTier.name === "GOLD") upgradeBonus = 15.0;
      else if (newTier.name === "PLATINUM") upgradeBonus = 30.0;
    }

    const newBalance = Math.round(((curData.bonusBalanceAzn || 0) + earnedBonus + upgradeBonus) * 100) / 100;

    tx.set(txRef, {
      amountAzn: earnedBonus,
      isCredit: true,
      description: `Sifariş #${orderId.slice(-6).toUpperCase()} bonusu (${Math.round(effectiveRate * 100)}%)`,
      orderId,
      timestamp: formatAzTimestamp(epoch),
      timestampEpoch: epoch,
    });

    if (upgradeBonus > 0) {
      const upRef = userRef.collection("bonus_transactions").doc(`tier_up_${orderId}_${newTier.name}`);
      tx.set(upRef, {
        amountAzn: upgradeBonus,
        isCredit: true,
        description: `Təbriklər! ${newTier.name} səviyyəsinə yüksəliş bonusu`,
        orderId: "",
        timestamp: formatAzTimestamp(epoch + 1),
        timestampEpoch: epoch + 1,
      });
    }

    tx.set(membershipRef, {
      referralCode: curData.referralCode || generateReferralCode(userId),
      cardNumber: curData.cardNumber || generate16DigitCardNumber(userId),
      totalSpentAzn: newTotalSpent,
      completedOrdersCount: newCompletedCount,
      bonusBalanceAzn: newBalance,
      tier: newTier.name,
      referredUsersCount: curData.referredUsersCount || 0,
      totalReferralBonusAzn: curData.totalReferralBonusAzn || 0,
      updatedAt: epoch,
      createdAt: curData.createdAt || epoch,
    }, { merge: true });

    return { awarded: true, earnedBonus, upgradeBonus, newBalance, newTier: newTier.name };
  });
}

/**
 * A) Customer creates a new order
 */
exports.onOrderCreated = onDocumentCreated(
  { document: "orders/{orderId}", database: DATABASE_ID },
  async (event) => {
    const snap = event.data;
    if (!snap) return;
    const orderData = snap.data();
    const orderId = event.params.orderId;

    if (orderData._notifiedCreated) return;

    const staffIds = await getStaffUserIds();
    const orderNum = orderData.orderNumber || `#BG-2026-${orderId.substring(0, 4)}`;

    const payload = {
      title: "BestGroup.az • Yeni sifariş",
      body: `Yeni sifariş qəbul edildi: ${orderNum}`,
      data: {
        type: "new_order",
        orderId: orderId,
        orderNumber: orderNum,
      },
    };

    await sendPushToUsers(staffIds, payload);
    await snap.ref.set({ _notifiedCreated: true }, { merge: true });
  }
);

/**
 * B & C) New Message in Conversation
 */
exports.onMessageCreated = onDocumentCreated(
  { document: "conversations/{conversationId}/messages/{messageId}", database: DATABASE_ID },
  async (event) => {
    const snap = event.data;
    if (!snap) return;
    const msgData = snap.data();
    const conversationId = event.params.conversationId;
    const messageId = event.params.messageId;

    if (msgData._notified) return;

    const convSnap = await db.collection("conversations").doc(conversationId).get();
    if (!convSnap.exists) return;
    const convData = convSnap.data();

    const isStaffSender = msgData.senderRole === "staff" || msgData.senderRole === "admin";
    const customerId = convData.customerId || (conversationId.startsWith("support_") ? conversationId.replace("support_", "") : "");
    const orderId = convData.orderId;

    if (!isStaffSender) {
      const staffIds = await getStaffUserIds();
      const senderId = msgData.senderId || customerId;

      let customerName = msgData.senderName;
      if (!customerName || customerName === "Müştəri" || customerName.trim().length === 0) {
        if (senderId) {
          try {
            const userDoc = await db.collection("users").doc(senderId).get();
            if (userDoc.exists && userDoc.data().fullName) {
              customerName = userDoc.data().fullName;
            }
          } catch (_) {}
        }
      }
      const safeCustomerName = (customerName && customerName.trim().length > 0) ? customerName.trim() : "Müştəri";

      await sendPushToUsers(staffIds, {
        title: "Yeni mesaj",
        body: `${safeCustomerName} sizə yeni mesaj göndərdi.`,
        data: {
          type: "chat_message",
          conversationId: conversationId,
          orderId: orderId || "",
          userId: senderId,
          messageId: messageId,
        },
      });
    } else if (customerId) {
      await sendPushToUsers([customerId], {
        title: "BestGroup.az-dan yeni mesaj",
        body: "Dəstək komandası sizə yeni mesaj göndərdi.",
        data: {
          type: "chat_message",
          conversationId: conversationId,
          orderId: orderId || "",
          messageId: messageId,
        },
      });
    }

    await snap.ref.set({ _notified: true }, { merge: true });
  }
);

/**
 * D) Order status updated -> Push notification + idempotent Club bonus award when ready
 */
exports.onOrderStatusUpdated = onDocumentUpdated(
  { document: "orders/{orderId}", database: DATABASE_ID },
  async (event) => {
    const before = event.data.before.data();
    const after = event.data.after.data();
    const orderId = event.params.orderId;

    if (!before || !after) return;
    if (before.status === after.status) return;

    const customerId = after.userId || after.customerId;
    if (!customerId) return;

    const newStatus = (after.status || "").toLowerCase();
    let statusText = "Sifarişinizin statusu yeniləndi.";
    switch (newStatus) {
      case "pending":
      case "waiting":
        statusText = "Sifarişiniz qəbul üçün gözləyir.";
        break;
      case "accepted":
        statusText = "Sifarişiniz qəbul edildi.";
        break;
      case "in_progress":
        statusText = "Sifarişiniz hazırlanır.";
        break;
      case "ready":
        statusText = "Sifarişiniz hazırdır.";
        break;
      case "cancelled":
        statusText = "Sifarişiniz ləğv edildi.";
        break;
    }

    await sendPushToUsers([customerId], {
      title: `BestGroup.az • ${after.orderNumber || "Sifariş"}`,
      body: statusText,
      data: {
        type: "order_status_update",
        orderId: orderId,
        orderNumber: after.orderNumber || "",
        newStatus: after.status,
      },
    });

    if (newStatus === "ready") {
      const estimatedAmount = Math.max(
        Number(after.estimatedPriceAzn || 0),
        Math.max(Number(after.pageCount || 0) * 5.0, 35.0)
      );
      try {
        await awardOrderBonusInternal(customerId, orderId, estimatedAmount);
      } catch (err) {
        console.error(`Failed auto bonus award for order ${orderId}:`, err);
      }
    }
  }
);

/**
 * Sync Firebase Auth Custom Claims safely for verified superadmins and existing staff records.
 */
exports.syncStaffClaims = onCall({ region: "us-central1" }, async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "İstifadəçi təsdiqlənməyib.");
  }

  const uid = request.auth.uid;
  const userRecord = await admin.auth().getUser(uid);
  const email = (userRecord.email || "").toLowerCase();
  const userDoc = await db.collection("users").doc(uid).get();
  const docRole = userDoc.exists ? String(userDoc.data().role || "").toLowerCase() : "customer";

  let targetRole = null;
  if (userRecord.emailVerified && isSuperAdminEmail(email)) {
    targetRole = "admin";
  } else if (["manager", "operator"].includes(docRole)) {
    targetRole = docRole;
  } else if (docRole === "admin" && (userRecord.customClaims?.role === "admin" || userRecord.customClaims?.admin === true)) {
    targetRole = "admin";
  }

  if (!targetRole) {
    return { synced: false, role: "customer" };
  }

  const claims = { role: targetRole, [targetRole]: true };
  await admin.auth().setCustomUserClaims(uid, claims);
  await db.collection("users").doc(uid).set({ role: targetRole }, { merge: true });
  return { synced: true, role: targetRole };
});

/**
 * Secure Admin Role Assignment (only verified Admins/Superadmins)
 */
exports.setUserRole = onCall({ region: "us-central1" }, async (request) => {
  if (!isCallerAdmin(request.auth)) {
    throw new HttpsError("permission-denied", "Yalnız Admin digər istifadəçilərə rol təyin edə bilər.");
  }

  const targetUid = String(request.data?.targetUid || "").trim();
  const normalizedRole = String(request.data?.role || "").toLowerCase().trim();
  const validRoles = ["admin", "manager", "operator", "customer"];

  if (!targetUid || !validRoles.includes(normalizedRole)) {
    throw new HttpsError("invalid-argument", "targetUid və etibarlı rol vacibdir.");
  }

  const targetUserRecord = await admin.auth().getUser(targetUid);
  if (normalizedRole === "admin" && !isSuperAdminEmail(targetUserRecord.email)) {
    throw new HttpsError(
      "permission-denied",
      "Admin rolu yalnız təsdiqlənmiş superadmin hesablarına təyin edilə bilər."
    );
  }

  const claims = { role: normalizedRole };
  if (normalizedRole !== "customer") {
    claims[normalizedRole] = true;
  }

  await admin.auth().setCustomUserClaims(targetUid, claims);
  await db.collection("users").doc(targetUid).set({ role: normalizedRole }, { merge: true });

  await db.collection("admin_audit_logs").add({
    action: "SET_USER_ROLE",
    adminId: request.auth.uid,
    adminEmail: request.auth.token?.email || "",
    targetUserId: targetUid,
    details: `Rol '${normalizedRole}' olaraq təyin edildi`,
    createdAtEpoch: Date.now(),
  });

  return { success: true, message: `İstifadəçiyə '${normalizedRole}' rolu təyin edildi.` };
});

/**
 * Initialize BestGroup Club membership idempotently server-side
 */
exports.initializeClubMembership = onCall({ region: "us-central1" }, async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Giriş tələb olunur.");
  }
  const uid = request.auth.uid;
  const userRef = db.collection("users").doc(uid);
  const memRef = userRef.collection("club").doc("membership");

  return await db.runTransaction(async (tx) => {
    const snap = await tx.get(memRef);
    if (snap.exists) {
      return { created: false, membership: snap.data() };
    }
    const epoch = Date.now();
    const initial = {
      totalSpentAzn: 0.0,
      bonusBalanceAzn: 5.0,
      completedOrdersCount: 0,
      referralCode: generateReferralCode(uid),
      cardNumber: generate16DigitCardNumber(uid),
      referredUsersCount: 0,
      totalReferralBonusAzn: 0.0,
      tier: "STANDARD",
      createdAt: epoch,
    };
    tx.set(memRef, initial);
    tx.set(userRef.collection("bonus_transactions").doc(`welcome_${uid}`), {
      amountAzn: 5.0,
      isCredit: true,
      description: "Qoşulma bonusu (Xoş gəldiniz!)",
      orderId: "",
      timestamp: formatAzTimestamp(epoch),
      timestampEpoch: epoch,
    });
    return { created: true, membership: initial };
  });
});

/**
 * Redeem user Club bonus atomically server-side
 */
exports.redeemClubBonus = onCall({ region: "us-central1" }, async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Giriş tələb olunur.");
  }
  const uid = request.auth.uid;
  const amountAzn = Math.round(Number(request.data?.amountAzn || 0) * 100) / 100;
  const orderId = String(request.data?.orderId || "").trim();
  const description = String(request.data?.description || "Sifariş üçün bonus endirimi istifadə edildi").trim();

  if (!(amountAzn > 0)) {
    throw new HttpsError("invalid-argument", "Məbləğ müsbət olmalıdır.");
  }

  const userRef = db.collection("users").doc(uid);
  const memRef = userRef.collection("club").doc("membership");

  return await db.runTransaction(async (tx) => {
    const memSnap = await tx.get(memRef);
    if (!memSnap.exists) {
      throw new HttpsError("failed-precondition", "Club üzvlüyü tapılmadı.");
    }
    const currentBalance = Number(memSnap.data().bonusBalanceAzn || 0);
    if (currentBalance < amountAzn) {
      throw new HttpsError("failed-precondition", "Bonus balansı kifayət deyil.");
    }
    const newBalance = Math.round((currentBalance - amountAzn) * 100) / 100;
    const epoch = Date.now();

    tx.update(memRef, { bonusBalanceAzn: newBalance, updatedAt: epoch });
    tx.set(userRef.collection("bonus_transactions").doc(crypto.randomUUID()), {
      amountAzn,
      isCredit: false,
      description,
      orderId,
      timestamp: formatAzTimestamp(epoch),
      timestampEpoch: epoch,
    });

    return { success: true, newBalance };
  });
});

/**
 * Staff or ready-order owner trigger for idempotent order completion bonus
 */
exports.awardOrderCompletionBonus = onCall({ region: "us-central1" }, async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Giriş tələb olunur.");
  }
  const userId = String(request.data?.userId || "").trim();
  const orderId = String(request.data?.orderId || "").trim();

  if (!userId || !orderId) {
    throw new HttpsError("invalid-argument", "userId və orderId tələb olunur.");
  }

  if (!isCallerStaff(request.auth) && request.auth.uid !== userId) {
    throw new HttpsError("permission-denied", "Bu əməliyyat üçün icazəniz yoxdur.");
  }

  const orderSnap = await db.collection("orders").doc(orderId).get();
  if (!orderSnap.exists) {
    throw new HttpsError("not-found", "Sifariş tapılmadı.");
  }
  const orderData = orderSnap.data();
  if (orderData.userId !== userId && orderData.customerId !== userId) {
    throw new HttpsError("permission-denied", "Sifariş istifadəçiyə məxsus deyil.");
  }
  if (String(orderData.status || "").toLowerCase() !== "ready") {
    throw new HttpsError("failed-precondition", "Bonus yalnız tamamlanmış (ready) sifarişlərə verilir.");
  }

  const verifiedAmount = Math.max(
    Number(orderData.estimatedPriceAzn || 0),
    Math.max(Number(orderData.pageCount || 0) * 5.0, 35.0)
  );
  return await awardOrderBonusInternal(userId, orderId, verifiedAmount);
});

/**
 * Staff/Admin manual bonus adjustment with server-side validation & audit log
 */
exports.adminAdjustBonus = onCall({ region: "us-central1" }, async (request) => {
  if (!isCallerStaff(request.auth)) {
    throw new HttpsError("permission-denied", "Yalnız səlahiyyətli əməkdaşlar bonus redaktə edə bilər.");
  }

  const userId = String(request.data?.userId || "").trim();
  const amountAzn = Math.round(Number(request.data?.amountAzn || 0) * 100) / 100;
  const isCredit = Boolean(request.data?.isCredit);
  const reason = String(request.data?.reason || "").trim();

  if (!userId || !(amountAzn > 0) || !reason) {
    throw new HttpsError("invalid-argument", "İstifadəçi, müsbət məbləğ və səbəb vacibdir.");
  }

  const userRef = db.collection("users").doc(userId);
  const memRef = userRef.collection("club").doc("membership");
  const adminEmail = request.auth.token?.email || "staff";

  const result = await db.runTransaction(async (tx) => {
    const memSnap = await tx.get(memRef);
    const epoch = Date.now();
    const curBal = memSnap.exists ? Number(memSnap.data().bonusBalanceAzn || 0) : 0;
    const newBal = isCredit
      ? Math.round((curBal + amountAzn) * 100) / 100
      : Math.max(0, Math.round((curBal - amountAzn) * 100) / 100);

    tx.set(memRef, {
      bonusBalanceAzn: newBal,
      updatedAt: epoch,
    }, { merge: true });

    tx.set(userRef.collection("bonus_transactions").doc(crypto.randomUUID()), {
      amountAzn,
      isCredit,
      description: isCredit
        ? `Admin tərəfindən bonus əlavə edildi (${reason})`
        : `Admin tərəfindən bonus silindi (${reason})`,
      orderId: "",
      adminAudit: `Staff: ${adminEmail} | Səbəb: ${reason}`,
      timestamp: formatAzTimestamp(epoch),
      timestampEpoch: epoch,
    });

    return { success: true, newBalance: newBal };
  });

  await db.collection("admin_audit_logs").add({
    action: "ADMIN_ADJUST_BONUS",
    adminId: request.auth.uid,
    adminEmail,
    targetUserId: userId,
    details: `${isCredit ? "+" : "-"}${amountAzn} AZN (${reason})`,
    createdAtEpoch: Date.now(),
  });

  return result;
});

/**
 * Atomic referral code redemption without client-side collectionGroup scans
 */
exports.applyReferralCode = onCall({ region: "us-central1" }, async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Giriş tələb olunur.");
  }

  const newUserId = request.auth.uid;
  const cleanCode = String(request.data?.referralCode || "").trim().toUpperCase();
  const newUserName = String(request.data?.newUserName || request.auth.token?.name || "Dost").trim();

  if (!cleanCode) {
    throw new HttpsError("invalid-argument", "Dəvət kodu boşdur.");
  }

  const membersQuery = await db.collectionGroup("club")
    .where("referralCode", "==", cleanCode)
    .limit(1)
    .get();

  if (membersQuery.empty) {
    throw new HttpsError("not-found", "Daxil edilən dəvət kodu tapılmadı.");
  }

  const referrerDoc = membersQuery.docs[0];
  const referrerUserId = referrerDoc.ref.parent.parent ? referrerDoc.ref.parent.parent.id : "";
  if (!referrerUserId || referrerUserId === newUserId) {
    throw new HttpsError("failed-precondition", "Özünüzü dəvət edə bilməzsiniz.");
  }

  const newUserMemRef = db.collection("users").doc(newUserId).collection("club").doc("membership");
  const referrerMemRef = db.collection("users").doc(referrerUserId).collection("club").doc("membership");
  const referralRef = db.collection("users").doc(referrerUserId).collection("club_referrals").doc(`ref_${newUserId}`);

  await db.runTransaction(async (tx) => {
    const newMemSnap = await tx.get(newUserMemRef);
    if (newMemSnap.exists && newMemSnap.data().referredByCode) {
      throw new HttpsError("already-exists", "Artıq dəvət kodu tətbiq edilib.");
    }
    const existingRef = await tx.get(referralRef);
    if (existingRef.exists) {
      throw new HttpsError("already-exists", "Bu dəvət artıq qeydə alınıb.");
    }

    const epoch = Date.now();
    const curNewBal = newMemSnap.exists ? Number(newMemSnap.data().bonusBalanceAzn || 0) : 0;

    tx.set(referralRef, {
      invitedUserId: newUserId,
      invitedUserName: newUserName,
      status: "REGISTERED",
      joinedDate: formatAzDate(epoch),
      bonusEarnedAzn: 5.0,
      createdAtEpoch: epoch,
    });

    tx.set(newUserMemRef, {
      referredByCode: cleanCode,
      referredByUserId: referrerUserId,
      bonusBalanceAzn: Math.round((curNewBal + 5.0) * 100) / 100,
      referralCode: (newMemSnap.exists && newMemSnap.data().referralCode) || generateReferralCode(newUserId),
      cardNumber: (newMemSnap.exists && newMemSnap.data().cardNumber) || generate16DigitCardNumber(newUserId),
      updatedAt: epoch,
    }, { merge: true });

    tx.set(db.collection("users").doc(newUserId).collection("bonus_transactions").doc(`ref_welcome_${newUserId}`), {
      amountAzn: 5.0,
      isCredit: true,
      description: `Dost dəvəti ilə qeydiyyat bonusu (${cleanCode})`,
      orderId: "",
      timestamp: formatAzTimestamp(epoch),
      timestampEpoch: epoch,
    });

    tx.set(referrerMemRef, {
      referredUsersCount: FieldValue.increment(1),
      updatedAt: epoch,
    }, { merge: true });
  });

  return { success: true, referrerUserId };
});

/**
 * Exact-match account lookup for phone login / password recovery without exposing user tables
 */
exports.lookupAccountForRecovery = onCall({ region: "us-central1" }, async (request) => {
  const rawQuery = String(request.data?.query || "").trim();
  if (!rawQuery) {
    return { found: false };
  }

  let matchedDoc = null;
  if (rawQuery.includes("@")) {
    const cleanEmail = rawQuery.toLowerCase();
    const snap = await db.collection("users").where("email", "==", cleanEmail).limit(1).get();
    if (!snap.empty) {
      matchedDoc = snap.docs[0];
    } else {
      try {
        const authUser = await admin.auth().getUserByEmail(cleanEmail);
        return {
          found: true,
          uid: authUser.uid,
          email: authUser.email || cleanEmail,
          phone: authUser.phoneNumber || "",
          fullName: authUser.displayName || "İstifadəçi",
          phoneVerified: Boolean(authUser.phoneNumber),
        };
      } catch (_) {}
    }
  } else {
    const targetDigits = normalizePhoneLast9(rawQuery);
    if (targetDigits.length < 7) {
      return { found: false };
    }
    const candidates = [
      rawQuery,
      `+994${targetDigits}`,
      `0${targetDigits}`,
      targetDigits,
    ];
    for (const candidate of candidates) {
      const snap = await db.collection("users").where("phone", "==", candidate).limit(1).get();
      if (!snap.empty) {
        matchedDoc = snap.docs[0];
        break;
      }
    }
    if (!matchedDoc) {
      try {
        const authUser = await admin.auth().getUserByPhoneNumber(`+994${targetDigits}`);
        return {
          found: true,
          uid: authUser.uid,
          email: authUser.email || "",
          phone: authUser.phoneNumber || `+994${targetDigits}`,
          fullName: authUser.displayName || "İstifadəçi",
          phoneVerified: true,
        };
      } catch (_) {}
    }
  }

  if (!matchedDoc) {
    return { found: false };
  }

  const data = matchedDoc.data();
  return {
    found: true,
    uid: matchedDoc.id,
    email: data.email || "",
    phone: data.phone || "",
    fullName: data.fullName || data.name || "İstifadəçi",
    phoneVerified: Boolean(data.phoneVerified),
  };
});

/**
 * Server-side RS256 Google Wallet Loyalty JWT signing.
 * Private key is read ONLY from server environment/secrets (`GOOGLE_WALLET_SA_KEY_JSON`).
 */
exports.createGoogleWalletPassUrl = onCall({ region: "us-central1" }, async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Google Wallet kartı yaratmaq üçün daxil olun.");
  }

  let credentials = null;
  if (process.env.GOOGLE_WALLET_SA_KEY_JSON) {
    credentials = JSON.parse(process.env.GOOGLE_WALLET_SA_KEY_JSON);
  } else if (process.env.GOOGLE_WALLET_SA_KEY_PATH && fs.existsSync(process.env.GOOGLE_WALLET_SA_KEY_PATH)) {
    credentials = JSON.parse(fs.readFileSync(path.resolve(process.env.GOOGLE_WALLET_SA_KEY_PATH), "utf8"));
  }

  if (!credentials || !credentials.private_key || !credentials.client_email) {
    throw new HttpsError(
      "failed-precondition",
      "Google Wallet server açarı (GOOGLE_WALLET_SA_KEY_JSON) konfiqurasiya edilməyib."
    );
  }

  const uid = request.auth.uid;
  const userDoc = await db.collection("users").doc(uid).get();
  const clubDoc = await db.collection("users").doc(uid).collection("club").doc("membership").get();

  const userData = userDoc.exists ? userDoc.data() : {};
  const clubData = clubDoc.exists ? clubDoc.data() : {};

  const customerName = String(
    userData.fullName || request.data?.customerName || request.auth.token?.name || "BestGroup Üzvü"
  ).trim();
  const cardNumber = String(clubData.cardNumber || request.data?.cardNumber || generate16DigitCardNumber(uid))
    .replace(/\D/g, "")
    .padEnd(16, "7")
    .slice(0, 16);
  const referralCode = String(clubData.referralCode || generateReferralCode(uid)).trim().toUpperCase();
  const bonusBalance = Number(clubData.bonusBalanceAzn ?? 0).toFixed(2);
  const tier = String(
    clubData.tier || calculateTier(Number(clubData.totalSpentAzn || 0), Number(clubData.completedOrdersCount || 0)).name
  );

  const objectSuffix = `bestgroup_vip_${uid.replace(/[^a-zA-Z0-9_]/g, "_")}`;
  const objectId = `${DEFAULT_ISSUER_ID}.${objectSuffix}`;

  const loyaltyObject = {
    id: objectId,
    classId: DEFAULT_CLASS_ID,
    state: "ACTIVE",
    accountName: customerName,
    accountId: referralCode.startsWith("BG-") ? referralCode : `BG-${referralCode}`,
    loyaltyPoints: {
      label: "BestGroup Coins",
      balance: {
        string: `${bonusBalance} ₼`,
      },
    },
    barcode: {
      type: "CODE_128",
      value: cardNumber,
      alternateText: cardNumber.replace(/(\d{4})/g, "$1 ").trim(),
    },
    hexBackgroundColor: "#0B2545",
    textModulesData: [
      { id: "tier", header: "ÜZVLÜK SƏVİYYƏSİ", body: tier },
      { id: "referral", header: "DƏVƏT KODU", body: referralCode },
      { id: "support", header: "RƏSMİ PORTAL", body: "bestgroup.az/club" },
    ],
  };

  const payload = {
    iss: credentials.client_email,
    aud: "google",
    typ: "savetowallet",
    iat: Math.floor(Date.now() / 1000),
    origins: ["https://bestgroup.az"],
    payload: {
      loyaltyObjects: [loyaltyObject],
    },
  };

  const b64u = (obj) => Buffer.from(JSON.stringify(obj)).toString("base64url");
  const signingInput = `${b64u({ alg: "RS256", typ: "JWT" })}.${b64u(payload)}`;
  const signer = crypto.createSign("RSA-SHA256");
  signer.update(signingInput);
  signer.end();
  const signature = signer.sign(credentials.private_key).toString("base64url");

  return {
    success: true,
    saveUrl: `https://pay.google.com/gp/v/save/${signingInput}.${signature}`,
  };
});
