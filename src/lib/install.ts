/**
 * Instalação do site como aplicativo (PWA) no celular do jogador.
 * O evento beforeinstallprompt é captado aqui, antes do React montar
 * (este módulo é importado primeiro em main.tsx), para não ser perdido.
 */
import { useSyncExternalStore } from "react";

interface BeforeInstallPromptEvent extends Event {
  prompt(): Promise<void>;
  userChoice: Promise<{ outcome: "accepted" | "dismissed" }>;
}

let deferred: BeforeInstallPromptEvent | null = null;
let installed = false;
const listeners = new Set<() => void>();
const emit = () => listeners.forEach((l) => l());

if (typeof window !== "undefined") {
  window.addEventListener("beforeinstallprompt", (e) => {
    e.preventDefault(); // guarda para o botão "Baixar o aplicativo"
    deferred = e as BeforeInstallPromptEvent;
    emit();
  });
  window.addEventListener("appinstalled", () => {
    installed = true;
    deferred = null;
    emit();
  });
  window.matchMedia?.("(display-mode: standalone)").addEventListener?.("change", emit);
}

/** Já aberto como aplicativo (tela inicial)? */
export function isStandalone(): boolean {
  if (typeof window === "undefined") return false;
  return window.matchMedia?.("(display-mode: standalone)").matches === true
    || (navigator as Navigator & { standalone?: boolean }).standalone === true;
}

export type InstallPlatform = "inapp-ios" | "inapp-android" | "ios" | "other";

/** Qual instrução mostrar quando o navegador não oferece a instalação direta. */
export function detectPlatform(ua = navigator.userAgent, touchPoints = navigator.maxTouchPoints ?? 0): InstallPlatform {
  // iPadOS se apresenta como Mac, mas tem tela de toque
  const ios = /iPhone|iPad|iPod/i.test(ua) || (/Macintosh/i.test(ua) && touchPoints > 1);
  const inApp = /FBAN|FBAV|FB_IAB|FBIOS|Instagram|Line\/|Twitter|TikTok|musical_ly|Snapchat/i.test(ua);
  if (inApp) return ios ? "inapp-ios" : "inapp-android";
  return ios ? "ios" : "other";
}

/** Abre a janela de instalação do navegador. Devolve false se não houver. O evento só serve uma vez. */
export async function promptInstall(): Promise<boolean> {
  const e = deferred;
  if (!e) return false;
  deferred = null;
  emit();
  try {
    await e.prompt();
    await e.userChoice;
  } catch { /* navegador recusou */ }
  return true;
}

function snapshot() {
  return `${deferred ? 1 : 0}${installed ? 1 : 0}${isStandalone() ? 1 : 0}`;
}

export function useInstallState() {
  const s = useSyncExternalStore((cb) => { listeners.add(cb); return () => listeners.delete(cb); }, snapshot, () => "000");
  return { canPrompt: s[0] === "1", hidden: s[1] === "1" || s[2] === "1" };
}
