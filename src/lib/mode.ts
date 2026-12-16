/**
 * Modo do site.
 * - "replay": só o Arena Replay (página pública de lances + painel do administrador).
 * - "escola" (padrão): sistema completo da escolinha, com o replay incluído.
 * Definido em VITE_APP_MODE (.env.production).
 */
export const REPLAY_ONLY = import.meta.env.VITE_APP_MODE === "replay";
export const HOME_AFTER_LOGIN = REPLAY_ONLY ? "/admin" : "/";
