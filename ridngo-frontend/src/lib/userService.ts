import api from './api-client';
import { UserResponse, UpdateUserProfileRequest, PagedResultNotification, NotificationSettings, SettingsDto } from '@/types/api';

const notificationRequests = new Map<string, { at: number; promise: Promise<PagedResultNotification> }>();

export const userService = {
  // Récupérer le profil courant
  getMe: async () => {
    const res = await api.get<UserResponse>('/api/v1/users/me');
    return res.data;
  },

  // Mettre à jour le profil
  updateProfile: async (data: UpdateUserProfileRequest) => {
    const res = await api.put<UserResponse>('/api/v1/users/profile', data);
    return res.data;
  },

  // Changer le mot de passe
  changePassword: async (currentPassword: string, newPassword: string) => {
    await api.put('/api/v1/users/password', { currentPassword, newPassword });
  },

  // Récupérer les notifications paginées. La barre du haut et le menu demandent la même page au même
  // moment : une requête en cours (ou servie il y a moins de 2 s) est partagée au lieu d'être refaite.
  getNotifications: (page = 0, size = 10): Promise<PagedResultNotification> => {
    const key = `${page}:${size}`;
    const recent = notificationRequests.get(key);
    if (recent && Date.now() - recent.at < 2000) return recent.promise;
    const promise = api.get<PagedResultNotification>(`/api/v1/notifications?page=${page}&size=${size}`)
      .then(res => res.data);
    notificationRequests.set(key, { at: Date.now(), promise });
    promise.catch(() => notificationRequests.delete(key));
    return promise;
  },

  // Marquer une notification comme lue
  markAsRead: async (id: string) => {
    await api.patch(`/api/v1/notifications/${id}/read`);
    notificationRequests.clear();
  },

  // Marquer TOUTES les notifications comme lues
  markAllAsRead: async () => {
    await api.patch(`/api/v1/notifications/read-all`);
    notificationRequests.clear();
  },

  // Récupérer les préférences de notification
  getNotificationSettings: async (): Promise<NotificationSettings> => {
    const res = await api.get<NotificationSettings>('/api/v1/settings/notifications');
    return res.data;
  },

  // Mettre à jour les préférences
  updateNotificationSettings: async (settings: SettingsDto) => {
    await api.put('/api/v1/settings/notifications', settings);
  }
};