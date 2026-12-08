// REVIEW SOURCE / DESIGN ONLY — DO NOT DEPLOY.
//
// This Edge Function is the only component allowed to see a raw device
// credential. The Android TV/phone clients use a publishable API key and their
// own short-lived device JWT; neither contains a service-role key, issuer key,
// credential pepper, raw credential in logs, nor an attestation trust anchor.
//
// Before this source is deployable, implement and independently review the
// fail-closed rate limiter and Android Key Attestation verifier described below.

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";
import { importJWK, SignJWT } from "https://deno.land/x/jose@v5.2.4/index.ts";

const DEVICE_TOKEN_SECONDS = 5 * 60;
const CREDENTIAL_LIFETIME_DAYS = 365;
const ENROLLMENT_CHALLENGE_SECONDS = 5 * 60;
const CREDENTIAL_BYTES = 32;

type Json = Record<string, unknown>;
type AndroidTvAttestation = {
  enrollment_id: string;
  challenge: string;
  certificate_chain_b64: string[];
  public_jwk: JsonWebKey;
  attestation_key_id: string;
};

function response(body: Json, status = 200) {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });
}

function bytesToB64Url(bytes: Uint8Array): string {
  return btoa(String.fromCharCode(...bytes)).replaceAll("+", "-")
    .replaceAll("/", "_").replaceAll("=", "");
}

function randomSecret(byteCount: number): string {
  return bytesToB64Url(crypto.getRandomValues(new Uint8Array(byteCount)));
}

async function hmacSha256Hex(secret: string, value: string): Promise<string> {
  const key = await crypto.subtle.importKey(
    "raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"],
  );
  const signature = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(value));
  return [...new Uint8Array(signature)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function timingSafeEqual(left: string, right: string): boolean {
  if (left.length !== right.length) return false;
  let difference = 0;
  for (let index = 0; index < left.length; index++) {
    difference |= left.charCodeAt(index) ^ right.charCodeAt(index);
  }
  return difference === 0;
}

function untrustedJwtPayload(jwt: string): Json | null {
  // This is used only to reject a device JWT at the issuer boundary. It does
  // not authenticate anything; authentication below is Auth getUser().
  try {
    const part = jwt.split(".")[1];
    if (!part) return null;
    const base64 = part.replaceAll("-", "+").replaceAll("_", "/");
    return JSON.parse(atob(base64)) as Json;
  } catch {
    return null;
  }
}

function safeLabel(value: unknown, fallback: string): string {
  const label = typeof value === "string" ? value.trim() : "";
  return (label || fallback).slice(0, 80);
}

function environment(name: string): string {
  const value = Deno.env.get(name);
  if (!value) throw new Error(`missing ${name}`);
  return value;
}

function isUuid(value: unknown): value is string {
  return typeof value === "string" && /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(value);
}

async function requireAccountSession(request: Request) {
  const bearer = request.headers.get("authorization")?.replace(/^Bearer\s+/i, "") || "";
  // A device JWT may access the Data API, but may not mint/rotate/revoke a
  // device credential. Token issuer operations start with a normal account
  // session plus the device factor required by that particular action.
  if (!bearer || untrustedJwtPayload(bearer)?.chiroot_device_id) return null;
  const client = createClient(environment("SUPABASE_URL"), environment("SUPABASE_PUBLISHABLE_KEY"), {
    global: { headers: { Authorization: `Bearer ${bearer}` } },
  });
  const { data, error } = await client.auth.getUser();
  if (error || !data.user) return null;
  return { user: data.user, bearer };
}

function adminClient() {
  return createClient(environment("SUPABASE_URL"), environment("SUPABASE_SERVICE_ROLE_KEY"), {
    auth: { autoRefreshToken: false, persistSession: false },
  });
}

async function callAdminRpc<T>(name: string, args: Json): Promise<T | null> {
  const { data, error } = await adminClient().rpc(name, args);
  // Do not return database errors because they can reveal credential/challenge
  // state. Production monitoring records only a stable operation/result code.
  if (error) return null;
  return data as T;
}

async function requireRateLimit(
  _operation: "list_devices" | "enroll_phone" | "begin_tv_enrollment" | "complete_tv_enrollment" | "token" | "rotate" | "revoke",
  _userId: string,
  _deviceId: string | null,
  _request: Request,
): Promise<void> {
  // REVIEW GATE: replace this with a durable, atomic, fail-closed limiter prior
  // to deployment. Key by operation + user id + device id + a privacy-preserving
  // keyed/IP-derived bucket. Enforce small burst/window limits, concurrency
  // limits, and an account-wide enrollment cap. Never use in-memory edge state.
  throw new Error("durable rate limiter is not installed");
}

async function verifyAndroidTvAttestation(
  _attestation: AndroidTvAttestation,
  _expectedChallenge: string,
): Promise<{ publicJwk: JsonWebKey; keyId: string }> {
  // REVIEW GATE: this must fail closed until an independently reviewed verifier
  // is supplied. The verifier MUST:
  // 1. validate the full Android Key Attestation certificate chain against a
  //    pinned/current Android attestation root set, including key usage;
  // 2. compare the attestationChallenge with the raw, one-time challenge in
  //    constant time and bind it to the supplied public JWK;
  // 3. require the expected TV app package name and release signing-certificate
  //    digest in attestationApplicationId; never trust client package strings;
  // 4. require hardware-backed key security level, verified boot, and a locked
  //    device where those properties are available; explicitly reject unknown
  //    verification results instead of treating them as success;
  // 5. enforce chain/key algorithm, validity, serial/key-id replay protection,
  //    and a bounded accepted Android/TV compatibility policy.
  // Android Key Attestation alone does not prove a form factor. The product
  // policy also requires the authenticated QR-login TV flow to display a local
  // confirmation before the freshly enrolled device may begin a session.
  throw new Error("Android TV attestation verifier is not installed");
}

async function mintDeviceJwt(userId: string, device: {
  id: string; device_kind: "tv" | "phone"; credential_version: number;
}): Promise<string> {
  const privateJwk = JSON.parse(environment("DEVICE_JWT_PRIVATE_JWK")) as JsonWebKey;
  const signingKey = await importJWK(privateJwk, "ES256");
  const now = Math.floor(Date.now() / 1000);
  return await new SignJWT({
    role: "authenticated",
    chiroot_device_id: device.id,
    chiroot_device_kind: device.device_kind,
    chiroot_device_version: device.credential_version,
  })
    .setProtectedHeader({ alg: "ES256", kid: environment("DEVICE_JWT_KID"), typ: "JWT" })
    .setIssuer(environment("SUPABASE_AUTH_ISSUER"))
    .setAudience("authenticated")
    .setSubject(userId)
    .setIssuedAt(now)
    .setExpirationTime(now + DEVICE_TOKEN_SECONDS)
    .setJti(crypto.randomUUID())
    .sign(signingKey);
}

async function issueDeviceToken(userId: string, deviceId: string, credential: string) {
  const pepper = environment("DEVICE_CREDENTIAL_PEPPER");
  const credentialHash = await hmacSha256Hex(pepper, credential);
  const { data: device, error } = await adminClient()
    .from("tv_devices")
    .select("id,user_id,device_kind,credential_hash,credential_version,credential_expires_at,revoked_at")
    .eq("id", deviceId).eq("user_id", userId).maybeSingle();
  if (error || !device || device.revoked_at || !timingSafeEqual(device.credential_hash, credentialHash)
      || new Date(device.credential_expires_at) <= new Date()
      || (device.device_kind !== "tv" && device.device_kind !== "phone")) return null;
  const accessToken = await mintDeviceJwt(userId, device);
  return { access_token: accessToken, expires_in: DEVICE_TOKEN_SECONDS, device_id: device.id, device_kind: device.device_kind };
}

Deno.serve(async (request) => {
  if (request.method !== "POST") return response({ error: "method_not_allowed" }, 405);
  const account = await requireAccountSession(request);
  if (!account) return response({ error: "unauthorized" }, 401);
  const body = await request.json().catch(() => null) as Json | null;
  if (!body || typeof body.action !== "string") return response({ error: "bad_request" }, 400);

  try {
    if (body.action === "list_devices") {
      await requireRateLimit("list_devices", account.user.id, null, request);
      const { data, error } = await adminClient().from("tv_devices")
        .select("id,device_kind,device_label,last_seen_at,credential_expires_at,revoked_at")
        .eq("user_id", account.user.id).order("created_at", { ascending: false });
      // Deliberately redact credential hash/version, enrollment key, and pairing nonce fields.
      return error ? response({ error: "issuer_unavailable" }, 503) : response({ devices: data || [] });
    }

    if (body.action === "enroll_phone") {
      await requireRateLimit("enroll_phone", account.user.id, null, request);
      const credential = randomSecret(CREDENTIAL_BYTES);
      const hash = await hmacSha256Hex(environment("DEVICE_CREDENTIAL_PEPPER"), credential);
      const expiresAt = new Date(Date.now() + CREDENTIAL_LIFETIME_DAYS * 86_400_000).toISOString();
      const id = await callAdminRpc<string>("tv_admin_enroll_phone", {
        p_user_id: account.user.id, p_device_label: safeLabel(body.label, "Chiroot Phone"),
        p_credential_hash: hash, p_credential_expires_at: expiresAt,
      });
      if (!id) return response({ error: "enrollment_failed" }, 503);
      // Returned once over TLS. The client persists it only in secure storage
      // and never echoes it into URL parameters, analytics, crash reports, or logs.
      return response({ device_id: id, device_kind: "phone", credential }, 201);
    }

    if (body.action === "begin_tv_enrollment") {
      await requireRateLimit("begin_tv_enrollment", account.user.id, null, request);
      const challenge = randomSecret(CREDENTIAL_BYTES);
      const challengeHash = await hmacSha256Hex(environment("DEVICE_CREDENTIAL_PEPPER"), challenge);
      const expiresAt = new Date(Date.now() + ENROLLMENT_CHALLENGE_SECONDS * 1000).toISOString();
      const id = await callAdminRpc<string>("tv_admin_create_tv_enrollment_challenge", {
        p_user_id: account.user.id, p_challenge_hash: challengeHash, p_expires_at: expiresAt,
      });
      if (!id) return response({ error: "enrollment_unavailable" }, 503);
      return response({ enrollment_id: id, challenge, expires_at: expiresAt }, 201);
    }

    if (body.action === "complete_tv_enrollment") {
      const attestation = body.attestation as AndroidTvAttestation | undefined;
      if (!attestation || !isUuid(attestation.enrollment_id) || typeof attestation.challenge !== "string") {
        return response({ error: "bad_request" }, 400);
      }
      await requireRateLimit("complete_tv_enrollment", account.user.id, null, request);
      const verified = await verifyAndroidTvAttestation(attestation, attestation.challenge);
      const credential = randomSecret(CREDENTIAL_BYTES);
      const credentialHash = await hmacSha256Hex(environment("DEVICE_CREDENTIAL_PEPPER"), credential);
      const challengeHash = await hmacSha256Hex(environment("DEVICE_CREDENTIAL_PEPPER"), attestation.challenge);
      const expiresAt = new Date(Date.now() + CREDENTIAL_LIFETIME_DAYS * 86_400_000).toISOString();
      const id = await callAdminRpc<string>("tv_admin_complete_tv_enrollment", {
        p_challenge_id: attestation.enrollment_id, p_user_id: account.user.id,
        p_challenge_hash: challengeHash, p_device_label: safeLabel(body.label, "Chiroot TV"),
        p_credential_hash: credentialHash, p_credential_expires_at: expiresAt,
        p_device_public_key_jwk: verified.publicJwk, p_attestation_key_id: verified.keyId,
      });
      if (!id) return response({ error: "enrollment_failed" }, 403);
      return response({ device_id: id, device_kind: "tv", credential }, 201);
    }

    if (body.action === "token") {
      if (!isUuid(body.device_id) || typeof body.credential !== "string" || body.credential.length < 32) {
        return response({ error: "bad_request" }, 400);
      }
      await requireRateLimit("token", account.user.id, body.device_id, request);
      const token = await issueDeviceToken(account.user.id, body.device_id, body.credential);
      return token ? response(token) : response({ error: "unauthorized" }, 401);
    }

    if (body.action === "rotate") {
      if (!isUuid(body.device_id) || typeof body.credential !== "string" || body.credential.length < 32) {
        return response({ error: "bad_request" }, 400);
      }
      await requireRateLimit("rotate", account.user.id, body.device_id, request);
      const oldHash = await hmacSha256Hex(environment("DEVICE_CREDENTIAL_PEPPER"), body.credential);
      const credential = randomSecret(CREDENTIAL_BYTES);
      const newHash = await hmacSha256Hex(environment("DEVICE_CREDENTIAL_PEPPER"), credential);
      const expiresAt = new Date(Date.now() + CREDENTIAL_LIFETIME_DAYS * 86_400_000).toISOString();
      const version = await callAdminRpc<number>("tv_admin_rotate_device_credential", {
        p_device_id: body.device_id, p_user_id: account.user.id, p_old_credential_hash: oldHash,
        p_new_credential_hash: newHash, p_new_expires_at: expiresAt,
      });
      if (!version) return response({ error: "unauthorized" }, 401);
      return response({ credential, credential_version: version }, 200);
    }

    if (body.action === "revoke") {
      if (!isUuid(body.device_id)) return response({ error: "bad_request" }, 400);
      await requireRateLimit("revoke", account.user.id, body.device_id, request);
      const ok = await callAdminRpc<boolean>("tv_admin_revoke_device", {
        p_device_id: body.device_id, p_user_id: account.user.id,
      });
      return ok ? response({ ok: true }, 200) : response({ error: "revoke_failed" }, 503);
    }
  } catch {
    // No raw credential, JWT, nonce/challenge, internal SQL error, or attestation
    // detail is logged or returned. Rate-limiter/verifier failure is fail closed.
    return response({ error: "issuer_unavailable" }, 503);
  }

  return response({ error: "bad_request" }, 400);
});
