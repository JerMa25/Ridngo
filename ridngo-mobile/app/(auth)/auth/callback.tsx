import { useEffect, useRef } from 'react';
import { View, ActivityIndicator, Alert } from 'react-native';
import * as Linking from 'expo-linking';
import { router } from 'expo-router';
import { useTheme } from '../../../src/context/ThemeContext';
import { useAuth } from '../../../src/context/AuthContext';
import { completeFromUrl, isSsoInFlight } from '../../../src/services/sso';
import { tr } from '../../../src/i18n';

/**
 * ridngo://auth/callback : retour de Yowyob One ID par la page relais. D'ordinaire la fenêtre de connexion le
 * reçoit elle-même (rien à faire ici) ; si l'application a été relancée entre-temps, la connexion se termine ici.
 */
export default function SsoCallbackScreen() {
  const { Colors } = useTheme();
  const { openSession } = useAuth();
  const url = Linking.useURL();
  const handled = useRef(false);

  useEffect(() => {
    if (handled.current || !url) return;
    handled.current = true;
    // l'écran de connexion termine le parcours : on lui rend la main (succès = la garde mène à l'accueil)
    if (isSsoInFlight()) { if (router.canGoBack()) router.back(); return; }
    completeFromUrl(url).then(openSession).then(result => {
      if (result.needsRole) return; // l'écran du choix de profil a pris la main
      if (!result.success && !result.cancelled) {
        Alert.alert(tr("Connexion impossible"), result.message || tr("La connexion Yowyob n'a pas abouti. Recommencez."));
      }
      router.replace('/');
    });
  }, [url, openSession]);

  return (
    <View style={{ flex: 1, backgroundColor: Colors.dark, justifyContent: 'center', alignItems: 'center' }}>
      <ActivityIndicator color={Colors.orange} size="large" />
    </View>
  );
}
