/**
 * Logomarca oficial: escudo da Arena Guaracy (public/logo.png, 223x256,
 * fundo transparente, contorno branco — funciona em fundo claro e escuro).
 */
import { REPLAY_ONLY } from "@/lib/mode";

const OFFICIAL_LOGO = "/logo.png";
const LOGO_RATIO = 223 / 256; // largura / altura do escudo

/** `size` é a altura; a largura segue a proporção do escudo (sem esticar). */
export function Logo({ size = 40 }: { size?: number }) {
  return (
    <img
      src={OFFICIAL_LOGO}
      alt="Arena Guaracy"
      width={Math.round(size * LOGO_RATIO)}
      height={size}
      className="shrink-0 object-contain"
      style={{ width: Math.round(size * LOGO_RATIO), height: size }}
    />
  );
}

export function Brand({ dark = true }: { dark?: boolean }) {
  return (
    <div className="flex items-center gap-3">
      <Logo size={40} />
      <div className="leading-tight">
        <div className={dark ? "text-base font-extrabold tracking-tight text-white" : "text-base font-extrabold tracking-tight text-navy-900"}>
          Arena Guaracy
        </div>
        <div className={dark ? "text-[11px] font-medium uppercase tracking-widest text-pitch-400" : "text-[11px] font-medium uppercase tracking-widest text-pitch-600"}>
          {REPLAY_ONLY ? "Arena Replay" : "Escola de Futebol"}
        </div>
      </div>
    </div>
  );
}
