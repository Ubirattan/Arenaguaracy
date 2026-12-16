import { supabase } from "@/lib/supabase";

export interface ReplayClip {
  id: string;
  camera_label: string;
  recorded_at: string;
  duration_s: number;
  storage_path: string;
  thumb_path: string | null;
  bucket?: string;
  is_private?: boolean;
}

export interface ReplayCourt { id?: string; name: string; code: string; active?: boolean }

const base = (import.meta.env.VITE_SUPABASE_URL as string | undefined)?.replace(/\/$/, "") ?? "";

/** Link público (bucket replays-public / replay-sponsors) */
export const publicUrl = (bucket: string, path: string) => `${base}/storage/v1/object/public/${bucket}/${path}`;

/** Links do vídeo e da miniatura (privados recebem link temporário de 1 h) */
export async function clipUrls(c: ReplayClip): Promise<{ video: string; thumb: string | null }> {
  const bucket = c.bucket ?? "replays-public";
  if (bucket === "replays-public") {
    return { video: publicUrl(bucket, c.storage_path), thumb: c.thumb_path ? publicUrl(bucket, c.thumb_path) : null };
  }
  const paths = [c.storage_path, ...(c.thumb_path ? [c.thumb_path] : [])];
  const { data } = await supabase.storage.from(bucket).createSignedUrls(paths, 3600);
  return { video: data?.[0]?.signedUrl ?? "", thumb: c.thumb_path ? data?.[1]?.signedUrl ?? null : null };
}

export function timeBR(iso: string) {
  return new Date(iso).toLocaleTimeString("pt-BR", { timeZone: "America/Sao_Paulo", hour: "2-digit", minute: "2-digit", second: "2-digit" });
}

export function todayBR() {
  return new Date().toLocaleDateString("sv-SE", { timeZone: "America/Sao_Paulo" }); // AAAA-MM-DD
}

/** sha256 não é necessário no navegador: o token é gerado pelo banco. */
export function deviceConfigFile(serverUrl: string, token: string) {
  return JSON.stringify(
    {
      server_url: serverUrl,
      device_token: token,
      cam_a_url: "rtsp://IP_DA_CAMERA_A:554/cam/realmonitor?channel=1&subtype=0",
      cam_a_user: "admin",
      cam_a_pass: "",
      cam_b_url: "rtsp://IP_DA_CAMERA_B:554/cam/realmonitor?channel=1&subtype=0",
      cam_b_user: "admin",
      cam_b_pass: "",
      height: 480,
      baud: 115200,
    },
    null,
    2,
  );
}
