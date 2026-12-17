"use client"
import { useEffect, useState } from 'react';
import Link from 'next/link';
import { Car, Loader2, User } from 'lucide-react';
import { chooseRole, PENDING_ROLE_KEY } from '@/lib/auth';
import { tr } from '@/lib/i18n';

type Choice = 'RIDE_AND_GO_PASSENGER' | 'RIDE_AND_GO_DRIVER';

/**
 * Premier passage d'un compte Yowyob inconnu de Ride&Go : la personne choisit passager ou chauffeur, le serveur
 * crée son compte avec ce rôle, puis elle arrive sur l'accueil de son profil (inscription chauffeur comprise).
 */
export default function ChooseRolePage() {
  const [busy, setBusy] = useState<Choice | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [expired, setExpired] = useState(false);

  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect
    if (!localStorage.getItem(PENDING_ROLE_KEY)) setExpired(true);
  }, []);

  const pick = async (role: Choice) => {
    setBusy(role);
    setError(null);
    const result = await chooseRole(role);
    if (result.success) { window.location.replace(result.redirectUrl); return; }
    setError(result.message);
    setBusy(null);
  };

  const options: { role: Choice; title: string; hint: string; Icon: typeof User }[] = [
    { role: 'RIDE_AND_GO_PASSENGER', title: tr("Je suis passager"), hint: tr("Je commande des courses."), Icon: User },
    { role: 'RIDE_AND_GO_DRIVER', title: tr("Je suis chauffeur"), hint: tr("Je transporte des passagers."), Icon: Car },
  ];

  return (
    <main className="min-h-screen grid place-items-center p-6 bg-background text-foreground">
      <div className="w-full max-w-md space-y-5 text-center">
        <div className="mx-auto w-11 h-11 rounded-2xl bg-orange-btn text-white grid place-items-center font-black text-lg">Y</div>
        <h1 className="text-2xl font-black">{tr("Bienvenue sur Ride&Go")}</h1>
        {expired ? (
          <>
            <p role="alert" className="text-sm rounded-xl bg-red-500/10 text-red-600 dark:text-red-400 p-3">
              {tr("Cette connexion a expiré. Recommencez.")}</p>
            <Link href="/login" className="inline-block bg-orange-btn text-white py-3 px-5 rounded-xl font-black">
              {tr("Recommencer")}</Link>
          </>
        ) : (
          <>
            <p className="text-sm opacity-80">{tr("Votre compte Yowyob est prêt. Comment voulez-vous utiliser Ride&Go ?")}</p>
            <div className="grid gap-3">
              {options.map(({ role, title, hint, Icon }) => (
                <button key={role} type="button" disabled={busy !== null} onClick={() => pick(role)}
                  className="flex items-center gap-4 text-left rounded-2xl border border-black/10 dark:border-white/10 p-4 hover:border-orange-btn disabled:opacity-60 transition">
                  <span className="w-11 h-11 shrink-0 rounded-xl bg-orange-btn/10 text-orange-btn grid place-items-center">
                    {busy === role ? <Loader2 className="animate-spin" size={20} /> : <Icon size={20} />}
                  </span>
                  <span>
                    <span className="block font-black">{title}</span>
                    <span className="block text-sm opacity-70">{busy === role ? tr("Création de votre compte…") : hint}</span>
                  </span>
                </button>
              ))}
            </div>
            {error && <p role="alert" className="text-sm rounded-xl bg-red-500/10 text-red-600 dark:text-red-400 p-3">{error}</p>}
          </>
        )}
      </div>
    </main>
  );
}
