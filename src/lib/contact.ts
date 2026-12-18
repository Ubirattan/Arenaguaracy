/** Contato da Arena mostrado na página pública (botão "Quero jogar aqui"). Troque aqui. */
export const ARENA_WHATSAPP = "5511975925218"; // (11) 97592-5218
export const ARENA_WHATSAPP_MESSAGE =
  "Olá! Vi os lances no Arena Replay e quero alugar a quadra. Quais horários estão livres?";

export const ARENA_WHATSAPP_URL =
  `https://wa.me/${ARENA_WHATSAPP}?text=${encodeURIComponent(ARENA_WHATSAPP_MESSAGE)}`;
