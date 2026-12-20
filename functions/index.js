const { onDocumentCreated } = require("firebase-functions/v2/firestore");
const { onSchedule } = require("firebase-functions/v2/scheduler");
const admin = require("firebase-admin");

admin.initializeApp();

const STORY_TTL_MS = 24 * 60 * 60 * 1000;
const SUPABASE_PROJECT_ID = "crzvoplnzqbvljstnmmm";
const SUPABASE_BUCKET_NAME = "YouSnap";

function extractSupabaseKey(rawUrl) {
  if (!rawUrl || typeof rawUrl !== "string") return "";
  const clean = rawUrl.split("?")[0].trim();
  const marker = `/storage/v1/object/public/${SUPABASE_BUCKET_NAME}/`;
  const idx = clean.indexOf(marker);
  if (idx >= 0) {
    return clean.slice(idx + marker.length).replace(/^\/+/, "");
  }
  if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
    return clean.replace(/^\/+/, "");
  }
  return "";
}

async function deleteSupabaseObjectsIfConfigured(urls) {
  const serviceKey = (process.env.SUPABASE_SERVICE_ROLE_KEY || process.env.SUPABASE_API_KEY || "").trim();
  if (!serviceKey || !urls.length) return;
  const keys = Array.from(new Set(urls.map(extractSupabaseKey).filter(Boolean)));
  if (!keys.length) return;

  try {
    const resp = await fetch(
      `https://${SUPABASE_PROJECT_ID}.supabase.co/storage/v1/object/${SUPABASE_BUCKET_NAME}`,
      {
        method: "DELETE",
        headers: {
          apikey: serviceKey,
          Authorization: `Bearer ${serviceKey}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({ prefixes: keys }),
      }
    );
    if (!resp.ok) {
      const bodyText = await resp.text();
      console.warn(`Supabase story cleanup returned HTTP ${resp.status}: ${bodyText}`);
    }
  } catch (err) {
    console.warn("Supabase story cleanup error:", err);
  }
}

/**
 * Triggers whenever a Follow, Like, or Comment document is written to Firestore
 * `notifications/{notifId}` and pushes a real-time FCM notification to the recipient's device.
 */
exports.sendSocialNotification = onDocumentCreated("notifications/{notifId}", async (event) => {
  const snap = event.data;
  if (!snap) return;

  const notif = snap.data();
  const recipientUid = (notif.recipientUid || "").trim();
  const recipientUsername = (notif.recipientUsername || "").trim();
  const senderUid = (notif.senderUid || "").trim();
  const senderUsername = (notif.senderUsername || "user").trim();

  if (senderUid && recipientUid && senderUid === recipientUid) return;

  let targetToken = "";
  const db = admin.firestore();

  if (recipientUid) {
    const userDoc = await db.collection("users").doc(recipientUid).get();
    if (userDoc.exists) {
      targetToken = userDoc.data().fcmToken || "";
    }
  }

  if (!targetToken && recipientUsername) {
    const byUsername = await db
      .collection("users")
      .where("username", "==", recipientUsername)
      .limit(1)
      .get();
    if (!byUsername.empty) {
      targetToken = byUsername.docs[0].data().fcmToken || "";
    }
  }

  if (!targetToken) return;

  const type = (notif.type || "activity").toLowerCase();
  const title =
    type === "follow"
      ? "New Follower"
      : type === "like"
      ? "New Like"
      : type === "comment"
      ? "New Comment"
      : "YouSnap";

  const detail = notif.detail || "interacted with you on YouSnap.";
  const body = `@${senderUsername} ${detail}`;

  const message = {
    token: targetToken,
    notification: {
      title,
      body,
    },
    data: {
      notificationId: event.params.notifId,
      type,
      senderUsername,
      postId: String(notif.postId || ""),
      recipientUid,
    },
    android: {
      priority: "high",
      notification: {
        channelId: "yousnap_social_activity",
        icon: "ic_notification",
      },
    },
  };

  try {
    await admin.messaging().send(message);
  } catch (err) {
    console.error("Failed to send FCM push notification:", err);
  }
});

/**
 * Automatically deletes stories older than 24 hours (`expiresAt <= now` or `createdAt <= now - 24h`)
 * from Firestore (and Supabase Storage if service credentials are configured).
 */
exports.cleanupExpiredStories = onSchedule("every 60 minutes", async () => {
  const db = admin.firestore();
  const nowMs = Date.now();
  const nowTs = admin.firestore.Timestamp.fromMillis(nowMs);
  const cutoffTs = admin.firestore.Timestamp.fromMillis(nowMs - STORY_TTL_MS);
  const cutoffMs = nowMs - STORY_TTL_MS;

  const expiredDocsByPath = new Map();

  const [byExpiresAt, byLegacyCreatedAt, byLegacyTimestamp] = await Promise.all([
    db.collection("stories").where("expiresAt", "<=", nowTs).limit(200).get(),
    db.collection("stories").where("createdAt", "<=", cutoffTs).limit(200).get(),
    db.collection("stories").where("timestamp", "<=", cutoffMs).limit(200).get(),
  ]);

  for (const snap of [byExpiresAt, byLegacyCreatedAt, byLegacyTimestamp]) {
    for (const doc of snap.docs) {
      const data = doc.data() || {};
      const expiresAtMs =
        data.expiresAt && typeof data.expiresAt.toMillis === "function"
          ? data.expiresAt.toMillis()
          : typeof data.expiresAtMillis === "number"
          ? data.expiresAtMillis
          : data.createdAt && typeof data.createdAt.toMillis === "function"
          ? data.createdAt.toMillis() + STORY_TTL_MS
          : typeof data.timestamp === "number" && data.timestamp > 0
          ? data.timestamp + STORY_TTL_MS
          : 0;
      if (expiresAtMs > 0 && expiresAtMs <= nowMs) {
        expiredDocsByPath.set(doc.ref.path, doc);
      }
    }
  }

  if (expiredDocsByPath.size === 0) return;

  const mediaUrls = [];
  const batch = db.batch();
  for (const doc of expiredDocsByPath.values()) {
    const data = doc.data() || {};
    if (typeof data.mediaUrl === "string" && data.mediaUrl.trim()) {
      mediaUrls.push(data.mediaUrl.trim());
    }
    if (typeof data.thumbnailUrl === "string" && data.thumbnailUrl.trim()) {
      mediaUrls.push(data.thumbnailUrl.trim());
    }
    batch.delete(doc.ref);
  }

  await deleteSupabaseObjectsIfConfigured(mediaUrls);
  await batch.commit();
});
