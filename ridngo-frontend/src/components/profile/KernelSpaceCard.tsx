"use client"
import React, { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { Building2, CheckCircle2, Clock, AlertCircle, Loader2, RefreshCw } from 'lucide-react';
import { toast } from 'react-hot-toast';
import api from '@/lib/api-client';
import { tr } from '@/lib/i18n';

export type KernelSpace = {
  status: 'NOT_STARTED' | 'NEEDS_ORGANIZATION' | 'PENDING_APPROVAL' | 'READY' | 'ERROR';
  ready: boolean;
  message: string;
  businessActorId?: string;
  organizationId?: string;
  agencyId?: string;
  /** Organisation demandée par le chauffeur, en attente d'envoi ou de validation. */
  requestedOrganization?: string;
};

const STATUS: Record<KernelSpace['status'], { label: string; tone: string; Icon: typeof CheckCircle2 }> = {
  READY: { label: 'Prêt', tone: 'text-green-600 dark:text-green-400 bg-green-500/10', Icon: CheckCircle2 },
  NEEDS_ORGANIZATION: { label: 'Organisation à créer', tone: 'text-orange-btn bg-orange-btn/10', Icon: Building2 },
  PENDING_APPROVAL: { label: 'En attente de validation', tone: 'text-orange-btn bg-orange-btn/10', Icon: Clock },
  ERROR: { label: 'À finaliser', tone: 'text-red-500 bg-red-500/10', Icon: AlertCircle },
  NOT_STARTED: { label: 'Pas encore créé', tone: 'text-foreground/60 bg-foreground/10', Icon: Clock },
};

// Après une validation Yowyob, le token doit être renouvelé pour porter les droits de la nouvelle organisation
const refreshSession = async () => {
  const refreshToken = localStorage.getItem('refreshToken');
  if (!refreshToken) return;
  const res = await api.post('/api/v1/auth/refresh', { refreshToken });
  localStorage.setItem('accessToken', res.data.accessToken);
  localStorage.setItem('refreshToken', res.data.refreshToken);
  api.defaults.headers.common['Authorization'] = `Bearer ${res.data.accessToken}`;
};

/** Espace Yowyob d'un chauffeur : son organisation et son agence sur le Kernel (rien pour un passager). */
export default function KernelSpaceCard() {
  const queryClient = useQueryClient();
  const [retrying, setRetrying] = useState(false);
  const { data: space } = useQuery<KernelSpace>({
    queryKey: ['kernelSpace'],
    queryFn: async () => (await api.get('/api/v1/users/me/kernel-space')).data,
  });

  // un passager est un simple utilisateur Yowyob : pas d'espace à afficher
  if (!space || space.status === 'NOT_STARTED') return null;
  const { label, tone, Icon } = STATUS[space.status] ?? STATUS.NOT_STARTED;

  const retry = async () => {
    setRetrying(true);
    try {
      const next: KernelSpace = (await api.post('/api/v1/users/me/kernel-space')).data;
      if (next.ready) await refreshSession();
      queryClient.setQueryData(['kernelSpace'], next);
      if (next.ready) toast.success(tr("Votre espace Yowyob est prêt."));
      else toast(tr(next.message));
    } catch (err: any) { // eslint-disable-line @typescript-eslint/no-explicit-any
      toast.error(err.response?.data?.detail || tr("Action impossible pour le moment."));
    } finally {
      setRetrying(false);
    }
  };

  return (
    <div className="glass p-6 border-none shadow-sm space-y-4 bg-foreground/5">
      <div className="flex items-center justify-between gap-3">
        <p className="text-[9px] font-black uppercase opacity-40 tracking-widest">{tr("Espace Yowyob")}</p>
        <span className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[10px] font-black uppercase tracking-wider ${tone}`}>
          <Icon size={12} /> {tr(label)}
        </span>
      </div>
      <div className="flex items-start gap-3 text-xs">
        <Building2 size={16} className="opacity-50 shrink-0 mt-0.5" />
        <p className="opacity-70 font-medium leading-relaxed">
          {space.ready ? tr("Votre organisation et votre agence sont actives sur Yowyob.") : tr(space.message)}
        </p>
      </div>
      {space.status === 'NEEDS_ORGANIZATION' && (
        <a href="/driver/onboarding"
          className="w-full flex items-center justify-center gap-2 py-3 rounded-2xl bg-orange-btn text-white text-xs font-black uppercase tracking-widest">
          <Building2 size={14} /> {tr("Créer mon organisation")}
        </a>
      )}
      {!space.ready && space.status !== 'NEEDS_ORGANIZATION' && (
        <button type="button" onClick={retry} disabled={retrying}
          className="w-full flex items-center justify-center gap-2 py-3 rounded-2xl bg-foreground/10 hover:bg-orange-btn hover:text-white text-xs font-black uppercase tracking-widest transition-colors disabled:opacity-50">
          {retrying ? <Loader2 size={14} className="animate-spin" /> : <RefreshCw size={14} />} {tr("Vérifier à nouveau")}
        </button>
      )}
    </div>
  );
}
