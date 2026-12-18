import { useEffect, useState, type FormEvent } from "react";
import { Download, Film, Play, Search, Share2 } from "lucide-react";
import { supabase, friendlyError } from "@/lib/supabase";
import { clipUrls, timeBR, todayBR, type ReplayClip, type ReplayCourt } from "@/lib/replay";
import { Field, Input, Select } from "@/components/ui/Field";
import { Button } from "@/components/ui/Button";
import { Alert, EmptyState } from "@/components/ui/Feedback";
import { LoadingBlock } from "@/components/ui/Spinner";
import { ARENA_WHATSAPP_URL } from "@/lib/contact";

/**
 * Busca de lances: quadra + dia + horário (como no app da quadra).
 * mode "public": sem login, só lances públicos (função replay_search).
 * mode "member": usuário logado; inclui lances da escolinha (RLS).
 */
export function ReplayBrowser({ mode }: { mode: "public" | "member" }) {
  const [courts, setCourts] = useState<ReplayCourt[] | null>(null);
  const [form, setForm] = useState({ code: "", day: todayBR(), start: "", minutes: "120" });
  const [clips, setClips] = useState<ReplayClip[] | null>(null);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    supabase.rpc("replay_public_courts").then(({ data, error }) => {
      if (error) return setError(friendlyError(error));
      const list = (data ?? []) as ReplayCourt[];
      setCourts(list);
      if (list.length === 1) setForm((f) => ({ ...f, code: list[0]!.code }));
    });
  }, []);

  async function onSearch(e?: FormEvent) {
    e?.preventDefault();
    if (!form.code) return setError("Escolha a quadra.");
    setError(""); setBusy(true);
    try {
      const start = form.start || "00:00";
      const minutes = form.start ? Number(form.minutes) : 1440;
      if (mode === "public") {
        const { data, error } = await supabase.rpc("replay_search", {
          p_court_code: form.code, p_day: form.day, p_start: start, p_minutes: minutes,
        });
        if (error) throw error;
        setClips((data ?? []) as ReplayClip[]);
      } else {
        const from = new Date(`${form.day}T${start}:00-03:00`);
        const to = new Date(from.getTime() + minutes * 60000);
        const { data: court } = await supabase.from("replay_courts").select("id").eq("code", form.code).single();
        const { data, error } = await supabase.from("replay_clips")
          .select("id, camera_label, recorded_at, duration_s, storage_path, thumb_path, bucket, is_private")
          .eq("court_id", court?.id ?? "").eq("status", "pronto")
          .gte("recorded_at", from.toISOString()).lt("recorded_at", to.toISOString())
          .order("recorded_at", { ascending: false }).limit(200);
        if (error) throw error;
        setClips((data ?? []) as ReplayClip[]);
      }
    } catch (err) {
      setError(friendlyError(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="space-y-5">
      <form onSubmit={onSearch} className="card grid gap-4 p-4 sm:grid-cols-2 lg:grid-cols-4" noValidate>
        <Field label="Quadra" htmlFor="rp-court">
          <Select id="rp-court" value={form.code} onChange={(e) => setForm({ ...form, code: e.target.value })} disabled={!courts}>
            <option value="">{courts ? "Escolha a quadra" : "Carregando..."}</option>
            {courts?.map((c) => <option key={c.code} value={c.code}>{c.name}</option>)}
          </Select>
        </Field>
        <Field label="Dia do jogo" htmlFor="rp-day">
          <Input id="rp-day" type="date" value={form.day} max={todayBR()} onChange={(e) => setForm({ ...form, day: e.target.value })} />
        </Field>
        <Field label="Hora inicial" htmlFor="rp-start" hint="Em branco = o dia todo">
          <Input id="rp-start" type="time" value={form.start} onChange={(e) => setForm({ ...form, start: e.target.value })} />
        </Field>
        <Field label="Duração" htmlFor="rp-min">
          <Select id="rp-min" value={form.minutes} disabled={!form.start} onChange={(e) => setForm({ ...form, minutes: e.target.value })}>
            {[60, 90, 120, 180].map((m) => <option key={m} value={m}>{m} minutos</option>)}
          </Select>
        </Field>
        <div className="sm:col-span-2 lg:col-span-4">
          <Button type="submit" loading={busy} className="w-full sm:w-auto"><Search className="h-4 w-4" /> Buscar lances</Button>
        </div>
      </form>

      {mode === "public" && !(clips && !busy) && <PlayHereButton />}
      {error && <Alert tone="error">{error}</Alert>}
      {busy && <LoadingBlock label="Buscando lances..." />}
      {!busy && clips && (clips.length === 0 ? (
        <div className="card">
          <EmptyState icon={Film} title="Nenhum lance encontrado">
            Confira a quadra, o dia e o horário. Os lances ficam disponíveis por tempo limitado.
          </EmptyState>
        </div>
      ) : (
        <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
          {clips.map((c) => <ClipCard key={c.id} clip={c} />)}
        </div>
      ))}
      {mode === "public" && !busy && clips && <PlayHereButton />}
    </div>
  );
}

/** Botão de WhatsApp para alugar a quadra (só na página pública). */
function PlayHereButton() {
  return (
    <div className="flex justify-center">
      <a
        href={ARENA_WHATSAPP_URL}
        target="_blank"
        rel="noopener noreferrer"
        className="inline-flex w-full items-center justify-center gap-2 rounded-xl bg-[#1A9E4B] px-5 py-3 text-base font-bold text-white shadow-sm transition hover:bg-[#15853F] focus:outline-none focus-visible:ring-2 focus-visible:ring-[#1A9E4B] focus-visible:ring-offset-2 sm:w-auto"
      >
        <span aria-hidden="true">⚽</span> Quero jogar aqui
      </a>
    </div>
  );
}

function ClipCard({ clip }: { clip: ReplayClip }) {
  const [urls, setUrls] = useState<{ video: string; thumb: string | null } | null>(null);
  const [playing, setPlaying] = useState(false);
  useEffect(() => { clipUrls(clip).then(setUrls); }, [clip]);

  const fileName = `lance-${clip.recorded_at.slice(0, 19).replace(/[:T]/g, "-")}.mp4`;

  async function share() {
    if (!urls) return;
    const text = `Meu lance na Arena Guaracy (${timeBR(clip.recorded_at)})`;
    if (navigator.share) {
      try {
        const blob = await fetch(urls.video).then((r) => r.blob());
        const file = new File([blob], fileName, { type: "video/mp4" });
        if (navigator.canShare?.({ files: [file] })) return await navigator.share({ files: [file], text });
        return await navigator.share({ url: urls.video, text });
      } catch { /* cancelado */ }
      return;
    }
    window.open(`https://wa.me/?text=${encodeURIComponent(`${text}: ${urls.video}`)}`, "_blank");
  }

  return (
    <div className="card overflow-hidden">
      <div className="relative aspect-video bg-navy-950">
        {playing && urls ? (
          <video src={urls.video} controls autoPlay playsInline className="h-full w-full" />
        ) : (
          <button className="group h-full w-full" onClick={() => setPlaying(true)} aria-label="Assistir lance">
            {urls?.thumb && <img src={urls.thumb} alt="" className="h-full w-full object-cover" loading="lazy" />}
            <span className="absolute inset-0 flex items-center justify-center">
              <span className="rounded-full bg-pitch-600 p-4 text-white shadow-lg transition group-hover:scale-110"><Play className="h-6 w-6" /></span>
            </span>
          </button>
        )}
      </div>
      <div className="flex items-center justify-between gap-2 p-3">
        <div>
          <p className="font-semibold text-navy-900">{timeBR(clip.recorded_at)}</p>
          <p className="text-xs text-slate-500">Câmera {clip.camera_label} · {clip.duration_s}s{clip.is_private ? " · reservado" : ""}</p>
        </div>
        <div className="flex gap-1">
          <a href={urls?.video} download={fileName} className="rounded-lg p-2 text-slate-600 hover:bg-slate-100" aria-label="Baixar"><Download className="h-5 w-5" /></a>
          <button onClick={share} className="rounded-lg p-2 text-pitch-700 hover:bg-pitch-50" aria-label="Compartilhar"><Share2 className="h-5 w-5" /></button>
        </div>
      </div>
    </div>
  );
}
