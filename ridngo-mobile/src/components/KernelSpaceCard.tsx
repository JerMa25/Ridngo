import React, { useCallback, useState } from 'react';
import { View, Text, TouchableOpacity, ActivityIndicator, StyleSheet, Alert } from 'react-native';
import { Ionicons } from '@expo/vector-icons';
import { router, useFocusEffect } from 'expo-router';
import { userService } from '../services/userService';
import { useTheme } from '../context/ThemeContext';
import { Spacing, Radius } from '../types/theme';
import { tr } from '../i18n';

export type KernelSpace = {
  status: 'NOT_STARTED' | 'NEEDS_ORGANIZATION' | 'PENDING_APPROVAL' | 'READY' | 'ERROR';
  ready: boolean;
  message: string;
  organizationId?: string;
  agencyId?: string;
  /** Organisation demandée par le chauffeur, en attente d'envoi ou de validation. */
  requestedOrganization?: string;
};

const LABEL: Record<KernelSpace['status'], string> = {
  READY: 'Prêt', NEEDS_ORGANIZATION: 'Organisation à créer', PENDING_APPROVAL: 'En attente de validation', ERROR: 'À finaliser', NOT_STARTED: 'Pas encore créé',
};

/** Espace Yowyob d'un chauffeur : son organisation et son agence sur le Kernel (rien pour un passager). */
export function KernelSpaceCard() {
  const { Colors } = useTheme();
  const [space, setSpace] = useState<KernelSpace | null>(null);
  const [retrying, setRetrying] = useState(false);

  const load = useCallback(() => {
    userService.getKernelSpace().then(setSpace).catch(() => {});
  }, []);
  useFocusEffect(load); // au montage et à chaque retour sur le profil

  // un passager est un simple utilisateur Yowyob : pas d'espace à afficher
  if (!space || space.status === 'NOT_STARTED') return null;
  const tone = space.ready ? Colors.green : space.status === 'ERROR' ? Colors.red : Colors.orange;
  const toneBg = space.ready ? Colors.greenBg : space.status === 'ERROR' ? Colors.redBg : Colors.orangeBg;

  const retry = async () => {
    setRetrying(true);
    try {
      const next = await userService.retryKernelSpace();
      setSpace(next);
      if (!next.ready) Alert.alert(tr("Espace Yowyob"), tr(next.message));
    } catch (e: any) {
      Alert.alert(tr("Espace Yowyob"), e?.response?.data?.detail || tr("Action impossible pour le moment."));
    } finally {
      setRetrying(false);
    }
  };

  return (
    <View style={styles.section}>
      <Text style={[styles.sectionLabel, { color: Colors.textMuted }]}>{tr("ESPACE YOWYOB")}</Text>
      <View style={[styles.card, { backgroundColor: Colors.card, borderColor: Colors.cardBorder }]}>
        <View style={styles.row}>
          <View style={[styles.icon, { backgroundColor: toneBg }]}>
            <Ionicons name={space.ready ? 'business' : 'time'} size={18} color={tone} />
          </View>
          <Text style={[styles.title, { color: Colors.text }]}>{space.requestedOrganization || tr("Organisation Yowyob")}</Text>
          <View style={[styles.pill, { backgroundColor: toneBg }]}>
            <Text style={[styles.pillText, { color: tone }]}>{tr(LABEL[space.status] ?? LABEL.NOT_STARTED)}</Text>
          </View>
        </View>
        <Text style={[styles.message, { color: Colors.textSecondary }]}>
          {space.ready ? tr("Votre organisation et votre agence sont actives sur Yowyob.") : tr(space.message)}
        </Text>
        {space.status === 'NEEDS_ORGANIZATION' && (
          <TouchableOpacity style={[styles.btn, { backgroundColor: Colors.orange }]}
            onPress={() => router.push('/(driver)/onboarding' as any)} accessibilityRole="button">
            <Text style={styles.btnText}>{tr("Créer mon organisation")}</Text>
          </TouchableOpacity>
        )}
        {!space.ready && space.status !== 'NEEDS_ORGANIZATION' && (
          <TouchableOpacity style={[styles.btn, { backgroundColor: Colors.orange }, retrying && { opacity: 0.6 }]}
            onPress={retry} disabled={retrying} accessibilityRole="button">
            {retrying ? <ActivityIndicator color="#FFFFFF" size="small" />
              : <Text style={styles.btnText}>{tr("Vérifier à nouveau")}</Text>}
          </TouchableOpacity>
        )}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  section: { gap: 8 },
  sectionLabel: { fontWeight: '900', fontSize: 10, letterSpacing: 3, paddingLeft: 4 },
  card: { borderRadius: Radius.xl, borderWidth: 1, padding: Spacing.md, gap: 10 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  icon: { width: 36, height: 36, borderRadius: 10, alignItems: 'center', justifyContent: 'center' },
  title: { flex: 1, fontWeight: '700', fontSize: 14 },
  pill: { paddingHorizontal: 10, paddingVertical: 4, borderRadius: Radius.full },
  pillText: { fontWeight: '900', fontSize: 9, letterSpacing: 0.5, textTransform: 'uppercase' },
  message: { fontSize: 12, fontWeight: '500', lineHeight: 18 },
  btn: { borderRadius: Radius.md, paddingVertical: 12, alignItems: 'center' },
  btnText: { color: '#FFFFFF', fontWeight: '900', fontSize: 12, textTransform: 'uppercase', letterSpacing: 1 },
});
