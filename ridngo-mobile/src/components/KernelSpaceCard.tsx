import React, { useCallback, useState } from 'react';
import { View, Text, TouchableOpacity, ActivityIndicator, StyleSheet, Alert } from 'react-native';
import { Ionicons } from '@expo/vector-icons';
import { useFocusEffect } from 'expo-router';
import { userService } from '../services/userService';
import { useTheme } from '../context/ThemeContext';
import { Spacing, Radius } from '../types/theme';
import { tr } from '../i18n';

export type KernelSpace = {
  status: 'NOT_STARTED' | 'PENDING_APPROVAL' | 'READY' | 'ERROR';
  ready: boolean;
  message: string;
  organizationId?: string;
  agencyId?: string;
};

const LABEL: Record<KernelSpace['status'], string> = {
  READY: 'Prêt', PENDING_APPROVAL: 'En attente de validation', ERROR: 'À finaliser', NOT_STARTED: 'Pas encore créé',
};

/** Espace Yowyob de l'utilisateur : son organisation freelance et son agence sur le Kernel. */
export function KernelSpaceCard() {
  const { Colors } = useTheme();
  const [space, setSpace] = useState<KernelSpace | null>(null);
  const [retrying, setRetrying] = useState(false);

  const load = useCallback(() => {
    userService.getKernelSpace().then(setSpace).catch(() => {});
  }, []);
  useFocusEffect(load); // au montage et à chaque retour sur le profil

  if (!space) return null;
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
          <Text style={[styles.title, { color: Colors.text }]}>{tr("Organisation freelance")}</Text>
          <View style={[styles.pill, { backgroundColor: toneBg }]}>
            <Text style={[styles.pillText, { color: tone }]}>{tr(LABEL[space.status] ?? LABEL.NOT_STARTED)}</Text>
          </View>
        </View>
        <Text style={[styles.message, { color: Colors.textSecondary }]}>
          {space.ready ? tr("Votre organisation freelance et votre agence sont actives sur Yowyob.") : tr(space.message)}
        </Text>
        {!space.ready && (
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
