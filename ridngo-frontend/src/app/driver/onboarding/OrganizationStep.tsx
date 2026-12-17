"use client"
import React, { useEffect, useState } from 'react';
import { Building2, Clock, FileUp, Loader2, RefreshCw } from 'lucide-react';
import toast from 'react-hot-toast';
import api from '@/lib/api-client';
import { tr } from '@/lib/i18n';
import type { KernelSpace } from '@/components/profile/KernelSpaceCard';

// Pièces d'une organisation (catégories du Kernel) ; la pièce d'identité du responsable est obligatoire
const DOCUMENTS = [
  { part: 'identityDocument', label: "Pièce d'identité du responsable (CNI ou passeport)", required: true },
  { part: 'businessRegistration', label: 'Registre de commerce (RCCM)', required: false },
  { part: 'taxCard', label: 'Carte de contribuable (NIU)', required: false },
  { part: 'statutes', label: 'Statuts', required: false },
  { part: 'otherDocument', label: 'Autre pièce', required: false },
] as const;

type Part = typeof DOCUMENTS[number]['part'];

// Après une validation Yowyob, le token doit être renouvelé pour porter les droits de la nouvelle organisation
const refreshSession = async () => {
  const refreshToken = localStorage.getItem('refreshToken');
  if (!refreshToken) return;
  const res = await api.post('/api/v1/auth/refresh', { refreshToken });
  localStorage.setItem('accessToken', res.data.accessToken);
  localStorage.setItem('refreshToken', res.data.refreshToken);
};

/**
 * Un chauffeur est un business actor propriétaire d'une organisation Yowyob (ses véhicules y sont rangés) : il la
 * crée ici avec les informations et les pièces que le Kernel attend, puis Yowyob la valide.
 */
export default function OrganizationStep({ onReady }: { onReady: () => void }) {
  const [space, setSpace] = useState<KernelSpace | null>(null);
  const [busy, setBusy] = useState(false);
  const [files, setFiles] = useState<Partial<Record<Part, File>>>({});
  const [form, setForm] = useState({
    shortName: '', longName: '', description: '', email: '', ceoName: '',
    businessRegistrationNumber: '', taxNumber: '', legalForm: '', yearFounded: '', websiteUrl: '',
    individualBusiness: true,
  });

  useEffect(() => {
    api.get<KernelSpace>('/api/v1/users/me/kernel-space')
      .then(res => { if (res.data.ready) onReady(); else setSpace(res.data); })
      .catch(() => setSpace({ status: 'NOT_STARTED', ready: false, message: '' }));
  }, [onReady]);

  const recheck = async () => {
    setBusy(true);
    try {
      const next = (await api.post<KernelSpace>('/api/v1/users/me/kernel-space')).data;
      if (next.ready) { await refreshSession(); toast.success(tr("Votre organisation est validée.")); onReady(); return; }
      setSpace(next);
      toast(tr(next.message));
    } catch (err: any) { // eslint-disable-line @typescript-eslint/no-explicit-any
      toast.error(err.response?.data?.detail || tr("Action impossible pour le moment."));
    } finally { setBusy(false); }
  };

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!files.identityDocument) { toast.error(tr("Ajoutez la pièce d'identité du responsable.")); return; }
    setBusy(true);
    try {
      const data = new FormData();
      const payload = { ...form, yearFounded: form.yearFounded ? Number(form.yearFounded) : null };
      data.append('data', new Blob([JSON.stringify(payload)], { type: 'application/json' }));
      Object.entries(files).forEach(([part, file]) => { if (file) data.append(part, file); });
      const next = (await api.post<KernelSpace>('/api/v1/users/me/kernel-organization', data)).data;
      if (next.ready) { await refreshSession(); onReady(); return; }
      setSpace(next);
      toast.success(tr("Demande envoyée à Yowyob."));
    } catch (err: any) { // eslint-disable-line @typescript-eslint/no-explicit-any
      toast.error(err.response?.data?.detail || tr("La demande n'a pas pu être envoyée."));
    } finally { setBusy(false); }
  };

  if (!space) {
    return <div className="flex justify-center p-16"><Loader2 className="animate-spin text-orange-btn" /></div>;
  }

  // Demande déjà faite : en attente de la validation Yowyob (profil business puis organisation)
  if (space.requestedOrganization || space.organizationId) {
    return (
      <div className="glass p-8 md:p-12 border-none shadow-2xl bg-background space-y-6 text-center">
        <div className="w-16 h-16 rounded-2xl bg-orange-btn/10 text-orange-btn grid place-items-center mx-auto"><Clock size={28} /></div>
        <h2 className="text-3xl font-black italic tracking-tighter">{tr("Organisation en cours de validation")}</h2>
        {space.requestedOrganization && <p className="font-black">{space.requestedOrganization}</p>}
        <p className="opacity-60 font-medium max-w-md mx-auto">{tr(space.message)}</p>
        <button type="button" onClick={recheck} disabled={busy}
          className="inline-flex items-center gap-2 py-3 px-6 rounded-2xl bg-orange-btn text-white text-xs font-black uppercase tracking-widest disabled:opacity-50">
          {busy ? <Loader2 size={14} className="animate-spin" /> : <RefreshCw size={14} />} {tr("Vérifier à nouveau")}
        </button>
      </div>
    );
  }

  const field = (name: keyof typeof form, label: string, opts: { required?: boolean; type?: string; placeholder?: string } = {}) => (
    <div className="space-y-2">
      <label className="label-v">{tr(label)}{opts.required ? ' *' : ''}</label>
      <input className="input-v no-autofill" name={name} type={opts.type || 'text'} required={opts.required}
        placeholder={opts.placeholder ? tr(opts.placeholder) : undefined}
        value={String(form[name])} onChange={e => setForm(f => ({ ...f, [name]: e.target.value }))} />
    </div>
  );

  return (
    <form onSubmit={submit} className="glass p-8 md:p-12 border-none shadow-2xl bg-background space-y-10">
      <div className="space-y-3">
        <div className="flex items-center gap-3">
          <Building2 className="text-orange-btn" />
          <h2 className="text-3xl font-black italic tracking-tighter">{tr("Créez votre organisation")}</h2>
        </div>
        <p className="opacity-60 font-medium">
          {tr("Pour conduire avec RidnGo, vous devez avoir une organisation Yowyob : vos véhicules y sont rattachés. Elle sera validée par Yowyob.")}
        </p>
        {space.message && <p className="text-sm rounded-xl bg-orange-btn/10 text-orange-btn p-3 font-bold">{tr(space.message)}</p>}
      </div>

      <div className="grid md:grid-cols-2 gap-6">
        {field('shortName', "Nom court", { required: true, placeholder: "Ex : Taxi Peggy" })}
        {field('longName', "Nom complet", { required: true, placeholder: "Ex : Taxi Peggy Transport" })}
        {field('ceoName', "Nom du responsable")}
        {field('email', "Email de l'organisation", { type: 'email' })}
        {field('businessRegistrationNumber', "N° registre de commerce (RCCM)")}
        {field('taxNumber', "N° contribuable (NIU)")}
        {field('legalForm', "Forme juridique", { placeholder: "Ex : Entreprise individuelle, SARL" })}
        {field('yearFounded', "Année de création", { type: 'number' })}
        {field('websiteUrl', "Site web", { type: 'url' })}
        <label className="flex items-center gap-3 text-sm font-bold md:mt-8">
          <input type="checkbox" checked={form.individualBusiness}
            onChange={e => setForm(f => ({ ...f, individualBusiness: e.target.checked }))} />
          {tr("Entreprise individuelle (je travaille à mon compte)")}
        </label>
        <div className="space-y-2 md:col-span-2">
          <label className="label-v">{tr("Description")}</label>
          <textarea className="input-v no-autofill min-h-24" value={form.description}
            onChange={e => setForm(f => ({ ...f, description: e.target.value }))} />
        </div>
      </div>

      <div className="space-y-4">
        <p className="label-v">{tr("Pièces justificatives (images ou PDF)")}</p>
        {DOCUMENTS.map(doc => (
          <label key={doc.part} className="flex items-center gap-3 rounded-2xl border border-foreground/10 p-4 cursor-pointer hover:border-orange-btn">
            <FileUp size={18} className="text-orange-btn shrink-0" />
            <span className="flex-1 text-sm font-bold">
              {tr(doc.label)}{doc.required ? ' *' : ''}
              <span className="block text-xs opacity-60 font-medium">{files[doc.part]?.name || tr("Aucun fichier choisi")}</span>
            </span>
            <input type="file" accept="image/*,application/pdf" className="hidden"
              onChange={e => { const file = e.target.files?.[0]; setFiles(f => ({ ...f, [doc.part]: file })); }} />
          </label>
        ))}
      </div>

      <button type="submit" disabled={busy}
        className="w-full flex items-center justify-center gap-2 py-4 rounded-2xl bg-orange-btn text-white font-black uppercase tracking-widest disabled:opacity-50">
        {busy && <Loader2 size={16} className="animate-spin" />} {tr("Envoyer ma demande à Yowyob")}
      </button>
    </form>
  );
}
