/* eslint-disable @typescript-eslint/no-explicit-any */
import api from './api-client';
import { UserRole } from '@/types/api';
import { handleApiError } from '@/utils/error-handler';

/**
 * Connexion et inscription par Yowyob One ID (YowAuth) : Ride&Go n'a plus de formulaire.
 * Le serveur Ride&Go garde la clé de l'application et le vérificateur PKCE ; le navigateur garde seulement le
 * `state` du parcours, pour refuser un retour qu'il n'a pas lancé (protection contre la falsification).
 *
 * Le portail s'ouvre dans une fenêtre réduite, comme « Se connecter avec Google » ; si le navigateur la bloque,
 * l'onglet part sur le portail et revient sur /auth/callback.
 */

export type SsoRole = Extract<UserRole, 'RIDE_AND_GO_PASSENGER' | 'RIDE_AND_GO_DRIVER'>;
export type SsoPrompt = 'login' | 'create';
type Pending = { mode: 'popup' | 'redirect'; at: number };

/** Message de fin de parcours envoyé par la fenêtre de connexion à la page qui l'a ouverte. */
export type SsoResult = { type: 'ridngo:sso'; ok: true; redirectUrl: string } | { type: 'ridngo:sso'; ok: false; message: string };

const PENDING_PREFIX = 'ridngo-sso:';
const PENDING_TTL_MS = 15 * 60 * 1000;
export const SSO_CHANNEL = 'ridngo-sso';
const POPUP_NAME = 'ridngo-sso';

export const callbackUrl = () => `${window.location.origin}/auth/callback`;

const remember = (state: string, mode: Pending['mode']) => {
  // ménage des parcours abandonnés
  Object.keys(localStorage).filter(k => k.startsWith(PENDING_PREFIX)).forEach(k => {
    try { if (Date.now() - (JSON.parse(localStorage.getItem(k) || '{}').at ?? 0) > PENDING_TTL_MS) localStorage.removeItem(k); }
    catch { localStorage.removeItem(k); }
  });
  localStorage.setItem(PENDING_PREFIX + state, JSON.stringify({ mode, at: Date.now() } satisfies Pending));
};

/** Parcours lancé par ce navigateur pour ce state (lu une seule fois), sinon null. */
export const takePending = (state: string | null): Pending | null => {
  if (!state) return null;
  const key = PENDING_PREFIX + state;
  const raw = localStorage.getItem(key);
  localStorage.removeItem(key);
  try {
    const pending = raw ? (JSON.parse(raw) as Pending) : null;
    return pending && Date.now() - pending.at <= PENDING_TTL_MS ? pending : null;
  } catch { return null; }
};

const openPopup = (): Window | null => {
  const width = 480, height = 760;
  const left = Math.max(0, window.screenX + (window.outerWidth - width) / 2);
  const top = Math.max(0, window.screenY + (window.outerHeight - height) / 2);
  const popup = window.open('', POPUP_NAME, `popup=yes,width=${width},height=${height},left=${left},top=${top}`);
  try {
    if (popup) {
      popup.document.title = 'Yowyob One ID';
      popup.document.body.innerHTML = '<p style="font-family:system-ui,sans-serif;text-align:center;margin-top:40vh;color:#555">Yowyob One ID…</p>';
    }
  } catch { /* fenêtre déjà sur le portail : rien à afficher */ }
  return popup;
};

/**
 * Ouvre Yowyob One ID. À appeler directement dans le clic (sinon la fenêtre est bloquée).
 * prompt 'create' = inscription ; role = rôle choisi avant l'inscription, posé sur le compte au retour.
 */
export const startSso = async (opts: { prompt?: SsoPrompt; role?: SsoRole } = {}):
  Promise<{ ok: true; mode: Pending['mode'] } | { ok: false; message: string }> => {
  const popup = openPopup();
  try {
    const { data } = await api.post<{ authorizeUrl: string; state: string }>('/api/v1/auth/sso/start', {
      redirectUri: callbackUrl(), prompt: opts.prompt ?? null, role: opts.role ?? null,
    });
    const mode: Pending['mode'] = popup && !popup.closed ? 'popup' : 'redirect';
    remember(data.state, mode);
    if (mode === 'popup') {
      popup!.location.href = data.authorizeUrl;
      popup!.focus();
    } else {
      window.location.assign(data.authorizeUrl);
    }
    return { ok: true, mode };
  } catch (error: any) {
    popup?.close();
    return { ok: false, message: handleApiError(error, 'auth') };
  }
};

/**
 * Écoute la fin du parcours ouvert en fenêtre réduite. BroadcastChannel et non window.opener : le portail
 * envoie Cross-Origin-Opener-Policy, qui coupe le lien avec la fenêtre dès qu'elle l'affiche.
 */
export const onSsoResult = (listener: (result: SsoResult) => void): (() => void) => {
  const accept = (data: any) => { if (data?.type === 'ridngo:sso') listener(data as SsoResult); };
  const channel = typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel(SSO_CHANNEL) : null;
  if (channel) channel.onmessage = (e) => accept(e.data);
  // navigateurs sans BroadcastChannel : la fenêtre dépose le résultat dans le localStorage
  const onStorage = (e: StorageEvent) => {
    if (e.key === SSO_CHANNEL && e.newValue) { try { accept(JSON.parse(e.newValue)); } catch { /* ignoré */ } }
  };
  window.addEventListener('storage', onStorage);
  return () => { channel?.close(); window.removeEventListener('storage', onStorage); };
};

/** Côté fenêtre de connexion : rend le résultat à la page qui l'a ouverte. */
export const publishSsoResult = (result: SsoResult) => {
  if (typeof BroadcastChannel !== 'undefined') {
    const channel = new BroadcastChannel(SSO_CHANNEL);
    channel.postMessage(result);
    channel.close();
  }
  localStorage.setItem(SSO_CHANNEL, JSON.stringify(result));
  localStorage.removeItem(SSO_CHANNEL);
};
