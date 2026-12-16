import { useCallback, useEffect, useState, type FormEvent, type ReactNode } from "react";
import { Copy, Download, ImagePlus, Plus, Trash2, Tv } from "lucide-react";
import { supabase, friendlyError } from "@/lib/supabase";
import { deviceConfigFile, publicUrl } from "@/lib/replay";
import { WEEKDAYS } from "@/lib/format";
import { REPLAY_ONLY } from "@/lib/mode";
import { Button } from "@/components/ui/Button";
import { Field, Input, Select } from "@/components/ui/Field";
import { Alert, Badge, PageHeader } from "@/components/ui/Feedback";
import { ConfirmDialog, Modal } from "@/components/ui/Modal";
import { LoadingBlock } from "@/components/ui/Spinner";
import { useToast } from "@/components/ui/Toast";

interface Court { id: string; name: string; code: string; active: boolean }
interface Device { id: string; court_id: string; name: string; active: boolean; last_seen_at: string | null; last_status: Record<string, unknown> | null }
interface Window { id: string; court_id: string | null; weekday: number; start_time: string; end_time: string; description: string | null }
interface Sponsor { id: string; name: string; image_path: string; position: number; active: boolean }

function Section({ title, description, children, action }: { title: string; description?: string; children: ReactNode; action?: ReactNode }) {
  return (
    <section className="card p-5">
      <div className="mb-4 flex flex-wrap items-start justify-between gap-2">
        <div>
          <h2 className="font-semibold text-navy-900">{title}</h2>
          {description && <p className="mt-1 text-sm text-slate-500">{description}</p>}
        </div>
        {action}
      </div>
      {children}
    </section>
  );
}

export function ReplayAdminPage() {
  const toast = useToast();
  const [courts, setCourts] = useState<Court[] | null>(null);
  const [devices, setDevices] = useState<Device[]>([]);
  const [windows, setWindows] = useState<Window[]>([]);
  const [sponsors, setSponsors] = useState<Sponsor[]>([]);
  const [settings, setSettings] = useState({ replay_clip_seconds: 20, replay_retention_days: 15 });
  const [error, setError] = useState("");
  const [newToken, setNewToken] = useState<string | null>(null);
  const [confirm, setConfirm] = useState<null | { title: string; run: () => Promise<unknown> }>(null);

  const load = useCallback(async () => {
    const [c, d, w, s, st] = await Promise.all([
      supabase.from("replay_courts").select("*").order("name"),
      supabase.from("replay_devices").select("id, court_id, name, active, last_seen_at, last_status").order("created_at"),
      supabase.from("replay_private_windows").select("*").order("weekday").order("start_time"),
      supabase.from("replay_sponsors").select("*").order("position"),
      supabase.from("settings").select("replay_clip_seconds, replay_retention_days").single(),
    ]);
    const err = c.error || d.error || w.error || s.error || st.error;
    if (err) return setError(friendlyError(err));
    setCourts(c.data as Court[]); setDevices(d.data as Device[]); setWindows(w.data as Window[]);
    setSponsors(s.data as Sponsor[]); if (st.data) setSettings(st.data);
  }, []);
  useEffect(() => { load(); }, [load]);

  async function run(p: PromiseLike<{ error: unknown }>, ok: string) {
    const { error } = await p;
    if (error) toast.error(friendlyError(error)); else { toast.success(ok); await load(); }
  }

  // ---- Quadras
  const [courtForm, setCourtForm] = useState({ name: "", code: "" });
  async function addCourt(e: FormEvent) {
    e.preventDefault();
    if (courtForm.name.trim().length < 2 || !/^[A-Za-z0-9-]{1,12}$/.test(courtForm.code)) return toast.error("Informe o nome e um código curto (letras/números, ex.: Q1).");
    await run(supabase.from("replay_courts").insert({ name: courtForm.name.trim(), code: courtForm.code.toUpperCase() }), "Quadra cadastrada.");
    setCourtForm({ name: "", code: "" });
  }

  async function addDevice(court: Court) {
    const { data, error } = await supabase.rpc("replay_create_device", { p_court: court.id, p_name: `TV Box ${court.name}` });
    if (error) return toast.error(friendlyError(error));
    setNewToken(data as string);
    load();
  }

  // ---- Horários da escolinha
  const [winForm, setWinForm] = useState({ court_id: "", weekday: "1", start_time: "", end_time: "", description: "" });
  async function addWindow(e: FormEvent) {
    e.preventDefault();
    if (!winForm.start_time || !winForm.end_time || winForm.end_time <= winForm.start_time) return toast.error("Informe início e fim (o fim deve ser depois do início).");
    await run(supabase.from("replay_private_windows").insert({
      court_id: winForm.court_id || null, weekday: Number(winForm.weekday),
      start_time: winForm.start_time, end_time: winForm.end_time, description: winForm.description || null,
    }), "Horário reservado adicionado.");
  }

  // ---- Patrocinadores
  const [spName, setSpName] = useState("");
  const [spFile, setSpFile] = useState<File | null>(null);
  const [spInputKey, setSpInputKey] = useState(0);
  const [uploading, setUploading] = useState(false);
  async function addSponsor(e: FormEvent) {
    e.preventDefault();
    if (!spName.trim() || !spFile) return toast.error("Informe o nome e escolha a imagem do logo.");
    if (spFile.size > 2 * 1024 * 1024) return toast.error("Imagem muito grande (máximo 2 MB).");
    setUploading(true);
    const ext = spFile.name.split(".").pop()?.toLowerCase() || "png";
    const path = `${crypto.randomUUID()}.${ext}`;
    const up = await supabase.storage.from("replay-sponsors").upload(path, spFile, { contentType: spFile.type });
    if (up.error) { setUploading(false); return toast.error(friendlyError(up.error)); }
    await run(supabase.from("replay_sponsors").insert({ name: spName.trim(), image_path: path, position: sponsors.length }), "Patrocinador adicionado. As TV Boxes atualizam em até 30 minutos.");
    setUploading(false); setSpName(""); setSpFile(null); setSpInputKey((k) => k + 1);
  }

  async function saveSettings(e: FormEvent) {
    e.preventDefault();
    await run(supabase.from("settings").update(settings).eq("id", true), "Ajustes salvos.");
  }

  if (error) return <Alert tone="error">{error}</Alert>;
  if (!courts) return <LoadingBlock />;
  const courtName = (id: string | null) => (id ? courts.find((c) => c.id === id)?.name ?? "—" : "Todas as quadras");

  return (
    <>
      <PageHeader title="Arena Replay" subtitle={REPLAY_ONLY ? "Quadra, TV Box e patrocinadores." : "Câmeras da quadra, TV Box, patrocinadores e privacidade."} />
      <div className="space-y-6">
        <Section title="Quadras e TV Box" description="Cada quadra tem um código que o jogador escolhe ao buscar o lance.">
          <div className="space-y-3">
            {courts.map((c) => (
              <div key={c.id} className="rounded-lg border border-slate-200 p-3">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <p className="font-semibold text-slate-800">{c.name} <Badge tone="navy">{c.code}</Badge></p>
                  <Button size="sm" variant="secondary" onClick={() => addDevice(c)}><Tv className="h-4 w-4" /> Cadastrar TV Box</Button>
                </div>
                {devices.filter((d) => d.court_id === c.id).map((d) => {
                  const online = d.last_seen_at && Date.now() - new Date(d.last_seen_at).getTime() < 3 * 60_000;
                  const cams = (d.last_status?.cameras ?? {}) as Record<string, string>;
                  return (
                    <div key={d.id} className="mt-2 flex flex-wrap items-center justify-between gap-2 rounded-md bg-slate-50 px-3 py-2 text-sm">
                      <div>
                        <span className="font-medium">{d.name}</span>{" "}
                        <Badge tone={online ? "green" : "red"}>{online ? "online" : "offline"}</Badge>
                        <p className="text-xs text-slate-500">
                          {d.last_seen_at ? `Último sinal: ${new Date(d.last_seen_at).toLocaleString("pt-BR")}` : "Ainda não conectou"}
                          {Object.entries(cams).map(([k, v]) => ` · Câmera ${k}: ${v}`).join("")}
                        </p>
                      </div>
                      <button className="rounded p-1 text-red-600 hover:bg-red-50" aria-label="Remover TV Box"
                        onClick={() => setConfirm({ title: `Remover ${d.name}? Ela deixará de enviar lances.`, run: () => run(supabase.from("replay_devices").delete().eq("id", d.id), "TV Box removida.") })}>
                        <Trash2 className="h-4 w-4" />
                      </button>
                    </div>
                  );
                })}
              </div>
            ))}
          </div>
          <form onSubmit={addCourt} className="mt-4 grid gap-3 sm:grid-cols-[1fr_140px_auto] sm:items-end">
            <Field label="Nova quadra" htmlFor="ct-name"><Input id="ct-name" placeholder="Quadra 1" value={courtForm.name} onChange={(e) => setCourtForm({ ...courtForm, name: e.target.value })} /></Field>
            <Field label="Código" htmlFor="ct-code"><Input id="ct-code" placeholder="Q1" value={courtForm.code} onChange={(e) => setCourtForm({ ...courtForm, code: e.target.value })} /></Field>
            <Button type="submit"><Plus className="h-4 w-4" /> Adicionar</Button>
          </form>
        </Section>

        {!REPLAY_ONLY && (
        <Section title="Horários da escolinha" description="Lances gravados nesses horários não aparecem na busca pública: só professores, responsáveis e administração veem.">
          <ul className="mb-4 divide-y divide-slate-100">
            {windows.length === 0 && <li className="py-2 text-sm text-slate-500">Nenhum horário reservado.</li>}
            {windows.map((w) => (
              <li key={w.id} className="flex items-center justify-between py-2 text-sm">
                <span>{WEEKDAYS[w.weekday]} {w.start_time.slice(0, 5)}–{w.end_time.slice(0, 5)} · {courtName(w.court_id)}{w.description ? ` · ${w.description}` : ""}</span>
                <button className="rounded p-1 text-red-600 hover:bg-red-50" aria-label="Remover horário"
                  onClick={() => run(supabase.from("replay_private_windows").delete().eq("id", w.id), "Horário removido.")}><Trash2 className="h-4 w-4" /></button>
              </li>
            ))}
          </ul>
          <form onSubmit={addWindow} className="grid gap-3 sm:grid-cols-3 lg:grid-cols-6 lg:items-end">
            <Field label="Quadra" htmlFor="w-court"><Select id="w-court" value={winForm.court_id} onChange={(e) => setWinForm({ ...winForm, court_id: e.target.value })}>
              <option value="">Todas</option>{courts.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}</Select></Field>
            <Field label="Dia" htmlFor="w-day"><Select id="w-day" value={winForm.weekday} onChange={(e) => setWinForm({ ...winForm, weekday: e.target.value })}>
              {WEEKDAYS.map((d, i) => <option key={i} value={i}>{d}</option>)}</Select></Field>
            <Field label="Início" htmlFor="w-s"><Input id="w-s" type="time" value={winForm.start_time} onChange={(e) => setWinForm({ ...winForm, start_time: e.target.value })} /></Field>
            <Field label="Fim" htmlFor="w-e"><Input id="w-e" type="time" value={winForm.end_time} onChange={(e) => setWinForm({ ...winForm, end_time: e.target.value })} /></Field>
            <Field label="Descrição" htmlFor="w-d"><Input id="w-d" placeholder="Sub-9" value={winForm.description} onChange={(e) => setWinForm({ ...winForm, description: e.target.value })} /></Field>
            <Button type="submit"><Plus className="h-4 w-4" /> Adicionar</Button>
          </form>
        </Section>
        )}

        <Section title="Patrocinadores" description="Logos que aparecem na faixa do vídeo. Use imagens PNG com fundo transparente ou branco.">
          <div className="mb-4 grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
            {sponsors.map((s) => (
              <div key={s.id} className="flex items-center gap-3 rounded-lg border border-slate-200 p-2">
                <img src={publicUrl("replay-sponsors", s.image_path)} alt={s.name} className="h-10 w-16 rounded bg-white object-contain" />
                <div className="min-w-0 flex-1">
                  <p className="truncate text-sm font-medium">{s.name}</p>
                  <button className="text-xs text-pitch-700 hover:underline" onClick={() => run(supabase.from("replay_sponsors").update({ active: !s.active }).eq("id", s.id), "Atualizado.")}>
                    {s.active ? "Ativo — pausar" : "Pausado — ativar"}
                  </button>
                </div>
                <button className="rounded p-1 text-red-600 hover:bg-red-50" aria-label="Remover patrocinador"
                  onClick={() => setConfirm({ title: `Remover ${s.name}?`, run: async () => { await supabase.storage.from("replay-sponsors").remove([s.image_path]); return run(supabase.from("replay_sponsors").delete().eq("id", s.id), "Patrocinador removido."); } })}>
                  <Trash2 className="h-4 w-4" />
                </button>
              </div>
            ))}
          </div>
          <form onSubmit={addSponsor} className="grid gap-3 sm:grid-cols-[1fr_1fr_auto] sm:items-end">
            <Field label="Nome" htmlFor="sp-n"><Input id="sp-n" value={spName} onChange={(e) => setSpName(e.target.value)} /></Field>
            <Field label="Logo (PNG/JPG/WebP)" htmlFor="sp-f"><Input key={spInputKey} id="sp-f" type="file" accept="image/png,image/jpeg,image/webp" onChange={(e) => setSpFile(e.target.files?.[0] ?? null)} /></Field>
            <Button type="submit" loading={uploading}><ImagePlus className="h-4 w-4" /> Adicionar</Button>
          </form>
        </Section>

        <Section title="Ajustes">
          <form onSubmit={saveSettings} className="grid gap-3 sm:grid-cols-[1fr_1fr_auto] sm:items-end">
            <Field label="Duração do lance (segundos)" htmlFor="st-s"><Input id="st-s" type="number" min={5} max={60} value={settings.replay_clip_seconds} onChange={(e) => setSettings({ ...settings, replay_clip_seconds: Number(e.target.value) })} /></Field>
            <Field label="Guardar lances por (dias)" htmlFor="st-r" hint="Lances mais antigos são apagados sozinhos."><Input id="st-r" type="number" min={1} max={90} value={settings.replay_retention_days} onChange={(e) => setSettings({ ...settings, replay_retention_days: Number(e.target.value) })} /></Field>
            <Button type="submit">Salvar</Button>
          </form>
        </Section>
      </div>

      <Modal open={!!newToken} title="TV Box cadastrada" onClose={() => setNewToken(null)}
        footer={<Button onClick={() => setNewToken(null)}>Concluir</Button>}>
        <div className="space-y-3 text-sm">
          <Alert tone="warning" title="Guarde agora">Esta chave aparece só uma vez. Se perder, cadastre a TV Box de novo.</Alert>
          <code className="block break-all rounded bg-slate-100 p-2 text-xs">{newToken}</code>
          <div className="flex flex-wrap gap-2">
            <Button size="sm" variant="secondary" onClick={() => { navigator.clipboard.writeText(newToken ?? ""); toast.success("Chave copiada."); }}><Copy className="h-4 w-4" /> Copiar chave</Button>
            <Button size="sm" onClick={() => {
              const blob = new Blob([deviceConfigFile(import.meta.env.VITE_SUPABASE_URL as string, newToken ?? "")], { type: "application/json" });
              const a = document.createElement("a"); a.href = URL.createObjectURL(blob); a.download = "arena-replay.json"; a.click();
            }}><Download className="h-4 w-4" /> Baixar arena-replay.json</Button>
          </div>
          <p className="text-slate-600">Abra o arquivo, preencha o endereço, usuário e senha das câmeras, copie para um pendrive e, na TV Box, use <b>Configurações → Importar arquivo</b>.</p>
        </div>
      </Modal>

      <ConfirmDialog open={!!confirm} danger title="Confirmar" message={confirm?.title} confirmLabel="Remover"
        onConfirm={async () => { await confirm?.run(); setConfirm(null); }} onCancel={() => setConfirm(null)} />
    </>
  );
}
