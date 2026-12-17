import { KEYCHAIN } from './api';
import * as SecureStore from 'expo-secure-store';
import api from './api';
import { AuthResponse, UserObj } from '../types/api';
import { forceNextLogin, signInWithYowyob, SsoOutcome, SsoRole } from './sso';
import { tr } from '../i18n';

/** needsRole : compte Yowyob inconnu de Ride&Go, à envoyer sur l'écran du choix de profil. */
export type AuthResult = { success: boolean; role?: string; message?: string; cancelled?: boolean; needsRole?: boolean };

const PENDING_ROLE_KEY = 'pendingRoleRefreshToken';

export const authService = {
  /**
   * Connexion (ou inscription avec le rôle choisi) par Yowyob One ID, puis ouverture de la session Ride&Go.
   * cancelled : la personne a fermé la fenêtre Yowyob, rien à signaler.
   */
  signIn: async (opts: { create?: boolean; role?: SsoRole } = {}): Promise<AuthResult> =>
    openSession(await signInWithYowyob(opts)),

  /** Ouvre la session à partir d'un retour Yowyob déjà échangé (écran auth/callback). */
  openSession: (outcome: SsoOutcome): Promise<AuthResult> => openSession(outcome),

  /** Profil choisi au premier passage : le serveur crée le compte Ride&Go avec ce rôle, puis la session s'ouvre. */
  chooseRole: async (role: SsoRole): Promise<AuthResult> => {
    const refreshToken = await SecureStore.getItemAsync(PENDING_ROLE_KEY);
    if (!refreshToken) return { success: false, message: tr("Cette connexion a expiré. Recommencez.") };
    try {
      const { data } = await api.post<AuthResponse>('/api/v1/auth/role', { refreshToken, role });
      await SecureStore.deleteItemAsync(PENDING_ROLE_KEY);
      return await finalizeSession(data);
    } catch (e: any) {
      return { success: false, message: e?.response?.data?.detail || tr("La connexion Yowyob n'a pas abouti. Recommencez.") };
    }
  },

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

const finalizeSession = async (authData: AuthResponse): Promise<AuthResult> => {
  if (!authData.accessToken) throw new Error(tr("Token manquant"));
  // compte Yowyob encore inconnu de Ride&Go : aucun rôle tant que la personne n'a pas choisi son profil
  if (!authData.roles?.length) {
    await SecureStore.setItemAsync(PENDING_ROLE_KEY, authData.refreshToken, KEYCHAIN);
    return { success: false, needsRole: true };
  }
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
