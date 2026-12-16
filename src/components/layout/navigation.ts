import {
  BarChart3, Bell, Film, Tv, CalendarDays, ClipboardCheck, CreditCard, GraduationCap, Home, Settings,
  ShieldCheck, UserCircle, Users, UsersRound, Wallet, type LucideIcon,
} from "lucide-react";
import type { UserRole } from "@/types/database";
import { REPLAY_ONLY } from "@/lib/mode";

export interface NavItem {
  to: string;
  label: string;
  /** rótulo curto para a barra inferior do celular */
  short?: string;
  icon: LucideIcon;
  roles: UserRole[];
  /** aparece na barra inferior do celular */
  mobile?: boolean;
}

export const NAV_ITEMS: NavItem[] = [
  { to: "/", label: "Início", icon: Home, roles: ["admin", "professor", "responsavel"], mobile: true },
  { to: "/atletas", label: "Atletas", icon: Users, roles: ["admin", "professor"], mobile: true },
  { to: "/meus-atletas", label: "Meus atletas", icon: Users, roles: ["responsavel"], mobile: true },
  { to: "/responsaveis", label: "Responsáveis", icon: UsersRound, roles: ["admin"] },
  { to: "/professores", label: "Professores", icon: GraduationCap, roles: ["admin"] },
  { to: "/turmas", label: "Turmas e horários", short: "Turmas", icon: CalendarDays, roles: ["admin", "professor", "responsavel"], mobile: true },
  { to: "/presenca", label: "Presença", icon: ClipboardCheck, roles: ["admin", "professor"], mobile: true },
  { to: "/frequencia", label: "Frequência", icon: ClipboardCheck, roles: ["responsavel"] },
  { to: "/financeiro", label: "Financeiro", icon: Wallet, roles: ["admin"], mobile: true },
  { to: "/mensalidades", label: "Mensalidades", short: "Mensal.", icon: CreditCard, roles: ["responsavel"], mobile: true },
  { to: "/comunicados", label: "Comunicados", short: "Avisos", icon: Bell, roles: ["admin", "professor", "responsavel"], mobile: true },
  { to: "/replays", label: "Arena Replay", short: "Replay", icon: Film, roles: ["admin", "professor", "responsavel"] },
  { to: "/replay-admin", label: "Replay: câmeras e patrocínio", icon: Tv, roles: ["admin"] },
  { to: "/relatorios", label: "Relatórios", icon: BarChart3, roles: ["admin"] },
  { to: "/usuarios", label: "Usuários e acessos", icon: ShieldCheck, roles: ["admin"] },
  { to: "/configuracoes", label: "Configurações", icon: Settings, roles: ["admin"] },
  { to: "/perfil", label: "Meu perfil", icon: UserCircle, roles: ["admin", "professor", "responsavel"] },
];

/** Menu do site "só replay" */
export const REPLAY_NAV_ITEMS: NavItem[] = [
  { to: "/admin", label: "Câmeras e patrocínio", short: "Câmeras", icon: Tv, roles: ["admin"], mobile: true },
  { to: "/admin/lances", label: "Lances gravados", short: "Lances", icon: Film, roles: ["admin", "professor", "responsavel"], mobile: true },
  { to: "/admin/usuarios", label: "Usuários e acessos", short: "Usuários", icon: ShieldCheck, roles: ["admin"], mobile: true },
  { to: "/admin/perfil", label: "Meu perfil", short: "Perfil", icon: UserCircle, roles: ["admin", "professor", "responsavel"] },
];

export const navFor = (role: UserRole) => (REPLAY_ONLY ? REPLAY_NAV_ITEMS : NAV_ITEMS).filter((i) => i.roles.includes(role));
/** Item que só fica ativo na rota exata (página inicial do menu) */
export const isRootItem = (to: string) => to === (REPLAY_ONLY ? "/admin" : "/");
