import React, { useMemo, useState } from 'react';
import { View, Text, TouchableOpacity, StyleSheet, ScrollView, ActivityIndicator, Alert } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { router } from 'expo-router';
import { Ionicons } from '@expo/vector-icons';
import { useAuth } from '../context/AuthContext';
import { useTheme } from '../context/ThemeContext';
import { SsoRole } from '../services/sso';
import { DarkColors, Spacing, Radius } from '../types/theme';
import { tr } from '../i18n';

const ROLES: { role: SsoRole; title: string; text: string; icon: keyof typeof Ionicons.glyphMap }[] = [
  { role: 'RIDE_AND_GO_PASSENGER', title: "Passager", text: "Je commande des courses.", icon: 'person' },
  { role: 'RIDE_AND_GO_DRIVER', title: "Chauffeur", text: "Je propose mes courses avec mon véhicule.", icon: 'car-sport' },
];

/**
 * Connexion et inscription par Yowyob One ID : plus de formulaire dans l'application. À l'inscription, on
 * choisit d'abord passager ou chauffeur ; ce rôle est posé sur le compte Ride&Go au retour du portail.
 */
export function YowyobAuthScreen({ mode, initialRole }: { mode: 'login' | 'register'; initialRole?: SsoRole }) {
  const { Colors } = useTheme();
  const styles = useMemo(() => makeStyles(Colors), [Colors]);
  const { signIn } = useAuth();
  const [role, setRole] = useState<SsoRole | undefined>(initialRole);
  const [loading, setLoading] = useState(false);
  const register = mode === 'register';

  const open = async () => {
    if (register && !role) return;
    setLoading(true);
    const result = await signIn(register ? { create: true, role } : {});
    setLoading(false);
    if (result.success) router.replace('/');
    else if (!result.cancelled) Alert.alert(tr("Connexion impossible"), result.message || tr("La connexion Yowyob n'a pas abouti. Recommencez."));
  };

  return (
    <SafeAreaView style={styles.safe} edges={['top', 'bottom', 'left', 'right']}>
      <ScrollView contentContainerStyle={styles.scroll}>
        <TouchableOpacity style={styles.back} onPress={() => router.back()} accessibilityLabel={tr("Retour")}>
          <Ionicons name="arrow-back" size={24} color={Colors.white} />
        </TouchableOpacity>

        <View style={styles.logoRow}>
          <View style={styles.logoBox}><Text style={styles.logoLetter}>R</Text></View>
          <Text style={styles.logoText}>{tr("RidnGo")}</Text>
        </View>

        <Text style={styles.title}>{register ? tr("Créer un compte") : tr("Bon retour 👋")}</Text>
        <Text style={styles.subtitle}>
          {register
            ? tr("Choisissez votre profil, puis créez votre compte Yowyob : il sert pour Ride&Go et toutes les applications Yowyob.")
            : tr("Connectez-vous avec votre compte Yowyob, le même pour toutes les applications Yowyob.")}
        </Text>

        {register && (
          <View style={styles.roles} accessibilityRole="radiogroup">
            {ROLES.map(r => {
              const selected = role === r.role;
              return (
                <TouchableOpacity key={r.role} onPress={() => setRole(r.role)} activeOpacity={0.85} disabled={loading}
                  accessibilityRole="radio" accessibilityState={{ checked: selected }}
                  style={[styles.roleCard, selected && styles.roleCardSelected]}>
                  <View style={[styles.roleIcon, selected && styles.roleIconSelected]}>
                    <Ionicons name={r.icon} size={22} color={selected ? '#FFFFFF' : Colors.textSecondary} />
                  </View>
                  <View style={{ flex: 1 }}>
                    <Text style={styles.roleTitle}>{tr(r.title)}</Text>
                    <Text style={styles.roleText}>{tr(r.text)}</Text>
                  </View>
                  {selected && <Ionicons name="checkmark-circle" size={22} color={Colors.orange} />}
                </TouchableOpacity>
              );
            })}
          </View>
        )}

        <TouchableOpacity
          style={[styles.btnPrimary, (loading || (register && !role)) && { opacity: 0.6 }]}
          onPress={open}
          disabled={loading || (register && !role)}
          activeOpacity={0.85}
        >
          {loading ? <ActivityIndicator color="#FFFFFF" /> : (
            <>
              <Text style={styles.btnText}>{register ? tr("S'inscrire avec Yowyob") : tr("Se connecter avec Yowyob")}</Text>
              <Ionicons name="arrow-forward" size={20} color="#FFFFFF" />
            </>
          )}
        </TouchableOpacity>
        <Text style={styles.hint}>{tr("Yowyob One ID s'ouvre dans une fenêtre sécurisée.")}</Text>

        <View style={styles.footer}>
          <Text style={styles.footerText}>{register ? tr("Déjà inscrit ? ") : tr("Pas encore de compte ? ")}</Text>
          <TouchableOpacity onPress={() => router.replace(register ? '/(auth)/login' : '/(auth)/register')}>
            <Text style={styles.footerLink}>{register ? tr("Se connecter") : tr("S'inscrire")}</Text>
          </TouchableOpacity>
        </View>
      </ScrollView>
    </SafeAreaView>
  );
}

const makeStyles = (Colors: typeof DarkColors) => StyleSheet.create({
  safe: { flex: 1, backgroundColor: Colors.dark },
  scroll: { flexGrow: 1, paddingHorizontal: Spacing.lg, paddingTop: Spacing.md, paddingBottom: Spacing.xl },
  back: { marginBottom: Spacing.lg },
  logoRow: { flexDirection: 'row', alignItems: 'center', gap: 10, marginBottom: Spacing.xl },
  logoBox: { width: 36, height: 36, backgroundColor: Colors.orange, borderRadius: 10, alignItems: 'center', justifyContent: 'center' },
  logoLetter: { color: '#FFFFFF', fontWeight: '900', fontSize: 18, fontStyle: 'italic' },
  logoText: { color: Colors.white, fontWeight: '900', fontSize: 20 },
  title: { color: Colors.white, fontWeight: '900', fontSize: 32, letterSpacing: -0.5, marginBottom: 6 },
  subtitle: { color: Colors.textSecondary, fontSize: 15, lineHeight: 21, marginBottom: Spacing.xl },
  roles: { gap: Spacing.sm, marginBottom: Spacing.lg },
  roleCard: {
    flexDirection: 'row', alignItems: 'center', gap: Spacing.md, padding: Spacing.md,
    borderRadius: Radius.lg, borderWidth: 1, borderColor: Colors.inputBorder, backgroundColor: Colors.input,
  },
  roleCardSelected: { borderColor: Colors.orange, backgroundColor: Colors.orangeBg },
  roleIcon: { width: 44, height: 44, borderRadius: 12, alignItems: 'center', justifyContent: 'center', backgroundColor: Colors.input },
  roleIconSelected: { backgroundColor: Colors.orange },
  roleTitle: { color: Colors.white, fontWeight: '900', fontSize: 16 },
  roleText: { color: Colors.textSecondary, fontSize: 13, marginTop: 2 },
  btnPrimary: {
    backgroundColor: Colors.orange, borderRadius: Radius.lg, paddingVertical: 18,
    flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: 8, marginTop: Spacing.sm,
    shadowColor: Colors.orange, shadowOffset: { width: 0, height: 8 }, shadowOpacity: 0.4, shadowRadius: 16, elevation: 8,
  },
  btnText: { color: '#FFFFFF', fontWeight: '900', fontSize: 15, textTransform: 'uppercase', letterSpacing: 1 },
  hint: { color: Colors.textMuted, fontSize: 12, textAlign: 'center', marginTop: Spacing.md },
  footer: { flexDirection: 'row', justifyContent: 'center', marginTop: Spacing.xl },
  footerText: { color: Colors.textSecondary, fontSize: 14 },
  footerLink: { color: Colors.orange, fontWeight: '900', fontSize: 14 },
});
