const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "gen-lang-client-0453632710";
const ALICE_UID = "alice_student_1";
const BOB_UID = "bob_student_2";
const STAFF_UID = "operator_staff_1";
const ADMIN_UID = "superadmin_1";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function aliceCtx() {
  return testEnv.authenticatedContext(ALICE_UID, {
    email: "alice@example.com",
    email_verified: true,
    role: "customer",
  });
}

function bobCtx() {
  return testEnv.authenticatedContext(BOB_UID, {
    email: "bob@example.com",
    email_verified: true,
    role: "customer",
  });
}

function staffCtx(role = "operator") {
  return testEnv.authenticatedContext(STAFF_UID, {
    email: "operator@bestgroup.az",
    email_verified: true,
    role,
    [role]: true,
  });
}

function verifiedSuperAdminCtx() {
  return testEnv.authenticatedContext(ADMIN_UID, {
    email: "rzayevnicat00@gmail.com",
    email_verified: true,
  });
}

function unverifiedSuperAdminSpoofCtx() {
  return testEnv.authenticatedContext("spoof_uid", {
    email: "rzayevnicat00@gmail.com",
    email_verified: false,
  });
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

// =========================================================================
// 1. UNAUTHENTICATED ACCESS DENIAL
// =========================================================================

test("Unauthenticated users cannot read/write private collections", async () => {
  const db = testEnv.unauthenticatedContext().firestore();

  await assertFails(db.collection("users").doc(ALICE_UID).get());
  await assertFails(db.collection("users").get());
  await assertFails(db.collection("orders").get());
  await assertFails(db.collection("conversations").get());
  await assertFails(db.collection("admin_audit_logs").get());
  await assertFails(
    db.collection("orders").doc("ord_unauth").set({
      userId: ALICE_UID,
      status: "waiting",
    })
  );
  // Public catalog & announcements remain readable
  await assertSucceeds(db.collection("services").get());
  await assertSucceeds(db.collection("stories").get());
});

// =========================================================================
// 2. USERS COLLECTION: PRIVACY & PRIVILEGE ESCALATION PREVENTION
// =========================================================================

test("Customer can register as customer, read/update own profile, and CANNOT escalate role", async () => {
  const aliceDb = aliceCtx().firestore();
  const bobDb = bobCtx().firestore();

  // Self-registration with role == 'admin' must FAIL
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      id: ALICE_UID,
      fullName: "Alice",
      email: "alice@example.com",
      role: "admin",
    })
  );

  // Self-registration with isSuperAdmin: true must FAIL
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      id: ALICE_UID,
      fullName: "Alice",
      email: "alice@example.com",
      role: "customer",
      isSuperAdmin: true,
    })
  );

  // Valid customer registration succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      id: ALICE_UID,
      fullName: "Alice Aliyeva",
      email: "alice@example.com",
      phone: "+994501112233",
      role: "customer",
      isSuperAdmin: false,
    })
  );

  // Cross-user profile read/write fails
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(aliceDb.collection("users").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({ fullName: "Hacked" })
  );

  // Owner updating safe profile fields succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      fullName: "Alice Mammadova",
      university: "BDU",
    })
  );

  // Owner attempting to escalate own role via update must FAIL
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({ role: "admin" })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({ role: "manager" })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({ isSuperAdmin: true })
  );
});

test("Unverified superadmin email spoof is rejected; verified superadmin is authorized", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(ALICE_UID).set({
      fullName: "Alice",
      role: "customer",
    });
  });

  const spoofDb = unverifiedSuperAdminSpoofCtx().firestore();
  await assertFails(spoofDb.collection("users").doc(ALICE_UID).get());
  await assertFails(spoofDb.collection("users").doc(ALICE_UID).update({ role: "admin" }));

  const adminDb = verifiedSuperAdminCtx().firestore();
  await assertSucceeds(adminDb.collection("users").doc(ALICE_UID).get());
  await assertSucceeds(adminDb.collection("users").doc(ALICE_UID).update({ role: "operator" }));
});

test("User subcollections (devices, sessions, login_history, notifications, academy_progress) are isolated", async () => {
  const aliceDb = aliceCtx().firestore();
  const bobDb = bobCtx().firestore();

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("devices").doc("dev_1").set({
      token: "fcm_token_123",
      active: true,
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("academy_progress").doc("read_articles").set({
      ids: ["art_1"],
    })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("login_history").doc("lh_1").set({
      deviceName: "Pixel",
      timestampEpoch: Date.now(),
    })
  );
  // login_history is append-only (customer cannot tamper with existing history)
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("login_history").doc("lh_1").update({
      deviceName: "Tampered",
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("login_history").doc("lh_1").delete()
  );

  // Bob cannot read Alice's subcollections
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("devices").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("academy_progress").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("login_history").get());
});

// =========================================================================
// 3. BESTGROUP CLUB: SERVER-SIDE INTEGRITY & BONUS PROTECTION
// =========================================================================

test("Club balances, bonus_transactions, referrals, and collectionGroup scans are protected", async () => {
  const aliceDb = aliceCtx().firestore();
  const bobDb = bobCtx().firestore();
  const staffDb = staffCtx("manager").firestore();

  // Customer cannot create inflated club membership balance
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("club").doc("membership").set({
      bonusBalanceAzn: 5000.0,
      totalSpentAzn: 0.0,
      completedOrdersCount: 0,
      referredUsersCount: 0,
      totalReferralBonusAzn: 0.0,
      tier: "PLATINUM",
    })
  );

  // Standard 5 AZN initial profile creation succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("club").doc("membership").set({
      bonusBalanceAzn: 5.0,
      totalSpentAzn: 0.0,
      completedOrdersCount: 0,
      referredUsersCount: 0,
      totalReferralBonusAzn: 0.0,
      referralCode: "BG-ALICE",
      cardNumber: "8620000000000001",
    })
  );

  // Customer can update cardNumber ONLY, never bonusBalanceAzn or tier
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("club").doc("membership").update({
      cardNumber: "8620000000000002",
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("club").doc("membership").update({
      bonusBalanceAzn: 999.0,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("club").doc("membership").update({
      tier: "PLATINUM",
    })
  );

  // Customer cannot mint bonus_transactions or club_referrals
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("bonus_transactions").doc("tx_fake").set({
      amountAzn: 100.0,
      isCredit: true,
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("club_referrals").doc("ref_fake").set({
      bonusEarnedAzn: 50.0,
    })
  );

  // Cross-user Club access and collectionGroup scan denied for customer
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("club").doc("membership").get());
  await assertFails(aliceDb.collectionGroup("club").get());

  // Staff CAN access collectionGroup and bonus writes
  await assertSucceeds(staffDb.collectionGroup("club").get());
  await assertSucceeds(
    staffDb.collection("users").doc(ALICE_UID).collection("bonus_transactions").doc("tx_staff").set({
      amountAzn: 10.0,
      isCredit: true,
      description: "Staff credit",
    })
  );
});

// =========================================================================
// 4. ORDERS COLLECTION: ISOLATION & PRICE/STATUS TAMPERING PREVENTION
// =========================================================================

test("Orders protect price/status/staff fields and isolate queries by owner", async () => {
  const aliceDb = aliceCtx().firestore();
  const bobDb = bobCtx().firestore();
  const staffDb = staffCtx("operator").firestore();

  // Order creation with accepted status or foreign userId fails
  await assertFails(
    aliceDb.collection("orders").doc("ord_bad_status").set({
      userId: ALICE_UID,
      status: "ready",
      topic: "Fake completed order",
    })
  );
  await assertFails(
    bobDb.collection("orders").doc("ord_spoof").set({
      userId: ALICE_UID,
      status: "waiting",
      topic: "Spoof",
    })
  );

  // Valid customer order matching Kotlin FirestoreOrderService payload
  await assertSucceeds(
    aliceDb.collection("orders").doc("ord_1").set({
      orderId: "ord_1",
      orderNumber: "#BG-2026-1001",
      userId: ALICE_UID,
      customerId: ALICE_UID,
      serviceType: "DIPLOMA",
      topic: "Diplom isi movzusu",
      status: "waiting",
      progressPercent: 15,
      estimatedPriceAzn: 150,
      files: [],
      statusHistory: [],
    })
  );

  // Filtered query by userId succeeds; unfiltered scan fails for customer
  await assertSucceeds(aliceDb.collection("orders").where("userId", "==", ALICE_UID).get());
  await assertFails(aliceDb.collection("orders").get());

  // Customer can attach files or add review, but CANNOT tamper price, status, or staff assignment
  await assertSucceeds(
    aliceDb.collection("orders").doc("ord_1").update({
      files: [{ id: "f1", name: "plan.pdf" }],
      notes: "Xahis edirem APA 7 ile yazilsin",
    })
  );
  await assertFails(
    aliceDb.collection("orders").doc("ord_1").update({ estimatedPriceAzn: 1 })
  );
  await assertFails(
    aliceDb.collection("orders").doc("ord_1").update({ status: "ready" })
  );
  await assertFails(
    aliceDb.collection("orders").doc("ord_1").update({ assignedStaffId: STAFF_UID })
  );

  // Cross-user read/update fails
  await assertFails(bobDb.collection("orders").doc("ord_1").get());
  await assertFails(bobDb.collection("orders").doc("ord_1").update({ notes: "Hijack" }));

  // Verified staff can read all orders and update status/price
  await assertSucceeds(staffDb.collection("orders").get());
  await assertSucceeds(
    staffDb.collection("orders").doc("ord_1").update({
      status: "accepted",
      assignedStaffId: STAFF_UID,
    })
  );
});

// =========================================================================
// 5. CONVERSATIONS, MESSAGES & ROOT NOTIFICATIONS: CHAT ISOLATION
// =========================================================================

test("Conversations and messages isolate participants and block sender spoofing", async () => {
  const aliceDb = aliceCtx().firestore();
  const bobDb = bobCtx().firestore();
  const staffDb = staffCtx("operator").firestore();

  // Valid customer support conversation matching FirestoreChatService
  const convId = `support_${ALICE_UID}`;
  await assertSucceeds(
    aliceDb.collection("conversations").doc(convId).set({
      conversationId: convId,
      customerId: ALICE_UID,
      assignedStaffId: null,
      orderId: null,
      title: "BestGroup.az Musteri Xidmetleri",
      status: "active",
      unreadForCustomer: 0,
      unreadForStaff: 0,
    })
  );

  // Bob cannot create conversation claiming Alice or read Alice's chat
  await assertFails(
    bobDb.collection("conversations").doc(`support_spoof`).set({
      conversationId: `support_spoof`,
      customerId: ALICE_UID,
      status: "active",
    })
  );
  await assertFails(bobDb.collection("conversations").doc(convId).get());
  await assertFails(bobDb.collection("conversations").get());

  // Customer sends valid message
  await assertSucceeds(
    aliceDb.collection("conversations").doc(convId).collection("messages").doc("msg_1").set({
      messageId: "msg_1",
      conversationId: convId,
      senderId: ALICE_UID,
      senderRole: "customer",
      text: "Salam, sifarisimle bagli sualim var.",
      isRead: false,
    })
  );

  // Customer cannot spoof senderRole: 'staff' or another senderId
  await assertFails(
    aliceDb.collection("conversations").doc(convId).collection("messages").doc("msg_spoof").set({
      messageId: "msg_spoof",
      conversationId: convId,
      senderId: ALICE_UID,
      senderRole: "staff",
      text: "Spoofed staff msg",
    })
  );

  // Bob cannot read or post in Alice's conversation
  await assertFails(
    bobDb.collection("conversations").doc(convId).collection("messages").get()
  );
  await assertFails(
    bobDb.collection("conversations").doc(convId).collection("messages").doc("msg_bob").set({
      messageId: "msg_bob",
      conversationId: convId,
      senderId: BOB_UID,
      senderRole: "customer",
      text: "Intrusion",
    })
  );

  // Staff can read & reply in Alice's conversation
  await assertSucceeds(
    staffDb.collection("conversations").doc(convId).collection("messages").doc("msg_staff").set({
      messageId: "msg_staff",
      conversationId: convId,
      senderId: STAFF_UID,
      senderRole: "staff",
      text: "Salam! Buyurun, dinleyirik.",
      isRead: false,
    })
  );

  // Root notification alert from customer to admin (matching FirestoreChatService) succeeds
  await assertSucceeds(
    aliceDb.collection("notifications").doc("notif_1").set({
      forAdmin: true,
      senderId: ALICE_UID,
      title: "Yeni mesaj",
    })
  );
  // Spoofing another senderId in root notification fails
  await assertFails(
    bobDb.collection("notifications").doc("notif_spoof").set({
      forAdmin: true,
      senderId: ALICE_UID,
      title: "Spoof",
    })
  );
});

// =========================================================================
// 6. STORIES & ADMIN AUDIT LOGS: IMMUTABILITY & STAFF-ONLY CONTROLS
// =========================================================================

test("Stories restrict creation/deletion to staff; customers can only record own view", async () => {
  const aliceDb = aliceCtx().firestore();
  const staffDb = staffCtx("admin").firestore();

  await assertFails(
    aliceDb.collection("stories").doc("st_fake").set({
      createdBy: ALICE_UID,
      mediaUrl: "https://evil.test/x.jpg",
      isActive: true,
      viewedUserIds: [],
    })
  );

  await assertSucceeds(
    staffDb.collection("stories").doc("st_1").set({
      createdBy: STAFF_UID,
      mediaUrl: "https://firebasestorage.googleapis.com/example.jpg",
      isActive: true,
      viewedUserIds: [],
    })
  );

  // Customer can mark self as viewed
  await assertSucceeds(
    aliceDb.collection("stories").doc("st_1").update({
      viewedUserIds: [ALICE_UID],
    })
  );

  // Customer cannot alter caption, isActive, or spoof another viewer
  await assertFails(
    aliceDb.collection("stories").doc("st_1").update({ isActive: false })
  );
  await assertFails(
    aliceDb.collection("stories").doc("st_1").update({ viewedUserIds: [ALICE_UID, BOB_UID] })
  );
  await assertFails(aliceDb.collection("stories").doc("st_1").delete());
});

test("Admin audit logs are append-only for staff and immutable forever", async () => {
  const aliceDb = aliceCtx().firestore();
  const staffDb = staffCtx("operator").firestore();
  const adminDb = verifiedSuperAdminCtx().firestore();

  await assertFails(aliceDb.collection("admin_audit_logs").get());
  await assertFails(
    aliceDb.collection("admin_audit_logs").doc("log_1").set({ action: "FAKE" })
  );

  await assertSucceeds(
    staffDb.collection("admin_audit_logs").doc("log_1").set({
      action: "ORDER_UPDATED",
      adminId: STAFF_UID,
      createdAtEpoch: Date.now(),
    })
  );

  // Even verified superadmin cannot modify or erase audit logs
  await assertFails(
    adminDb.collection("admin_audit_logs").doc("log_1").update({ action: "ALTERED" })
  );
  await assertFails(
    adminDb.collection("admin_audit_logs").doc("log_1").delete()
  );
});
