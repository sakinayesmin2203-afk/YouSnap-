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
const ADMIN_UID = "admin_uid_999";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

test("Unauthenticated users cannot read or write posts/reels/stories", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("posts").get());
  await assertFails(unauthDb.collection("reels").get());
  await assertFails(unauthDb.collection("stories").get());
});

test("Regular user can create normal post/reel/story without viral fields, but cannot self-set viral fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 1000);

  // Normal post succeeds
  await assertSucceeds(
    aliceDb.collection("posts").doc("post_alice_1").set({
      id: "1001",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 1001,
      caption: "Hello world",
      likesCount: 0,
      commentsCount: 0,
      sharesCount: 0,
      likedBy: [],
      createdAt: created,
    })
  );

  // Tampering with isViral on create fails
  await assertFails(
    aliceDb.collection("posts").doc("post_alice_tamper").set({
      id: "1002",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 1002,
      isViral: true,
      viralDurationDays: 7,
      viralDurationHours: 0,
      viralExpiresAt: "2027-01-01T00:00:00.000Z",
      createdAt: created,
    })
  );

  // Tampering with viral fields on reel create fails
  await assertFails(
    aliceDb.collection("reels").doc("reel_alice_tamper").set({
      id: "2001",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 2001,
      isViral: true,
      createdAt: created,
    })
  );

  // Tampering with viral fields on story create fails
  await assertFails(
    aliceDb.collection("stories").doc("alice").set({
      storyId: "3001",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 3001,
      viralExpiresAt: "2027-01-01T00:00:00.000Z",
      createdAt: created,
    })
  );
});

test("Regular user (owner or viewer) cannot update viral fields, while admin can boost and users can read/engage", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.collection("users").doc(ADMIN_UID).set({
      username: "admin_user",
      isAdmin: true,
    });
    await db.collection("posts").doc("post_1").set({
      id: "1001",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 1001,
      caption: "Initial caption",
      likesCount: 0,
      commentsCount: 0,
      sharesCount: 0,
      likedBy: [],
    });
    await db.collection("reels").doc("reel_1").set({
      id: "2001",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 2001,
      likesCount: 0,
      commentsCount: 0,
      sharesCount: 0,
      viewsCount: 0,
      likedBy: [],
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();

  // Owner Alice CANNOT set viral fields on her own post or reel
  await assertFails(
    aliceDb.collection("posts").doc("post_1").update({
      isViral: true,
      viralDurationDays: 3,
      viralDurationHours: 0,
      viralExpiresAt: "2027-01-01T00:00:00.000Z",
    })
  );
  await assertFails(
    aliceDb.collection("reels").doc("reel_1").update({
      viralDurationHours: 12,
    })
  );

  // Other user Bob CANNOT set viral fields
  await assertFails(
    bobDb.collection("reels").doc("reel_1").update({
      isViral: true,
    })
  );

  // Admin CAN start viral boost
  await assertSucceeds(
    adminDb.collection("reels").doc("reel_1").update({
      isViral: true,
      viralDurationDays: 2,
      viralDurationHours: 6,
      viralExpiresAt: "2027-01-01T00:00:00.000Z",
    })
  );

  // Signed-in user Bob CAN read the reel including viral fields for ranking
  const snap = await assertSucceeds(bobDb.collection("reels").doc("reel_1").get());
  if (snap.data().isViral !== true) {
    throw new Error("Expected isViral === true on read");
  }

  // Signed-in user Bob CAN still increment views/likes on an active viral reel
  await assertSucceeds(
    bobDb.collection("reels").doc("reel_1").update({
      viewsCount: 1,
      likesCount: 1,
      likedBy: [BOB_UID],
    })
  );

  // Owner Alice CAN edit her caption without touching viral fields, but CANNOT alter or turn off viral fields
  await assertSucceeds(
    aliceDb.collection("reels").doc("reel_1").update({
      caption: "Updated caption",
    })
  );
  await assertFails(
    aliceDb.collection("reels").doc("reel_1").update({
      isViral: false,
    })
  );
});

test("Owners (including legacy/non-standard docIds) and admins can delete posts/reels/videos/stories, while non-owners cannot", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db.collection("users").doc(ALICE_UID).set({ username: "alice" });
    await db.collection("users").doc(BOB_UID).set({ username: "bob" });
    await db.collection("users").doc(ADMIN_UID).set({ username: "admin_user", isAdmin: true });

    await db.collection("posts").doc("post.with.dots").set({
      id: "p1",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 1001,
    });
    await db.collection("reels").doc("reel_1").set({
      id: "r1",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 2001,
    });
    await db.collection("videos").doc("video_1").set({
      id: "v1",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 2002,
    });
    await db.collection("stories").doc("alice_legacy").set({
      storyId: "s1",
      userId: "alice",
      creatorUid: "",
      ownerUsername: "alice",
      username: "alice",
      timestamp: 3001,
    });
    await db.collection("posts").doc("alice_owned_2").set({
      id: "p2",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 1002,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID).firestore();

  // Non-owner Bob cannot delete Alice's post, reel, video, or legacy story
  await assertFails(bobDb.collection("posts").doc("post.with.dots").delete());
  await assertFails(bobDb.collection("reels").doc("reel_1").delete());
  await assertFails(bobDb.collection("videos").doc("video_1").delete());
  await assertFails(bobDb.collection("stories").doc("alice_legacy").delete());

  // Owner Alice can delete her post (even with dots in docId), reel, legacy video, and legacy story
  await assertSucceeds(aliceDb.collection("posts").doc("post.with.dots").delete());
  await assertSucceeds(aliceDb.collection("reels").doc("reel_1").delete());
  await assertSucceeds(aliceDb.collection("videos").doc("video_1").delete());
  await assertSucceeds(aliceDb.collection("stories").doc("alice_legacy").delete());

  // Admin can delete content
  await assertSucceeds(adminDb.collection("posts").doc("alice_owned_2").delete());
});

test("User can create and update photoURL, profilePic, and avatar on own users/{uid} doc, while others cannot", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const avatarUrl = "https://firebasestorage.googleapis.com/v0/b/yousnap-app.firebasestorage.app/o/profile_images%2Falice_uid_123%2Favatar.jpg?alt=media";

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      username: "alice",
      name: "Alice",
      photoURL: avatarUrl,
      profilePic: avatarUrl,
      avatar: avatarUrl,
    })
  );

  const updatedAvatarUrl = "https://firebasestorage.googleapis.com/v0/b/yousnap-app.firebasestorage.app/o/profile_images%2Falice_uid_123%2Favatar.jpg?alt=media&token=abc";
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(
      {
        photoURL: updatedAvatarUrl,
        profilePic: updatedAvatarUrl,
        avatar: updatedAvatarUrl,
      },
      { merge: true }
    )
  );

  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).update({
      photoURL: "https://evil.example/a.jpg",
      profilePic: "https://evil.example/a.jpg",
      avatar: "https://evil.example/a.jpg",
    })
  );
});

test("Email/password signup user can create own users/{uid} document with full buildUserDocMap payload", async () => {
  const signupUid = "ruhul_uid_789";
  const signupDb = testEnv.authenticatedContext(signupUid, {
    email: "ruhulamin57578@gmail.com",
    email_verified: false,
    firebase: { sign_in_provider: "password" },
  }).firestore();

  await assertSucceeds(
    signupDb.collection("users").doc(signupUid).set(
      {
        id: 123456789,
        uid: signupUid,
        userId: signupUid,
        name: "Ruhul Amin",
        username: "ruhulamin57578",
        bio: "",
        photoURL: "",
        profilePic: "",
        avatar: "",
        category: "Digital Creator",
        hiddenStoryFrom: "",
        email: "ruhulamin57578@gmail.com",
        isPinEnabled: false,
        appPin: "",
        followersCount: 0,
        followingCount: 0,
        postCount: 0,
        videoViewsCount: 0,
        photoUploadsCount: 0,
        storiesUploadedCount: 0,
        monetizationStatus: "Not Eligible",
        profileLink: "https://yousnap-app.web.app/u/" + signupUid,
      },
      { merge: true }
    )
  );
});

test("Account owner can register, read, revoke, and delete own device login sessions while others cannot", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const sessionRefAlice = aliceDb.collection("users").doc(ALICE_UID).collection("sessions").doc("device-uuid-1");
  const sessionRefBob = bobDb.collection("users").doc(ALICE_UID).collection("sessions").doc("device-uuid-1");

  await assertSucceeds(
    sessionRefAlice.set({
      deviceId: "device-uuid-1",
      deviceName: "Samsung SM-S918B",
      osInfo: "Android 14",
      lastActiveAt: Date.now(),
      revokedAt: 0,
      isActive: true,
    })
  );

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("sessions").get());
  await assertSucceeds(sessionRefAlice.set({ isActive: false, revokedAt: Date.now() }, { merge: true }));
  await assertFails(sessionRefBob.get());
  await assertFails(sessionRefBob.delete());
  await assertSucceeds(sessionRefAlice.delete());
});
