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
const ADMIN_UID = "wkJsKb9AUnT5giLHVdavdIb4SQp2";
const ADMIN_EMAIL = "sakinayesmin2203@gmail.com";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function adminContext() {
  return testEnv.authenticatedContext(ADMIN_UID, { email: ADMIN_EMAIL });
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

test("Unauthenticated users cannot read or write posts/reels/stories/users", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("posts").get());
  await assertFails(unauthDb.collection("reels").get());
  await assertFails(unauthDb.collection("stories").get());
  await assertFails(unauthDb.collection("users").get());
});

test("Regular user can create normal post/reel/story (including username with dots) without viral fields, but cannot self-set viral fields", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 1000);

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

  await assertSucceeds(
    aliceDb.collection("stories").doc("alice.story").set({
      storyId: "3001",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice.story",
      ownerUsername: "alice.story",
      viewerIds: [],
      viewsCount: 0,
      likes: [],
      timestamp: 3001,
      createdAt: created,
    })
  );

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

  await assertFails(
    aliceDb.collection("stories").doc("alice").set({
      storyId: "3002",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      timestamp: 3002,
      isViral: true,
      createdAt: created,
    })
  );
});

test("Regular user cannot update viral fields, while admin can boost and users can engage", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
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
    await db.collection("stories").doc("alice").set({
      storyId: "3001",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      ownerUsername: "alice",
      viewerIds: [],
      viewsCount: 0,
      likes: [],
      timestamp: 3001,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = adminContext().firestore();

  await assertFails(
    aliceDb.collection("posts").doc("post_1").update({
      isViral: true,
      viralDurationDays: 3,
    })
  );
  await assertFails(
    bobDb.collection("reels").doc("reel_1").update({
      isViral: true,
    })
  );

  await assertSucceeds(
    adminDb.collection("reels").doc("reel_1").update({
      isViral: true,
      viralDurationDays: 2,
      viralDurationHours: 6,
      viralExpiresAt: "2027-01-01T00:00:00.000Z",
    })
  );

  await assertSucceeds(
    bobDb.collection("reels").doc("reel_1").update({
      viewsCount: 1,
      viewedBy: [BOB_UID],
      likesCount: 1,
      commentsCount: 1,
      sharesCount: 1,
      likedBy: [BOB_UID],
    })
  );

  await assertSucceeds(
    bobDb.collection("posts").doc("post_1").update({
      viewsCount: 1,
      viewedBy: [BOB_UID],
    })
  );

  await assertSucceeds(
    bobDb.collection("stories").doc("alice").update({
      viewerIds: [BOB_UID],
      viewsCount: 1,
    })
  );

  await assertSucceeds(
    aliceDb.collection("stories").doc("alice_expiring").set({
      storyId: "3099",
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
      username: "alice",
      ownerUsername: "alice",
      viewerIds: [],
      viewsCount: 0,
      likes: [],
      timestamp: 3099,
      expiresAt: new Date(Date.now() + 24 * 60 * 60 * 1000),
      expiresAtMillis: Date.now() + 24 * 60 * 60 * 1000,
    })
  );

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

test("Owners and admins can delete posts/reels/videos/stories, while non-owners cannot", async () => {
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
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
      userId: ALICE_UID,
      creatorUid: ALICE_UID,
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
  const adminDb = adminContext().firestore();

  await assertFails(bobDb.collection("posts").doc("post.with.dots").delete());
  await assertFails(bobDb.collection("reels").doc("reel_1").delete());
  await assertFails(bobDb.collection("videos").doc("video_1").delete());
  await assertFails(bobDb.collection("stories").doc("alice_legacy").delete());

  await assertSucceeds(aliceDb.collection("posts").doc("post.with.dots").delete());
  await assertSucceeds(aliceDb.collection("reels").doc("reel_1").delete());
  await assertSucceeds(aliceDb.collection("videos").doc("video_1").delete());
  await assertSucceeds(aliceDb.collection("stories").doc("alice_legacy").delete());
  await assertSucceeds(adminDb.collection("posts").doc("alice_owned_2").delete());
});

test("Email/password signup user can create own users/{uid} document with buildUserDocMap and cannot self-approve monetization or unban", async () => {
  const signupUid = "ruhul_uid_789";
  const signupDb = testEnv.authenticatedContext(signupUid, {
    email: "ruhulaminruhul194@gmail.com",
    email_verified: false,
    firebase: { sign_in_provider: "password" },
  }).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    signupDb.collection("users").doc(signupUid).set(
      {
        id: 123456789,
        uid: signupUid,
        userId: signupUid,
        name: "Ruhul",
        username: "ruhulaminruhul194",
        bio: "",
        photoURL: "",
        profilePic: "",
        avatar: "",
        category: "Digital Creator",
        hiddenStoryFrom: "",
        email: "ruhulaminruhul194@gmail.com",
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

  // User can update own safe monetizationStatus to Not Applied / Pending and followersCount by other signed-in user
  await assertSucceeds(
    signupDb.collection("users").doc(signupUid).set({ monetizationStatus: "Not Applied" }, { merge: true })
  );
  await assertSucceeds(
    bobDb.collection("users").doc(signupUid).update({ followersCount: 1 })
  );

  // Anti-self-approval / anti-unban checks
  await assertFails(
    signupDb.collection("users").doc(signupUid).update({ isMonetized: true })
  );
  await assertFails(
    signupDb.collection("users").doc(signupUid).update({ monetizationStatus: "Approved" })
  );
  await assertFails(
    signupDb.collection("users").doc(signupUid).update({ paidAmount: 500 })
  );
  await assertFails(
    signupDb.collection("users").doc(signupUid).update({ isAdmin: true })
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

test("Follows, comments, reels_comments, notifications, support_tickets, and ad_events work as expected", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Follows
  await assertSucceeds(
    aliceDb.collection("follows").doc("follow_alice_bob").set({
      id: "follow_alice_bob",
      followerUid: ALICE_UID,
      targetUid: BOB_UID,
      targetUsername: "bob",
      timestamp: Date.now(),
    })
  );
  await assertFails(
    bobDb.collection("follows").doc("follow_alice_bob").delete()
  );
  await assertSucceeds(
    aliceDb.collection("follows").doc("follow_alice_bob").delete()
  );

  // Comments & Reels comments
  await assertSucceeds(
    aliceDb.collection("comments").doc("comment_1").set({
      postId: "post_1",
      userUid: ALICE_UID,
      username: "alice",
      text: "Nice!",
      timestamp: Date.now(),
    })
  );
  await assertSucceeds(
    aliceDb.collection("reels_comments").doc("rcomment_1").set({
      reelId: "1001",
      userUid: ALICE_UID,
      username: "alice",
      text: "Cool reel!",
      timestamp: Date.now(),
    })
  );
  await assertFails(
    bobDb.collection("comments").doc("comment_1").delete()
  );

  // Notifications create, recipient read/update, sender re-follow update, recipient delete
  await assertSucceeds(
    aliceDb.collection("notifications").doc("notif_follow_alice_bob").set({
      id: "notif_follow_alice_bob",
      type: "follow",
      senderUid: ALICE_UID,
      recipientUid: BOB_UID,
      isRead: false,
      isFollowingBack: false,
      timestamp: Date.now(),
    })
  );
  await assertSucceeds(bobDb.collection("notifications").doc("notif_follow_alice_bob").get());
  await assertSucceeds(
    bobDb.collection("notifications").doc("notif_follow_alice_bob").update({ isRead: true })
  );
  await assertSucceeds(
    aliceDb.collection("notifications").doc("notif_follow_alice_bob").set({
      id: "notif_follow_alice_bob",
      type: "follow",
      senderUid: ALICE_UID,
      recipientUid: BOB_UID,
      isRead: false,
      isFollowingBack: false,
      timestamp: Date.now() + 1000,
    })
  );
  await assertSucceeds(bobDb.collection("notifications").doc("notif_follow_alice_bob").delete());

  // Support ticket (violation report using reporterUserId)
  await assertSucceeds(
    aliceDb.collection("support_tickets").doc("ticket_1").set({
      category: "Reports & Violations",
      reporterUserId: ALICE_UID,
      reportedUserId: BOB_UID,
      reason: "Spam",
      status: "Pending",
    })
  );

  // Support & About ticket submitted via SupportHelpScreen
  await assertSucceeds(
    aliceDb.collection("support_tickets").doc("ticket_support_about_1").set({
      userId: ALICE_UID,
      reporterUserId: ALICE_UID,
      creatorName: "Alice",
      name: "Alice",
      creatorUsername: "alice",
      username: "alice",
      email: "alice@example.com",
      category: "Bug Report",
      subject: "Bug Report",
      message: "Video upload freezes at 90%.",
      description: "Video upload freezes at 90%.",
      details: "Video upload freezes at 90%.",
      source: "support_about",
      status: "Open",
      timestamp: Date.now(),
    })
  );
  await assertFails(bobDb.collection("support_tickets").doc("ticket_support_about_1").get());
  const adminDb = adminContext().firestore();
  await assertSucceeds(adminDb.collection("support_tickets").doc("ticket_support_about_1").get());
  await assertSucceeds(
    adminDb.collection("support_tickets").doc("ticket_support_about_1").update({ status: "Resolved" })
  );

  // Ad events
  await assertSucceeds(
    aliceDb.collection("ad_events").doc("ad_1").set({
      eventType: "ad_revenue",
      creatorId: BOB_UID,
      viewerId: ALICE_UID,
      amountUsd: 0.02,
      valueMicros: 20000,
    })
  );
  await assertFails(
    aliceDb.collection("ad_events").doc("ad_tamper").set({
      eventType: "ad_revenue",
      amountUsd: 500,
    })
  );
});

test("Admin admin_message and broadcast notifications can be read via userId/recipientId/broadcast/subcollection and marked read", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = adminContext().firestore();

  await assertSucceeds(
    adminDb.collection("notifications").doc("admin_msg_alice").set({
      userId: ALICE_UID,
      recipientId: ALICE_UID,
      title: "Policy Update",
      message: "Your payout settings were verified.",
      type: "admin_message",
      isRead: false,
      read: false,
      createdAt: new Date(Date.now() - 1000),
    })
  );

  await assertSucceeds(
    adminDb.collection("notifications").doc("broadcast_global_1").set({
      userId: "all",
      title: "Maintenance Notice",
      message: "New creator features are live.",
      type: "broadcast",
      isRead: false,
      read: false,
      createdAt: new Date(Date.now() - 500),
    })
  );

  await assertSucceeds(
    adminDb.collection("users").doc(ALICE_UID).collection("notifications").doc("sub_msg_1").set({
      userId: ALICE_UID,
      title: "Welcome",
      message: "Welcome to YouSnap!",
      type: "admin_message",
      isRead: false,
      read: false,
      createdAt: new Date(Date.now() - 200),
    })
  );

  // Alice reads via userId, recipientId, type==broadcast, and subcollection
  await assertSucceeds(aliceDb.collection("notifications").where("userId", "==", ALICE_UID).get());
  await assertSucceeds(aliceDb.collection("notifications").where("recipientId", "==", ALICE_UID).get());
  await assertSucceeds(aliceDb.collection("notifications").where("type", "==", "broadcast").get());
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("notifications").get());

  // Bob cannot read or update Alice's private admin_message or subcollection
  await assertFails(bobDb.collection("notifications").doc("admin_msg_alice").get());
  await assertFails(bobDb.collection("notifications").doc("admin_msg_alice").update({ isRead: true, read: true }));
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("notifications").get());

  // Alice can mark both isRead: true and read: true on her admin_message and subcollection item
  await assertSucceeds(
    aliceDb.collection("notifications").doc("admin_msg_alice").update({ isRead: true, read: true })
  );
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("notifications").doc("sub_msg_1").update({
      isRead: true,
      read: true,
    })
  );
});

test("Usernames index enforces case-insensitive ownership and blocks hijacking", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  // Alice can reserve lowercase username matching her UID
  await assertSucceeds(
    aliceDb.collection("usernames").doc("ruhul.creator").set({
      uid: ALICE_UID,
      username: "Ruhul.Creator",
      usernameLower: "ruhul.creator",
      email: "alice@example.com",
    })
  );

  // Unauthenticated get allowed for username login lookup, list blocked
  await assertSucceeds(unauthDb.collection("usernames").doc("ruhul.creator").get());
  await assertFails(unauthDb.collection("usernames").get());

  // Bob cannot overwrite, update, or delete Alice's reserved username
  await assertFails(
    bobDb.collection("usernames").doc("ruhul.creator").set({
      uid: BOB_UID,
      username: "ruhul.creator",
      usernameLower: "ruhul.creator",
    })
  );
  await assertFails(
    bobDb.collection("usernames").doc("ruhul.creator").delete()
  );

  // Mismatched usernameLower key is rejected
  await assertFails(
    bobDb.collection("usernames").doc("bob_handle").set({
      uid: BOB_UID,
      username: "Bob_Handle",
      usernameLower: "other_handle",
    })
  );

  // Alice can update and release her own username mapping
  await assertSucceeds(
    aliceDb.collection("usernames").doc("ruhul.creator").update({
      uid: ALICE_UID,
      username: "ruhul.creator",
      usernameLower: "ruhul.creator",
    })
  );
  await assertSucceeds(aliceDb.collection("usernames").doc("ruhul.creator").delete());
});

