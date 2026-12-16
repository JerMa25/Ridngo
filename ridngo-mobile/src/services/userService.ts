import { KEYCHAIN } from './api';
import api from './api';
import * as SecureStore from 'expo-secure-store';
import { tr } from '../i18n';

export const driverService = {
  becomeDriver: async (data: any) => {
    const response = await api.post('/api/v1/users/driver', data);
    return response.data;
  },

  getDriverProfile: async () => {
    const response = await api.get('/api/v1/users/me/driver-profile');
    return response.data;
  },

  toggleOnlineStatus: async (isOnline: boolean) => {
    const response = await api.post(`/api/v1/drivers/status/online?isOnline=${isOnline}`);
    return response.data;
  },
};

// Après une validation Yowyob, le token doit être renouvelé pour porter les droits de la nouvelle organisation
const refreshSession = async () => {
  const refreshToken = await SecureStore.getItemAsync('refreshToken');
  if (!refreshToken) return;
  const res = await api.post('/api/v1/auth/refresh', { refreshToken });
  await SecureStore.setItemAsync('accessToken', res.data.accessToken, KEYCHAIN);
  await SecureStore.setItemAsync('refreshToken', res.data.refreshToken, KEYCHAIN);
  api.defaults.headers.common['Authorization'] = `Bearer ${res.data.accessToken}`;
};

export const userService = {
  getMe: async () => {
    const res = await api.get('/api/v1/users/me');
    return res.data;
  },

  /** Organisation freelance + agence Kernel de l'utilisateur (créées à la première connexion). */
  getKernelSpace: async () => (await api.get('/api/v1/users/me/kernel-space')).data,

  /** Relance les étapes restantes (après validation Yowyob) puis renouvelle la session si l'espace est prêt. */
  retryKernelSpace: async () => {
    const space = (await api.post('/api/v1/users/me/kernel-space')).data;
    if (space?.ready) await refreshSession();
    return space;
  },

  getUserById: async (userId: string) => {
    const res = await api.get(`/api/v1/users/${userId}`);
    return res.data;
  },

  updateProfile: async (data: { firstName?: string; lastName?: string; phone?: string }) => {
    const res = await api.put('/api/v1/users/profile', data);
    // la session locale garde l'ancien nom sinon (en-têtes, accueil)
    try {
      const stored = JSON.parse((await SecureStore.getItemAsync('user')) || '{}');
      const name = `${data.firstName || ''} ${data.lastName || ''}`.trim();
      await SecureStore.setItemAsync('user', JSON.stringify({ ...stored, ...(name && { name }), ...(data.phone && { phone: data.phone }) }), KEYCHAIN);
    } catch { /* session absente */ }
    return res.data;
  },

  updateProfileWithPhoto: async (data: { firstName?: string; lastName?: string; phone?: string }, photo?: any) => {
    const profile = await userService.updateProfile(data);
    if (!photo) return profile;
    // Photo stockée dans le Kernel (file-core) via POST /api/v1/users/me/photo (multipart, champ "file")
    const mimeType = photo.mimeType || photo.type || 'image/jpeg';
    const ext = mimeType.includes('png') ? 'png' : 'jpg';
    const fileName = photo.fileName || photo.name || `profile_${Date.now()}.${ext}`;
    const formData = new FormData();
    formData.append('file', { uri: photo.uri, name: fileName, type: mimeType } as any);
    // axios (XHR natif) et non fetch : le fetch d'Expo SDK 58 refuse les parts { uri } ("Unsupported FormDataPart")
    try {
      const res = await api.post('/api/v1/users/me/photo', formData, { headers: { 'Content-Type': 'multipart/form-data' } });
      return { ...profile, ...(res.data || {}) };
    } catch (e: any) {
      throw new Error(e?.response?.data?.detail || tr("Impossible d'envoyer la photo."));
    }
  },

  changePassword: async (currentPassword: string, newPassword: string) => {
    await api.put('/api/v1/users/password', { currentPassword, newPassword });
  },

  getNotifications: async (page = 0, size = 10) => {
    const res = await api.get(`/api/v1/notifications?page=${page}&size=${size}`);
    return res.data;
  },

  markNotificationRead: async (id: string) => {
    await api.patch(`/api/v1/notifications/${id}/read`);
  },

  markAllRead: async () => {
    await api.patch('/api/v1/notifications/read-all');
  },

  getNotificationSettings: async () => {
    try {
      const res = await api.get('/api/v1/settings/notifications');
      return res.data;
    } catch {
      return { pushEnabled: true, emailEnabled: true, smsEnabled: false, whatsappEnabled: false };
    }
  },

  updateNotificationSettings: async (settings: {
    push?: boolean; email?: boolean; sms?: boolean; whatsapp?: boolean;
  }) => {
    try {
      await api.put('/api/v1/settings/notifications', settings);
    } catch { /* ignore */ }
  },
};

export const geocodeService = {
  search: async (query: string): Promise<Array<{ name: string; lat: number; lon: number }>> => {
    try {
      const res = await fetch(
        `https://nominatim.openstreetmap.org/search?format=json&q=${encodeURIComponent(query)}&countrycodes=cm&limit=5`,
        { headers: { 'Accept-Language': 'fr' } }
      );
      const data = await res.json();
      return data.map((item: any) => ({
        name: item.display_name,
        lat: parseFloat(item.lat),
        lon: parseFloat(item.lon),
      }));
    } catch {
      return [];
    }
  },

  reverseGeocode: async (lat: number, lon: number): Promise<string> => {
    try {
      const res = await fetch(
        `https://nominatim.openstreetmap.org/reverse?format=json&lat=${lat}&lon=${lon}`,
        { headers: { 'Accept-Language': 'fr' } }
      );
      const data = await res.json();
      return data.display_name || `${lat.toFixed(4)}, ${lon.toFixed(4)}`;
    } catch {
      return `${lat.toFixed(4)}, ${lon.toFixed(4)}`;
    }
  },
};
