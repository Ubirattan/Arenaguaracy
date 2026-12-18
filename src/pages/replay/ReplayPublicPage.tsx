import { Link } from "react-router-dom";
import { Brand } from "@/components/ui/Logo";
import { ReplayBrowser } from "./ReplayBrowser";
import { InstallAppButton } from "./InstallAppButton";
import { REPLAY_ONLY } from "@/lib/mode";

/** Página pública (sem login): arena-guaracy/replay */
export function ReplayPublicPage() {
  return (
    <div className="min-h-screen bg-slate-50">
      <header className="bg-navy-900 pt-safe">
        <div className="mx-auto flex max-w-6xl items-center justify-between px-4 py-4">
          <Brand />
          <Link to="/login" className="text-sm font-semibold text-pitch-400 hover:underline">{REPLAY_ONLY ? "Administração" : "Área da escola"}</Link>
        </div>
        <div className="mx-auto max-w-6xl px-4 pb-8 pt-2">
          <h1 className="text-3xl font-extrabold text-white">Arena Replay</h1>
          <p className="mt-1 text-navy-100">Apertou o botão na quadra? Encontre seu lance aqui.</p>
          <InstallAppButton />
        </div>
      </header>
      <main className="mx-auto -mt-4 max-w-6xl px-4 pb-12">
        <ReplayBrowser mode="public" />
        {!REPLAY_ONLY && (
          <p className="mt-8 text-center text-xs text-slate-500">
            Lances gravados nos horários da escolinha não aparecem nesta busca (proteção de menores).
          </p>
        )}
      </main>
    </div>
  );
}

/** Mesma busca, dentro do app, para usuários logados (inclui lances da escolinha) */
export function ReplayMemberPage() {
  return (
    <>
      <div className="mb-6">
        <h1 className="text-2xl font-bold tracking-tight text-navy-900">Arena Replay</h1>
        <p className="mt-1 text-sm text-slate-500">Lances gravados pelas câmeras da quadra.</p>
      </div>
      <ReplayBrowser mode="member" />
    </>
  );
}
