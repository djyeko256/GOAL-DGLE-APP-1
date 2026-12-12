const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_123";
const BOB_UID = "bob_uid_456";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validTrackedTipPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    dateKey: "2026-12-11",
    matchId: "712345",
    leagueSlug: "eng.1",
    leagueName: "Premier League",
    homeTeam: "Arsenal",
    awayTeam: "Chelsea",
    kickoffDisplay: "19:45",
    recommendedPick: "Arsenal Win or Draw (1X)",
    marketCategory: "1X2",
    confidencePercent: 82,
    riskLevel: "Low",
    estimatedOdds: 1.45,
    bankerPick: true,
    keyReason: "Strong home unbeaten streak.",
    alternativeSafePick: "Over 1.5 Goals",
    predictedScore: "2-1",
    pick1X2: "Home Win (1)",
    odds1X2: 1.85,
    conf1X2: 78,
    pickOvers: "Over 2.5 Goals",
    oddsOvers: 1.8,
    confOvers: 74,
    pickGoalGoal: "GG (Both Score)",
    oddsGoalGoal: 1.75,
    confGoalGoal: 76,
    bookmarked: true,
    outcomeStatus: "PENDING",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validSlipPickPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    matchTitle: "Arsenal vs Chelsea",
    leagueName: "Premier League",
    pickLabel: "Over 2.5 Goals",
    marketTag: "Overs",
    odds: 1.8,
    confidencePercent: 78,
    dateKey: "2026-12-11",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
}

function validCustomAnalysisPayload(uid, overrides = {}) {
  const now = new Date(Date.now() - 1000);
  return {
    userId: uid,
    homeTeam: "Real Madrid",
    awayTeam: "Barcelona",
    leagueName: "LaLiga",
    userNotes: "El Clasico",
    safestPick: "GG (Both Score)",
    confidencePercent: 84,
    estimatedOdds: 1.65,
    pick1X2: "Home Win (1)",
    odds1X2: 2.05,
    conf1X2: 72,
    pickOvers: "Over 2.5 Goals",
    oddsOvers: 1.68,
    confOvers: 81,
    pickGoalGoal: "GG (Both Score)",
    oddsGoalGoal: 1.65,
    confGoalGoal: 84,
    predictedScore: "2-1",
    tacticalSummary: "High attacking intensity from both wings.",
    riskFactors: "Late tactical rotation.",
    createdAt: now,
    updatedAt: now,
    ...overrides,
  };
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
  if (testEnv) await testEnv.cleanup();
});

beforeEach(async () => {
  if (testEnv) await testEnv.clearFirestore();
});

test("Unauthenticated requests are denied across all collections", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/tracked_tips`).get());
  await assertFails(
    unauthDb.collection(`users/${ALICE_UID}/slip_picks`).doc("tip_1").set(validSlipPickPayload(ALICE_UID))
  );
  await assertFails(unauthDb.collection(`users/${ALICE_UID}/custom_analyses`).get());
});

test("Cross-user reads and writes are denied", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx
      .firestore()
      .collection(`users/${BOB_UID}/tracked_tips`)
      .doc("2026-12-11_712345")
      .set(validTrackedTipPayload(BOB_UID));
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection(`users/${BOB_UID}/tracked_tips`).get());
  await assertFails(
    aliceDb.collection(`users/${BOB_UID}/tracked_tips`).doc("2026-12-11_712345").get()
  );
  await assertFails(
    aliceDb.collection(`users/${BOB_UID}/tracked_tips`).doc("2026-12-11_712345").update({
      outcomeStatus: "WON",
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Tracked tips create, partial update, query, and negative bounds", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ref = aliceDb.collection(`users/${ALICE_UID}/tracked_tips`).doc("2026-12-11_712345");

  await assertSucceeds(ref.set(validTrackedTipPayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/tracked_tips`).get());

  // Partial update: settle outcome
  await assertSucceeds(
    ref.update({
      outcomeStatus: "WON",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject immutable createdAt mutation
  await assertFails(
    ref.update({
      createdAt: new Date(Date.now() - 200),
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Reject ghost field / @DocumentId 'id' injection
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/tracked_tips`)
      .doc("2026-12-11_999999")
      .set(validTrackedTipPayload(ALICE_UID, { id: "2026-12-11_999999" }))
  );

  // Reject invalid outcome enum and future timestamp
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/tracked_tips`)
      .doc("2026-12-11_888888")
      .set(validTrackedTipPayload(ALICE_UID, { outcomeStatus: "VOID" }))
  );
  await assertFails(
    aliceDb
      .collection(`users/${ALICE_UID}/tracked_tips`)
      .doc("2026-12-11_777777")
      .set(validTrackedTipPayload(ALICE_UID, { createdAt: new Date(Date.now() + 60000) }))
  );
});

test("Slip picks and custom analyses CRUD and validation", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  const slipRef = aliceDb.collection(`users/${ALICE_UID}/slip_picks`).doc("2026-12-11_712345_overs");
  await assertSucceeds(slipRef.set(validSlipPickPayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/slip_picks`).get());
  await assertSucceeds(slipRef.delete());

  const analysisRef = aliceDb.collection(`users/${ALICE_UID}/custom_analyses`).doc("analysis_1");
  await assertSucceeds(analysisRef.set(validCustomAnalysisPayload(ALICE_UID)));
  await assertSucceeds(aliceDb.collection(`users/${ALICE_UID}/custom_analyses`).get());
  await assertSucceeds(analysisRef.delete());
});
