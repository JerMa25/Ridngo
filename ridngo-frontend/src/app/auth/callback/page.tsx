"use client"
import { useEffect, useRef, useState } from 'react';
import Link from 'next/link';
import { Loader2 } from 'lucide-react';
import { completeSso } from '@/lib/auth';
import { publishSsoResult, takePending } from '@/lib/sso';
import { tr } from '@/lib/i18n';

type View = { kind: 'working' } | { kind: 'error'; message: string; popup: boolean } | { kind: 'done'; redirectUrl: string };

/**
 * Adresse de retour de Yowyob One ID (déclarée au Kernel) : vérifie que ce navigateur a bien lancé la connexion,
 * fait échanger le code par le serveur Ride&Go, puis rend la session à la page d'origine (fenêtre réduite) ou
 * continue vers l'accueil du profil (onglet redirigé).
 */
export default function SsoCallback() {
  const [view, setView] = useState<View>({ kind: 'working' });
  const started = useRef(false); // le code ne sert qu'une fois, même si l'effet est rejoué

  useEffect(() => {
    if (started.current) return;
    started.current = true;

    const params = new URLSearchParams(window.location.search);
    // le code ne reste ni dans l'historique ni dans un signet
    window.history.replaceState(null, '', '/auth/callback');
    const code = params.get('code');
    const state = params.get('state');
    const pending = takePending(state);
    const inPopup = pending?.mode === 'popup';

    const fail = (message: string) => {
      if (inPopup) publishSsoResult({ type: 'ridngo:sso', ok: false, message });
      setView({ kind: 'error', message, popup: inPopup });
    };

    if (!pending) {
      fail(tr("Cette connexion a expiré ou a été ouverte dans un autre navigateur. Recommencez."));
      return;
    }
    if (params.get('error') || !code || !state) {
      fail(params.get('error') === 'access_denied'
        ? tr("Connexion annulée.")
        : tr("La connexion Yowyob n'a pas abouti. Recommencez."));
      return;
    }

    completeSso(code, state).then(result => {
      if (!result.success) { fail(result.message); return; }
      if (!inPopup) { window.location.replace(result.redirectUrl); return; }
      publishSsoResult({ type: 'ridngo:sso', ok: true, redirectUrl: result.redirectUrl });
      setView({ kind: 'done', redirectUrl: result.redirectUrl });
      window.close(); // si le navigateur refuse, la page propose de continuer ici
    });
  }, []);

  return (
    <main className="min-h-screen grid place-items-center p-6 bg-background text-foreground">
      <div className="w-full max-w-sm text-center space-y-4">
        <div className="mx-auto w-11 h-11 rounded-2xl bg-orange-btn text-white grid place-items-center font-black text-lg">Y</div>
        {view.kind === 'working' && (
          <p role="status" className="flex items-center justify-center gap-2 font-bold">
            <Loader2 className="animate-spin" size={18} /> {tr("Finalisation de votre connexion…")}
          </p>
        )}
        {view.kind === 'done' && (
          <>
            <p role="status" className="font-bold">{tr("Vous êtes connecté. Vous pouvez fermer cette fenêtre.")}</p>
            <a href={view.redirectUrl} className="inline-block bg-orange-btn text-white py-3 px-5 rounded-xl font-black">
              {tr("Continuer vers Ride&Go")}</a>
          </>
        )}
        {view.kind === 'error' && (
          <>
            <p role="alert" className="text-sm rounded-xl bg-red-500/10 text-red-600 dark:text-red-400 p-3">{view.message}</p>
            {view.popup
              ? <button type="button" onClick={() => window.close()} className="inline-block bg-orange-btn text-white py-3 px-5 rounded-xl font-black">
                  {tr("Fermer cette fenêtre")}</button>
              : <Link href="/login" className="inline-block bg-orange-btn text-white py-3 px-5 rounded-xl font-black">
                  {tr("Recommencer")}</Link>}
          </>
        )}
      </div>
    </main>
  );
}
