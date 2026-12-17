/* eslint-disable @typescript-eslint/no-explicit-any */
import api from './api-client';
import { AuthResponse } from '@/types/api';
import { handleApiError } from '@/utils/error-handler';
import { clearOfflineCache } from '@/components/providers/QueryProvider';
import { homeFor } from '@/components/layout/RouteGuard';
import { clearSession } from '@/lib/session';
import { tr } from '@/lib/i18n';

export type AuthResult = { success: true; redirectUrl: string } | { success: false; message: string };

/**
 * Retour de Yowyob One ID : le serveur Ride&Go échange le code (avec sa clé et le vérificateur PKCE), crée le
 * compte Ride&Go au premier passage avec le rôle choisi avant l'inscription, puis la session s'ouvre ici.
 */
export const completeSso = async (code: string, state: string): Promise<AuthResult> => {
  try {
    const res = await api.post<AuthResponse>('/api/v1/auth/sso/callback', { code, state });
    return await finalizeSession(res.data);
  } catch (error: any) {
    return { success: false, message: handleApiError(error, 'auth') };
  }
};

/**
 * Déconnexion : session Kernel révoquée, session locale vidée, puis fermeture de la session Yowyob One ID
 * (sinon le prochain clic sur « Connexion » reconnecterait la personne sans rien lui demander).
 */
export const logout = async (): Promise<void> => {
  let target = '/';
  try {
    const res = await api.post<{ logoutUrl?: string }>('/api/v1/auth/logout', {
      refreshToken: localStorage.getItem('refreshToken'),
      returnTo: `${window.location.origin}/`,
    });
    if (res.data?.logoutUrl) target = res.data.logoutUrl;
  } catch { /* Kernel injoignable : la session locale est fermée quand même */ }
  clearSession();
  await clearOfflineCache();
  window.location.href = target;
};

/** Compte Yowyob venu pour la première fois sans avoir choisi de profil : attend son choix sur /auth/role. */
export const PENDING_ROLE_KEY = 'pendingRoleRefreshToken';

/** Profil choisi au premier passage : le serveur crée le compte Ride&Go avec ce rôle, puis la session s'ouvre. */
export const chooseRole = async (role: 'RIDE_AND_GO_PASSENGER' | 'RIDE_AND_GO_DRIVER'): Promise<AuthResult> => {
  const refreshToken = localStorage.getItem(PENDING_ROLE_KEY);
  if (!refreshToken) return { success: false, message: tr("Cette connexion a expiré. Recommencez.") };
  try {
    const res = await api.post<AuthResponse>('/api/v1/auth/role', { refreshToken, role });
    localStorage.removeItem(PENDING_ROLE_KEY);
    return await finalizeSession(res.data);
  } catch (error: any) {
    return { success: false, message: handleApiError(error, 'auth') };
  }
};

const finalizeSession = async (authData: AuthResponse): Promise<AuthResult> => {
  if (!authData?.accessToken) throw new Error(tr("Token manquant"));

  // compte Yowyob encore inconnu de Ride&Go : aucun rôle tant que la personne n'a pas choisi son profil
  if (!authData.roles?.length) {
    localStorage.setItem(PENDING_ROLE_KEY, authData.refreshToken);
    return { success: true, redirectUrl: '/auth/role' };
  }

  localStorage.setItem('accessToken', authData.accessToken);
  if (authData.refreshToken) localStorage.setItem('refreshToken', authData.refreshToken);

  const isDriver = authData.roles.includes('RIDE_AND_GO_DRIVER');
  const profileRes = await api.get(isDriver ? '/api/v1/users/me/driver-profile' : '/api/v1/users/me');

  // Le profil complet renvoyé par le backend
  const userProfile = isDriver ? profileRes.data.user : profileRes.data;

  // On stocke TOUT le profil pour les besoins futurs (numéro, etc.)
  localStorage.setItem('user-full', JSON.stringify(userProfile));

  // On stocke l'objet simplifié utilisé par la Navbar
  const userObj = {
    id: userProfile.id,
    name: userProfile.name || `${userProfile.firstName} ${userProfile.lastName}`,
    username: userProfile.username || userProfile.name?.split(' ')[0] || userProfile.firstName,
    email: userProfile.email,
    photoUri: userProfile.photoUri,
    phone: userProfile.telephone, // CRUCIAL : On ajoute le téléphone ici
    // Priorité ADMIN > DRIVER > PASSENGER (l'ordre des rôles renvoyés n'est pas garanti)
    role: ['ADMIN', 'DRIVER', 'PASSENGER'].find(r =>
      [...(userProfile.roles || []), ...(authData.roles || [])].includes(`RIDE_AND_GO_${r}`)) || 'PASSENGER'
  };

  localStorage.setItem('user', JSON.stringify(userObj));
  // le cache hors ligne peut contenir les données du compte précédent
  await clearOfflineCache();

  return { success: true, redirectUrl: homeFor(userObj.role as 'ADMIN' | 'DRIVER' | 'PASSENGER') };
};
