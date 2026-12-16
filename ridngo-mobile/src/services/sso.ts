import * as WebBrowser from 'expo-web-browser';
import * as Linking from 'expo-linking';
import * as SecureStore from 'expo-secure-store';
import api, { BASE_URL, KEYCHAIN } from './api';
import { AuthResponse, UserRole } from '../types/api';
import { tr } from '../i18n';

/**
 * Connexion et inscription par Yowyob One ID (YowAuth) : l'application n'a plus de formulaire.
 * Le serveur Ride&Go garde la clé de l'application et le vérificateur PKCE ; l'application garde seulement le
 * `state` du parcours, pour refuser un retour qu'elle n'a pas lancé.
 *
 * YowAuth n'accepte que des adresses de retour https : le portail revient sur la page relais du serveur
 * (/api/v1/auth/sso/mobile-callback), qui rend code et state à l'application par ridngo://auth/callback.
 */

WebBrowser.maybeCompleteAuthSession(); // sans effet hors web

export type SsoRole = Extract<UserRole, 'RIDE_AND_GO_PASSENGER' | 'RIDE_AND_GO_DRIVER'>;
export type SsoOutcome = { ok: true; auth: AuthResponse } | { ok: false; cancelled?: boolean; message?: string };

/** Page relais déclarée au Kernel : celle du serveur Ride&Go en https (http n'est pas accepté par YowAuth). */
export const SSO_REDIRECT_URI = process.env.EXPO_PUBLIC_SSO_REDIRECT_URI
  || (BASE_URL.startsWith('https://') ? `${BASE_URL}/api/v1/auth/sso/mobile-callback`
    : 'https://ridngo-dev.yowyob.com/ride-api/api/v1/auth/sso/mobile-callback');
/** Adresse où la page relais renvoie l'application (application.sso.mobile-app-redirect côté serveur). */
export const APP_RETURN_URL = process.env.EXPO_PUBLIC_SSO_APP_RETURN_URL || 'ridngo://auth/callback';

const PENDING_KEY = 'sso-pending';
const FORCE_LOGIN_KEY = 'sso-force-login';
const PENDING_TTL_MS = 15 * 60 * 1000;

// parcours en cours dans ce processus : l'écran auth/callback ne doit alors rien faire lui-même
let inFlight = false;
export const isSsoInFlight = () => inFlight;

const errorMessage = (error: any, fallback: string) => {
  if (error?.response) return error.response.data?.detail || error.response.data?.message || fallback;
  if (error?.isOffline) return tr("Impossible de joindre le serveur Ride&Go. Vérifiez votre connexion.");
  return fallback;
};

/** Après une déconnexion, Yowyob One ID redemande la connexion (sinon l'ancien compte reviendrait seul). */
export const forceNextLogin = () => SecureStore.setItemAsync(FORCE_LOGIN_KEY, '1', KEYCHAIN);

/**
 * Ouvre Yowyob One ID dans le navigateur intégré. create = inscription, avec le rôle choisi avant (posé sur le
 * compte Ride&Go au retour). Rend la session Ride&Go, ou cancelled si la personne a fermé la fenêtre.
 */
export const signInWithYowyob = async (opts: { create?: boolean; role?: SsoRole } = {}): Promise<SsoOutcome> => {
  if (inFlight) return { ok: false, cancelled: true };
  inFlight = true;
  try {
    const forceLogin = !opts.create && (await SecureStore.getItemAsync(FORCE_LOGIN_KEY)) === '1';
    let start: { authorizeUrl: string; state: string };
    try {
      start = (await api.post('/api/v1/auth/sso/start', {
        redirectUri: SSO_REDIRECT_URI,
        prompt: opts.create ? 'create' : forceLogin ? 'login' : null,
        role: opts.role ?? null,
      })).data;
    } catch (error: any) {
      return { ok: false, message: errorMessage(error, tr("Connexion Yowyob indisponible pour le moment.")) };
    }
    await SecureStore.setItemAsync(PENDING_KEY, JSON.stringify({ state: start.state, at: Date.now() }), KEYCHAIN);

    const result = await WebBrowser.openAuthSessionAsync(start.authorizeUrl, APP_RETURN_URL);
    if (result.type !== 'success') {
      await SecureStore.deleteItemAsync(PENDING_KEY);
      return { ok: false, cancelled: true };
    }
    const outcome = await completeFromUrl(result.url);
    if (outcome.ok) await SecureStore.deleteItemAsync(FORCE_LOGIN_KEY);
    return outcome;
  } finally {
    inFlight = false;
  }
};

/**
 * Retour du portail (ridngo://auth/callback?code&state) : vérifie que ce parcours a été lancé ici, puis le
 * serveur échange le code. Aussi appelé par l'écran auth/callback si l'application a été relancée entre-temps.
 */
export const completeFromUrl = async (url: string): Promise<SsoOutcome> => {
  const params = Linking.parse(url).queryParams ?? {};
  const value = (k: string) => (typeof params[k] === 'string' ? (params[k] as string) : undefined);
  const raw = await SecureStore.getItemAsync(PENDING_KEY);
  await SecureStore.deleteItemAsync(PENDING_KEY); // un state ne sert qu'une fois
  let pending: { state?: string; at?: number } = {};
  try { pending = raw ? JSON.parse(raw) : {}; } catch { /* illisible : refusé plus bas */ }

  const state = value('state');
  if (!state || state !== pending.state || Date.now() - (pending.at ?? 0) > PENDING_TTL_MS) {
    return { ok: false, message: tr("Cette connexion a expiré ou n'a pas été lancée depuis l'application. Recommencez.") };
  }
  if (value('error') || !value('code')) {
    return { ok: false, cancelled: value('error') === 'access_denied',
      message: value('error') === 'access_denied' ? undefined : tr("La connexion Yowyob n'a pas abouti. Recommencez.") };
  }
  try {
    const { data } = await api.post<AuthResponse>('/api/v1/auth/sso/callback', { code: value('code'), state });
    return { ok: true, auth: data };
  } catch (error: any) {
    return { ok: false, message: errorMessage(error, tr("La connexion Yowyob n'a pas abouti. Recommencez.")) };
  }
};
