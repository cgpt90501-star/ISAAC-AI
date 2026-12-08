const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { defineSecret } = require("firebase-functions/params");
const { logger } = require("firebase-functions");
const { initializeApp } = require("firebase-admin/app");

initializeApp();

const groqKey = defineSecret("GROQ_KEY");
const MODEL = "openai/gpt-oss-20b";

// Best-effort per-instance throttling. maxInstances also caps parallel spend.
const recentRequests = new Map();

function enforceBasicRateLimit(uid) {
  const now = Date.now();
  const windowMs = 60 * 60 * 1000;
  const current = (recentRequests.get(uid) || []).filter((stamp) => now - stamp < windowMs);
  if (current.length >= 60) {
    throw new HttpsError("resource-exhausted", "You have reached the hourly AI request limit. Please try again later.");
  }
  current.push(now);
  recentRequests.set(uid, current);
  if (recentRequests.size > 2000) {
    for (const [key, stamps] of recentRequests.entries()) {
      if (!stamps.some((stamp) => now - stamp < windowMs)) recentRequests.delete(key);
    }
  }
}

exports.chat = onCall(
  {
    region: "us-central1",
    secrets: [groqKey],
    timeoutSeconds: 90,
    memory: "256MiB",
    maxInstances: 2,
    concurrency: 10,
  },
  async (request) => {
    if (!request.auth || !request.auth.uid) {
      throw new HttpsError("unauthenticated", "Please reconnect to the AI service and try again.");
    }

    const messages = request.data && request.data.messages;
    if (!Array.isArray(messages) || messages.length < 1 || messages.length > 30) {
      throw new HttpsError("invalid-argument", "The conversation is too long or invalid. Please start a new question.");
    }

    let totalCharacters = 0;
    const safeMessages = messages.map((message) => {
      if (!message || !["system", "user", "assistant"].includes(message.role) || typeof message.content !== "string") {
        throw new HttpsError("invalid-argument", "The conversation contains an invalid message.");
      }
      totalCharacters += message.content.length;
      if (message.content.length > 30000) {
        throw new HttpsError("invalid-argument", "One message is too large to process.");
      }
      return { role: message.role, content: message.content };
    });

    if (totalCharacters > 60000) {
      throw new HttpsError("invalid-argument", "The conversation is too large. Please shorten it and try again.");
    }

    enforceBasicRateLimit(request.auth.uid);

    const maxTokens = Math.max(64, Math.min(Number(request.data.maxTokens) || 2048, 2048));
    let response;
    try {
      response = await fetch("https://api.groq.com/openai/v1/chat/completions", {
        method: "POST",
        headers: {
          Authorization: `Bearer ${groqKey.value()}`,
          "Content-Type": "application/json",
        },
        body: JSON.stringify({
          model: MODEL,
          messages: safeMessages,
          temperature: 0.7,
          max_tokens: maxTokens,
        }),
        signal: AbortSignal.timeout(75000),
      });
    } catch (error) {
      logger.error("Groq network request failed", error);
      throw new HttpsError("unavailable", "The AI service could not connect. Please check your internet and try again.");
    }

    const body = await response.json().catch(() => ({}));
    if (!response.ok) {
      const upstreamMessage = body && body.error && body.error.message;
      logger.error("Groq returned an error", { status: response.status });
      if (response.status === 429) {
        throw new HttpsError("resource-exhausted", "The AI service is busy or has reached its usage limit. Please try again later.");
      }
      if (response.status === 401) {
        throw new HttpsError("failed-precondition", "The server AI key needs to be checked by the app administrator.");
      }
      throw new HttpsError("unavailable", upstreamMessage || "The AI service is temporarily unavailable.");
    }

    const content = body && body.choices && body.choices[0] &&
      body.choices[0].message && body.choices[0].message.content;
    if (typeof content !== "string" || !content.trim()) {
      throw new HttpsError("unavailable", "The AI service returned an empty answer. Please try again.");
    }

    return { content: content.trim() };
  }
);
