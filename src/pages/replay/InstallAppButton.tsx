import { useState } from "react";
import { Modal } from "@/components/ui/Modal";
import { Button } from "@/components/ui/Button";
import { detectPlatform, promptInstall, useInstallState, type InstallPlatform } from "@/lib/install";

const STEPS: Record<InstallPlatform, { title: string; steps: string[] }> = {
  ios: {
    title: "Instalar no iPhone ou iPad",
    steps: [
      "Toque no botão Compartilhar (o quadrado com a seta para cima).",
      "Escolha \u201cAdicionar à Tela de Início\u201d.",
      "Toque em \u201cAdicionar\u201d.",
    ],
  },
  "inapp-ios": {
    title: "Abra no Safari",
    steps: [
      "Este navegador, dentro de outro aplicativo, não instala sites.",
      "Toque nos três pontinhos (\u2026) e escolha \u201cAbrir no navegador\u201d ou \u201cAbrir no Safari\u201d.",
      "No Safari, toque em Compartilhar e depois em \u201cAdicionar à Tela de Início\u201d.",
    ],
  },
  "inapp-android": {
    title: "Abra no Chrome",
    steps: [
      "Este navegador, dentro de outro aplicativo, não instala sites.",
      "Toque nos três pontinhos (\u22ee) e escolha \u201cAbrir no Chrome\u201d ou \u201cAbrir no navegador\u201d.",
      "No Chrome, toque de novo em \u201cBaixar o aplicativo\u201d.",
    ],
  },
  other: {
    title: "Instalar o aplicativo",
    steps: [
      "Toque no menu do navegador (\u22ee, no canto de cima).",
      "Escolha \u201cInstalar aplicativo\u201d ou \u201cAdicionar à tela inicial\u201d.",
      "Confirme. O Arena Replay vai aparecer na tela do celular.",
    ],
  },
};

/** Botão "Baixar o aplicativo": instala o site no celular (PWA). */
export function InstallAppButton() {
  const { canPrompt, hidden } = useInstallState();
  const [help, setHelp] = useState<InstallPlatform | null>(null);
  if (hidden) return null;

  async function onClick() {
    if (canPrompt && (await promptInstall())) return;
    setHelp(detectPlatform());
  }

  const info = help ? STEPS[help] : null;
  return (
    <>
      <button
        type="button"
        onClick={onClick}
        className="mt-4 inline-flex w-full items-center justify-center gap-2 rounded-xl border border-white/30 bg-white/10 px-5 py-3 text-base font-bold text-white transition hover:bg-white/20 sm:w-auto"
      >
        <span aria-hidden="true">📲</span> Baixar o aplicativo
      </button>
      <Modal
        open={!!info}
        title={info?.title ?? ""}
        onClose={() => setHelp(null)}
        footer={<Button onClick={() => setHelp(null)} className="w-full sm:w-auto">Entendi</Button>}
      >
        <ol className="list-decimal space-y-2 pl-5 text-slate-700">
          {info?.steps.map((s) => <li key={s}>{s}</li>)}
        </ol>
      </Modal>
    </>
  );
}
