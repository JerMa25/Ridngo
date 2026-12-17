import { router } from 'expo-router';
import React, { createContext, useContext, useState, useEffect, ReactNode } from 'react';
import { authService, AuthResult } from '../services/auth';
import { SsoOutcome, SsoRole } from '../services/sso';
import { onSessionExpired } from '../services/api';
import { UserObj } from '../types/api';
import { tr } from '../i18n';

interface AuthContextType {
  user: UserObj | null;
  isLoading: boolean;
  isGuest: boolean;
  /** Connexion, ou inscription (create) avec le rôle choisi, par Yowyob One ID. */
  signIn: (opts?: { create?: boolean; role?: SsoRole }) => Promise<AuthResult>;
  /** Session à partir d'un retour Yowyob reçu par l'écran auth/callback (application relancée). */
  openSession: (outcome: SsoOutcome) => Promise<AuthResult>;
  logout: () => Promise<void>;
  refreshUser: () => Promise<void>;
  setAsGuest: () => void;
  /** Premier passage d'un compte Yowyob : profil choisi (passager ou chauffeur). */
  chooseRole: (role: SsoRole) => Promise<AuthResult>;
}

const AuthContext = createContext<AuthContextType | null>(null);

export const AuthProvider = ({ children }: { children: ReactNode }) => {
  const [user, setUser] = useState<UserObj | null>(null);
  const [isLoading, setIsLoading] = useState(true);
  const [isGuest, setIsGuest] = useState(false);

  useEffect(() => {
    loadUser();
    onSessionExpired(() => { setUser(null); setIsGuest(true); });
    return () => onSessionExpired(null);
  }, []);

  const loadUser = async () => {
    try {
      const u = await authService.getUser();
      if (u) {
        setUser(u);
        setIsGuest(false);
      } else {
        setUser(null);
        setIsGuest(true);
      }
    } catch (e) {
      setIsGuest(true);
    } finally {
      setIsLoading(false);
    }
  };

  /** Session ouverte : profil rechargé ; compte sans rôle : écran du choix de profil (rien à signaler ailleurs). */
  const settle = async (result: AuthResult): Promise<AuthResult> => {
    if (result.success) await loadUser();
    if (result.needsRole) {
      router.replace('/choose-role');
      return { success: false, cancelled: true, needsRole: true };
    }
    return result;
  };

  const signIn = async (opts?: { create?: boolean; role?: SsoRole }) => settle(await authService.signIn(opts));

  const openSession = async (outcome: SsoOutcome) => settle(await authService.openSession(outcome));

  const chooseRole = async (role: SsoRole) => settle(await authService.chooseRole(role));

  const logout = async () => {
    await authService.logout();
    setUser(null);
    setIsGuest(true);
  };

  const setAsGuest = () => {
    setIsGuest(true);
  };

  const refreshUser = async () => {
    await loadUser();
  };

  return (
    <AuthContext.Provider value={{ user, isLoading, isGuest, signIn, openSession, logout, refreshUser, setAsGuest, chooseRole }}>
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = () => {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error(tr("useAuth must be used within AuthProvider"));
  return ctx;
};
