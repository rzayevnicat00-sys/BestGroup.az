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

const [fsHost, fsPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const [stHost, stPortStr] = (process.env.FIREBASE_STORAGE_EMULATOR_HOST || "127.0.0.1:9199").split(":");

before(async () => {
  const firestoreRules = fs.readFileSync("./firestore.rules", "utf8");
  const storageRules = fs.readFileSync("./storage.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules: firestoreRules,
      host: fsHost,
      port: parseInt(fsPortStr, 10),
    },
    storage: {
      rules: storageRules,
      host: stHost,
      port: parseInt(stPortStr, 10),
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
    await testEnv.clearStorage();
    await testEnv.clearFirestore();
  }
});

test("Order files: owner and staff have access; unauthenticated and other customers are denied", async () => {
  const aliceStorage = testEnv.authenticatedContext(ALICE_UID, { role: "customer" }).storage();
  const bobStorage = testEnv.authenticatedContext(BOB_UID, { role: "customer" }).storage();
  const staffStorage = testEnv.authenticatedContext(STAFF_UID, { role: "operator", operator: true }).storage();
  const unauthStorage = testEnv.unauthenticatedContext().storage();

  const filePath = `users/${ALICE_UID}/orders/ord_100/files/plan.pdf`;
  const pdfBytes = Buffer.from("%PDF-1.4 test content");

  // Unauthenticated and Bob cannot upload
  await assertFails(unauthStorage.ref(filePath).put(pdfBytes, { contentType: "application/pdf" }));
  await assertFails(bobStorage.ref(filePath).put(pdfBytes, { contentType: "application/pdf" }));

  // Disallowed executable extension blocked even for owner
  await assertFails(
    aliceStorage.ref(`users/${ALICE_UID}/orders/ord_100/files/malware.exe`).put(pdfBytes, { contentType: "application/octet-stream" })
  );

  // Alice can upload valid PDF
  await assertSucceeds(aliceStorage.ref(filePath).put(pdfBytes, { contentType: "application/pdf" }));

  // Alice and Staff can read; Bob and unauth cannot read
  await assertSucceeds(aliceStorage.ref(filePath).getDownloadURL());
  await assertSucceeds(staffStorage.ref(filePath).getDownloadURL());
  await assertFails(bobStorage.ref(filePath).getDownloadURL());
  await assertFails(unauthStorage.ref(filePath).getDownloadURL());

  // Legacy /orders/{orderId}/files/ path restricted strictly to staff
  await assertFails(
    aliceStorage.ref("orders/ord_100/files/doc.pdf").put(pdfBytes, { contentType: "application/pdf" })
  );
  await assertSucceeds(
    staffStorage.ref("orders/ord_100/files/doc.pdf").put(pdfBytes, { contentType: "application/pdf" })
  );
});

test("Story media: only verified staff can upload/delete; customers denied", async () => {
  const aliceStorage = testEnv.authenticatedContext(ALICE_UID, { role: "customer" }).storage();
  const staffStorage = testEnv.authenticatedContext(STAFF_UID, { role: "admin", admin: true }).storage();
  const imgBytes = Buffer.from("fake-jpg-header");

  await assertFails(
    aliceStorage.ref("stories/story_1/media.jpg").put(imgBytes, { contentType: "image/jpeg" })
  );
  await assertSucceeds(
    staffStorage.ref("stories/story_1/media.jpg").put(imgBytes, { contentType: "image/jpeg" })
  );
  await assertSucceeds(aliceStorage.ref("stories/story_1/media.jpg").getDownloadURL());
  await assertFails(aliceStorage.ref("stories/story_1/media.jpg").delete());
  await assertSucceeds(staffStorage.ref("stories/story_1/media.jpg").delete());
});

test("Chat attachments isolate participants by conversationId and block other customers", async () => {
  const aliceStorage = testEnv.authenticatedContext(ALICE_UID, { role: "customer" }).storage();
  const bobStorage = testEnv.authenticatedContext(BOB_UID, { role: "customer" }).storage();
  const staffStorage = testEnv.authenticatedContext(STAFF_UID, { role: "operator", operator: true }).storage();
  const pdfBytes = Buffer.from("%PDF-1.4 chat attachment");

  const supportPath = `chat_attachments/support_${ALICE_UID}/notes.pdf`;
  await assertFails(bobStorage.ref(supportPath).put(pdfBytes, { contentType: "application/pdf" }));
  await assertSucceeds(aliceStorage.ref(supportPath).put(pdfBytes, { contentType: "application/pdf" }));

  await assertSucceeds(aliceStorage.ref(supportPath).getDownloadURL());
  await assertSucceeds(staffStorage.ref(supportPath).getDownloadURL());
  await assertFails(bobStorage.ref(supportPath).getDownloadURL());
});
