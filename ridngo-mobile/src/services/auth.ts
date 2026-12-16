import { KEYCHAIN } from './api';
import * as SecureStore from 'expo-secure-store';
import api from './api';
import { AuthResponse, UserObj } from '../types/api';
import { forceNextLogin, signInWithYowyob, SsoOutcome, SsoRole } from './sso';
import { tr } from '../i18n';

export type AuthResult = { success: boolean; role?: string; message?: string; cancelled?: boolean };

export const authService = {
  /**
   * Connexion (ou inscription avec le rôle choisi) par Yowyob One ID, puis ouverture de la session Ride&Go.
   * cancelled : la personne a fermé la fenêtre Yowyob, rien à signaler.
   */
  signIn: async (opts: { create?: boolean; role?: SsoRole } = {}): Promise<AuthResult> =>
    openSession(await signInWithYowyob(opts)),

  /** Ouvre la session à partir d'un retour Yowyob déjà échangé (écran auth/callback). */
  openSession: (outcome: SsoOutcome): Promise<AuthResult> => openSession(outcome),

  /** Révoque la session Kernel (sans bloquer si le serveur est injoignable), puis vide la session locale. */
  logout: async () => {
    try {
      const refreshToken = await SecureStore.getItemAsync('refreshToken');
      if (refreshToken) await api.post('/api/v1/auth/logout', { refreshToken }, { timeout: 10000 });
    } catch { /* hors ligne : la session locale est fermée quand même */ }
    await forceNextLogin();
    await SecureStore.deleteItemAsync('accessToken');
    await SecureStore.deleteItemAsync('refreshToken');
    await SecureStore.deleteItemAsync('user');
  },

  getUser: async (): Promise<UserObj | null> => {
    try {
      const raw = await SecureStore.getItemAsync('user');
      return raw ? JSON.parse(raw) : null;
    } catch { return null; }
  },

  isAuthenticated: async (): Promise<boolean> => {
    const token = await SecureStore.getItemAsync('accessToken');
    return !!token;
  },
};

const openSession = async (outcome: SsoOutcome): Promise<AuthResult> => {
  if (!outcome.ok) return { success: false, cancelled: outcome.cancelled, message: outcome.message };
  try {
    return await finalizeSession(outcome.auth);
  } catch {
    return { success: false, message: tr("La connexion Yowyob n'a pas abouti. Recommencez.") };
  }
};

const finalizeSession = async (authData: AuthResponse): Promise<{ success: boolean; role: string }> => {
  if (!authData.accessToken) throw new Error(tr("Token manquant"));
  await SecureStore.setItemAsync('accessToken', authData.accessToken, KEYCHAIN);
  if (authData.refreshToken) await SecureStore.setItemAsync('refreshToken', authData.refreshToken, KEYCHAIN);

  const isDriver = authData.roles?.includes('RIDE_AND_GO_DRIVER');
  const isAdmin = authData.roles?.includes('RIDE_AND_GO_ADMIN');

  let userProfile: any = {};
  try {
    const profileRes = await api.get(isDriver ? '/api/v1/users/me/driver-profile' : '/api/v1/users/me');
    userProfile = isDriver ? (profileRes.data.user || profileRes.data) : profileRes.data;
  } catch {
    userProfile = { id: authData.username, email: '', name: authData.username };
  }

  const userObj: UserObj = {
    id: userProfile.id || authData.username,
    name: userProfile.name || `${userProfile.firstName || ''} ${userProfile.lastName || ''}`.trim() || authData.username,
    email: userProfile.email || '',
    phone: userProfile.telephone,
    role: isDriver ? 'DRIVER' : isAdmin ? 'ADMIN' : 'PASSENGER',
  };

  await SecureStore.setItemAsync('user', JSON.stringify(userObj), KEYCHAIN);
  return { success: true, role: userObj.role };
};
