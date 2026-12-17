import React, { useMemo, useState } from 'react';
import { View, Text, TouchableOpacity, StyleSheet, ActivityIndicator, Alert } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { Ionicons } from '@expo/vector-icons';
import { useAuth } from '../../src/context/AuthContext';
import { useTheme } from '../../src/context/ThemeContext';
import { SsoRole } from '../../src/services/sso';
import { DarkColors, Spacing, Radius } from '../../src/types/theme';
import { tr } from '../../src/i18n';

const ROLES: { role: SsoRole; title: string; text: string; icon: keyof typeof Ionicons.glyphMap }[] = [
  { role: 'RIDE_AND_GO_PASSENGER', title: "Je suis passager", text: "Je commande des courses.", icon: 'person' },
  { role: 'RIDE_AND_GO_DRIVER', title: "Je suis chauffeur", text: "Je transporte des passagers.", icon: 'car-sport' },
];

/**
 * Premier passage d'un compte Yowyob inconnu de Ride&Go : la personne choisit passager ou chauffeur, le serveur
 * crée son compte avec ce rôle ; la garde de navigation la mène ensuite à l'accueil de son profil.
 */
export default function ChooseRoleScreen() {
  const { Colors } = useTheme();
  const styles = useMemo(() => makeStyles(Colors), [Colors]);
  const { chooseRole } = useAuth();
  const [busy, setBusy] = useState<SsoRole | null>(null);

  const pick = async (role: SsoRole) => {
    setBusy(role);
    const result = await chooseRole(role);
    setBusy(null);
    if (!result.success && !result.cancelled) {
      Alert.alert(tr("Connexion impossible"), result.message || tr("Cette connexion a expiré. Recommencez."));
      router.replace('/login');
    }
  };

  return (
    <SafeAreaView style={styles.safe}>
      <View style={styles.body}>
        <View style={styles.logoBox}><Text style={styles.logoText}>Y</Text></View>
        <Text style={styles.title}>{tr("Bienvenue sur Ride&Go")}</Text>
        <Text style={styles.subtitle}>{tr("Votre compte Yowyob est prêt. Comment voulez-vous utiliser Ride&Go ?")}</Text>
        {ROLES.map(r => (
          <TouchableOpacity key={r.role} style={styles.card} disabled={busy !== null} onPress={() => pick(r.role)}
            accessibilityRole="button">
            <View style={styles.icon}>
              {busy === r.role
                ? <ActivityIndicator color="#FFFFFF" />
                : <Ionicons name={r.icon} size={22} color="#FFFFFF" />}
            </View>
            <View style={{ flex: 1 }}>
              <Text style={styles.cardTitle}>{tr(r.title)}</Text>
              <Text style={styles.cardText}>{busy === r.role ? tr("Création de votre compte…") : tr(r.text)}</Text>
            </View>
          </TouchableOpacity>
        ))}
      </View>
    </SafeAreaView>
  );
}

const makeStyles = (Colors: typeof DarkColors) => StyleSheet.create({
  safe: { flex: 1, backgroundColor: Colors.dark },
  body: { flex: 1, justifyContent: 'center', paddingHorizontal: Spacing.lg, gap: Spacing.md },
  logoBox: { width: 44, height: 44, backgroundColor: Colors.orange, borderRadius: 12, alignItems: 'center', justifyContent: 'center' },
  logoText: { color: Colors.white, fontWeight: '900', fontSize: 22 },
  title: { color: Colors.white, fontWeight: '900', fontSize: 30, letterSpacing: -0.5 },
  subtitle: { color: Colors.textSecondary, fontSize: 15, lineHeight: 21, marginBottom: Spacing.md },
  card: {
    flexDirection: 'row', alignItems: 'center', gap: 14, padding: Spacing.md,
    borderRadius: Radius.lg, borderWidth: 1, borderColor: Colors.inputBorder, backgroundColor: Colors.input,
  },
  icon: { width: 44, height: 44, borderRadius: 12, alignItems: 'center', justifyContent: 'center', backgroundColor: Colors.orange },
  cardTitle: { color: Colors.white, fontWeight: '900', fontSize: 16 },
  cardText: { color: Colors.textSecondary, fontSize: 13, marginTop: 2 },
});
