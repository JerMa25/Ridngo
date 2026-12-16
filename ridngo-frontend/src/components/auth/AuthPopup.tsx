"use client"
import { useEffect, useState } from 'react';
import Link from 'next/link';
import { motion } from 'framer-motion';
import { Car, Check, Loader2, User, X } from 'lucide-react';
import { onSsoResult, SsoRole, startSso } from '@/lib/sso';
import { tr } from '@/lib/i18n';

type Mode = 'login' | 'register';

const ROLES: { role: SsoRole; title: string; text: string; Icon: typeof User }[] = [
  { role: 'RIDE_AND_GO_PASSENGER', title: "Passager", text: "Je commande des courses.", Icon: User },
  { role: 'RIDE_AND_GO_DRIVER', title: "Chauffeur", text: "Je propose mes courses avec mon véhicule.", Icon: Car },
];

/**
 * Fenêtre « Yowyob One ID » : la connexion et l'inscription se font sur le portail Yowyob, ouvert en fenêtre
 * réduite. À l'inscription, on choisit d'abord passager ou chauffeur : ce rôle est posé sur le compte Ride&Go
 * au retour du portail.
 */
export default function AuthPopup({ mode, initialRole }: { mode: Mode; initialRole?: SsoRole }) {
  const [role, setRole] = useState<SsoRole | null>(initialRole ?? null);
  const [busy, setBusy] = useState(false);
  const [waiting, setWaiting] = useState(false);
  const [error, setError] = useState('');

  // fin du parcours dans la fenêtre réduite : la session est déjà ouverte (localStorage partagé)
  useEffect(() => onSsoResult(result => {
    setBusy(false);
    setWaiting(false);
    if (result.ok) window.location.href = result.redirectUrl;
    else setError(result.message);
  }), []);

  const open = async () => {
    if (mode === 'register' && !role) return;
    setBusy(true); setError('');
    const res = await startSso(mode === 'register' ? { prompt: 'create', role: role! } : {});
    setBusy(false);
    if (!res.ok) { setError(res.message); return; }
    if (res.mode === 'popup') setWaiting(true);
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 overflow-y-auto">
      <div className="absolute inset-0 bg-cover bg-center" style={{ backgroundImage: "url('/auth.png')" }} />
      <div className="absolute inset-0 bg-black/50 backdrop-blur-md" />

      <motion.div initial={{ opacity: 0, scale: 0.96, y: 12 }} animate={{ opacity: 1, scale: 1, y: 0 }}
        role="dialog" aria-modal="true" aria-labelledby="auth-title"
        className="relative w-full max-w-sm bg-background text-foreground rounded-3xl shadow-2xl border border-foreground/10 p-7 my-8">
        <Link href="/" aria-label={tr("Fermer")} className="absolute top-4 right-4 text-foreground/40 hover:text-orange-btn"><X size={20} /></Link>

        <div className="text-center mb-6">
          <div className="mx-auto mb-3 w-11 h-11 rounded-2xl bg-orange-btn text-white grid place-items-center font-black text-lg">Y</div>
          <p className="text-[10px] font-black uppercase tracking-widest text-foreground/40">{tr("Yowyob One ID · Ride&Go")}</p>
          <h1 id="auth-title" className="text-2xl font-black mt-1">
            {mode === 'register' ? tr("Créer un compte") : tr("Connexion")}
          </h1>
          <p className="mt-2 text-sm text-foreground/60">
            {mode === 'register'
              ? tr("Choisissez votre profil, puis créez votre compte Yowyob : il sert pour Ride&Go et toutes les applications Yowyob.")
              : tr("Connectez-vous avec votre compte Yowyob, le même pour toutes les applications Yowyob.")}
          </p>
        </div>

        {error && <p role="alert" className="mb-4 text-sm rounded-xl bg-red-500/10 text-red-600 dark:text-red-400 p-3">{error}</p>}

        {mode === 'register' && (
          <div className="space-y-2 mb-5" role="radiogroup" aria-label={tr("Je m'inscris en tant que")}>
            {ROLES.map(({ role: r, title, text, Icon }) => {
              const selected = role === r;
              return (
                <button key={r} type="button" role="radio" aria-checked={selected} disabled={waiting}
                  onClick={() => setRole(r)}
                  className={`w-full flex items-center gap-3 p-4 rounded-2xl border text-left transition ${selected
                    ? 'border-orange-btn bg-orange-btn/10' : 'border-foreground/10 hover:border-orange-btn/50'}`}>
                  <span className={`grid place-items-center w-10 h-10 rounded-xl ${selected ? 'bg-orange-btn text-white' : 'bg-foreground/5 text-foreground/60'}`}>
                    <Icon size={20} /></span>
                  <span className="flex-1">
                    <span className="block font-black">{tr(title)}</span>
                    <span className="block text-xs text-foreground/60">{tr(text)}</span>
                  </span>
                  {selected && <Check size={18} className="text-orange-btn" />}
                </button>
              );
            })}
          </div>
        )}

        {waiting ? (
          <div className="space-y-3 text-center">
            <p role="status" className="flex items-center justify-center gap-2 text-sm font-bold">
              <Loader2 className="animate-spin" size={16} /> {tr("Terminez dans la fenêtre Yowyob One ID…")}
            </p>
            <button type="button" onClick={open} className="w-full border border-foreground/10 py-3 rounded-xl font-black hover:border-orange-btn">
              {tr("Rouvrir la fenêtre")}</button>
            <button type="button" onClick={() => setWaiting(false)} className="w-full text-xs font-bold text-foreground/50 hover:text-orange-btn">
              {tr("Annuler")}</button>
          </div>
        ) : (
          <button type="button" onClick={open} disabled={busy || (mode === 'register' && !role)}
            className="w-full bg-orange-btn text-white py-3 rounded-xl font-black flex items-center justify-center gap-2 disabled:opacity-60">
            {busy ? <Loader2 className="animate-spin" size={18} />
              : mode === 'register' ? tr("S'inscrire avec Yowyob") : tr("Se connecter avec Yowyob")}
          </button>
        )}

        <p className="mt-5 text-center text-sm text-foreground/50">
          {mode === 'login'
            ? <>{tr("Pas encore de compte ? ")}<Link href="/register" className="text-orange-btn font-black hover:underline">{tr("S'inscrire")}</Link></>
            : <>{tr("Déjà inscrit ? ")}<Link href="/login" className="text-orange-btn font-black hover:underline">{tr("Se connecter")}</Link></>}
        </p>
      </motion.div>
    </div>
  );
}
