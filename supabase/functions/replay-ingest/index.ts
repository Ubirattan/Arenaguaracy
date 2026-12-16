// Edge Function: recebe os lances do Arena Replay (TV Box da quadra).
// O aparelho se identifica com o cabeçalho "x-device-token" (gerado pelo
// administrador). Nenhuma chave secreta do Supabase fica no aparelho.
//
// Ações (POST JSON):
//   { action: "config" }                                  -> duração do lance e patrocinadores
//   { action: "start", camera_label, recorded_at }        -> cria o lance e devolve URLs de envio
//   { action: "done",  clip_id, size_bytes }              -> marca o lance como pronto
//   { action: "fail",  clip_id, error }                   -> marca erro
//   { action: "heartbeat", status }                       -> aparelho avisa que está vivo
import { createClient } from "npm:@supabase/supabase-js@2.120.1";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "content-type, x-device-token",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};
const json = (b: unknown, s = 200) =>
  new Response(JSON.stringify(b), { status: s, headers: { ...cors, "Content-Type": "application/json" } });

async function sha256Hex(text: string) {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "Método não permitido" }, 405);

  const token = req.headers.get("x-device-token") ?? "";
  if (!/^arp_[0-9a-f]{64}$/.test(token)) return json({ error: "Aparelho não autorizado" }, 401);

  const db = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!, {
    auth: { persistSession: false },
  });
  const { data: dev } = await db.rpc("replay_device_by_token", { p_token_hash: await sha256Hex(token) }).maybeSingle();
  const device = dev as { device_id: string; court_id: string; court_code: string } | null;
  if (!device) return json({ error: "Aparelho não autorizado" }, 401);

  let body: Record<string, unknown>;
  try {
    body = await req.json();
  } catch {
    return json({ error: "JSON inválido" }, 400);
  }

  switch (body.action) {
    case "config": {
      const [{ data: s }, { data: sponsors }] = await Promise.all([
        db.from("settings").select("replay_clip_seconds, replay_retention_days, school_name").single(),
        db.from("replay_sponsors").select("name, image_path, position").eq("active", true).order("position"),
      ]);
      const pub = (p: string) => db.storage.from("replay-sponsors").getPublicUrl(p).data.publicUrl;
      return json({
        court_code: device.court_code,
        clip_seconds: s?.replay_clip_seconds ?? 20,
        sponsors: (sponsors ?? []).map((x) => ({ name: x.name, url: pub(x.image_path) })),
      });
    }

    case "heartbeat": {
      await db.from("replay_devices")
        .update({ last_seen_at: new Date().toISOString(), last_status: body.status ?? null })
        .eq("id", device.device_id);
      return json({ ok: true });
    }

    case "start": {
      const recordedAt = new Date(String(body.recorded_at ?? ""));
      if (isNaN(recordedAt.getTime()) || Math.abs(Date.now() - recordedAt.getTime()) > 7 * 864e5)
        return json({ error: "Data do lance inválida" }, 400);
      const camera = String(body.camera_label ?? "A").replace(/[^A-Za-z0-9]/g, "").slice(0, 4) || "A";

      const [{ data: isPrivate }, { data: s }] = await Promise.all([
        db.rpc("replay_is_private_time", { p_court: device.court_id, p_at: recordedAt.toISOString() }),
        db.from("settings").select("replay_clip_seconds, replay_retention_days").single(),
      ]);
      const bucket = isPrivate ? "replays-private" : "replays-public";
      const day = recordedAt.toISOString().slice(0, 10);
      const base = `${device.court_code}/${day}/${recordedAt.getTime()}-${camera}-${crypto.randomUUID().slice(0, 8)}`;
      const retention = s?.replay_retention_days ?? 15;

      const { data: clip, error } = await db.from("replay_clips").insert({
        court_id: device.court_id,
        device_id: device.device_id,
        camera_label: camera,
        recorded_at: recordedAt.toISOString(),
        duration_s: s?.replay_clip_seconds ?? 20,
        bucket,
        storage_path: `${base}.mp4`,
        thumb_path: `${base}.jpg`,
        is_private: !!isPrivate,
        expires_at: new Date(recordedAt.getTime() + retention * 864e5).toISOString(),
      }).select("id").single();
      if (error) return json({ error: error.message }, 500);

      const [v, t] = await Promise.all([
        db.storage.from(bucket).createSignedUploadUrl(`${base}.mp4`),
        db.storage.from(bucket).createSignedUploadUrl(`${base}.jpg`),
      ]);
      if (v.error || t.error) return json({ error: (v.error ?? t.error)!.message }, 500);

      // Limpeza preguiçosa: remove alguns lances vencidos a cada envio
      cleanup(db).catch((e) => console.error("cleanup", e));

      return json({ clip_id: clip.id, video_upload_url: v.data.signedUrl, thumb_upload_url: t.data.signedUrl });
    }

    case "done":
    case "fail": {
      const done = body.action === "done";
      const { error } = await db.from("replay_clips")
        .update(done ? { status: "pronto", size_bytes: Number(body.size_bytes) || null } : { status: "erro" })
        .eq("id", String(body.clip_id ?? ""))
        .eq("device_id", device.device_id);
      if (error) return json({ error: error.message }, 400);
      return json({ ok: true });
    }

    default:
      return json({ error: "Ação desconhecida" }, 400);
  }
});

// deno-lint-ignore no-explicit-any
async function cleanup(db: any) {
  const { data } = await db.rpc("replay_expired", { p_limit: 30 });
  const rows = (data ?? []) as { id: string; bucket: string; storage_path: string; thumb_path: string | null }[];
  if (!rows.length) return;
  const byBucket = new Map<string, string[]>();
  for (const r of rows) {
    const list = byBucket.get(r.bucket) ?? [];
    list.push(r.storage_path);
    if (r.thumb_path) list.push(r.thumb_path);
    byBucket.set(r.bucket, list);
  }
  for (const [bucket, paths] of byBucket) await db.storage.from(bucket).remove(paths);
  await db.from("replay_clips").delete().in("id", rows.map((r) => r.id));
}
