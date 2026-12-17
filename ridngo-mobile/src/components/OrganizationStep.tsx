import React, { useEffect, useMemo, useState } from 'react';
import { View, Text, TextInput, TouchableOpacity, ScrollView, Switch, ActivityIndicator, Alert, StyleSheet } from 'react-native';
import { Ionicons } from '@expo/vector-icons';
import * as ImagePicker from 'expo-image-picker';
import api from '../services/api';
import { userService } from '../services/userService';
import { useTheme } from '../context/ThemeContext';
import { DarkColors, Spacing, Radius } from '../types/theme';
import type { KernelSpace } from './KernelSpaceCard';
import { tr } from '../i18n';

// Pièces d'une organisation (catégories du Kernel) ; la pièce d'identité du responsable est obligatoire
const DOCUMENTS = [
  { part: 'identityDocument', label: "Pièce d'identité du responsable (CNI ou passeport)", required: true },
  { part: 'businessRegistration', label: 'Registre de commerce (RCCM)', required: false },
  { part: 'taxCard', label: 'Carte de contribuable (NIU)', required: false },
  { part: 'statutes', label: 'Statuts', required: false },
  { part: 'otherDocument', label: 'Autre pièce', required: false },
] as const;

type Part = typeof DOCUMENTS[number]['part'];
type Picked = { uri: string; name: string; type: string };

const FIELDS: { key: string; label: string; required?: boolean; keyboard?: 'email-address' | 'numeric' | 'url'; placeholder?: string }[] = [
  { key: 'shortName', label: 'Nom court', required: true, placeholder: 'Ex : Taxi Peggy' },
  { key: 'longName', label: 'Nom complet', required: true, placeholder: 'Ex : Taxi Peggy Transport' },
  { key: 'ceoName', label: 'Nom du responsable' },
  { key: 'email', label: "Email de l'organisation", keyboard: 'email-address' },
  { key: 'businessRegistrationNumber', label: 'N° registre de commerce (RCCM)' },
  { key: 'taxNumber', label: 'N° contribuable (NIU)' },
  { key: 'legalForm', label: 'Forme juridique', placeholder: 'Ex : Entreprise individuelle, SARL' },
  { key: 'yearFounded', label: 'Année de création', keyboard: 'numeric' },
  { key: 'websiteUrl', label: 'Site web', keyboard: 'url' },
  { key: 'description', label: 'Description' },
];

/**
 * Un chauffeur est un business actor propriétaire d'une organisation Yowyob (ses véhicules y sont rangés) : il la
 * crée ici avec les informations et les pièces que le Kernel attend, puis Yowyob la valide. Même parcours que le web.
 */
export function OrganizationStep({ onReady }: { onReady: () => void }) {
  const { Colors } = useTheme();
  const styles = useMemo(() => makeStyles(Colors), [Colors]);
  const [space, setSpace] = useState<KernelSpace | null>(null);
  const [busy, setBusy] = useState(false);
  const [files, setFiles] = useState<Partial<Record<Part, Picked>>>({});
  const [form, setForm] = useState<Record<string, string>>({});
  const [individual, setIndividual] = useState(true);

  useEffect(() => {
    userService.getKernelSpace()
      .then((s: KernelSpace) => { if (s.ready) onReady(); else setSpace(s); })
      .catch(() => setSpace({ status: 'NOT_STARTED', ready: false, message: '' }));
  }, [onReady]);

  const pick = async (part: Part) => {
    const result = await ImagePicker.launchImageLibraryAsync({ mediaTypes: ['images'], quality: 0.8 });
    if (result.canceled) return;
    const asset = result.assets[0];
    const type = asset.mimeType || 'image/jpeg';
    setFiles(f => ({ ...f, [part]: { uri: asset.uri, name: asset.fileName || `${part}.${type.split('/')[1] || 'jpg'}`, type } }));
  };

  const recheck = async () => {
    setBusy(true);
    try {
      const next: KernelSpace = await userService.retryKernelSpace();
      if (next.ready) { onReady(); return; }
      setSpace(next);
      Alert.alert(tr("Espace Yowyob"), tr(next.message));
    } catch (e: any) {
      Alert.alert(tr("Espace Yowyob"), e?.response?.data?.detail || tr("Action impossible pour le moment."));
    } finally { setBusy(false); }
  };

  const submit = async () => {
    if (!form.shortName?.trim() || !form.longName?.trim()) {
      Alert.alert(tr("Requis"), tr("Nom court et nom complet de l'organisation obligatoires."));
      return;
    }
    if (!files.identityDocument) { Alert.alert(tr("Requis"), tr("Ajoutez la pièce d'identité du responsable.")); return; }
    setBusy(true);
    try {
      const payload = { ...form, yearFounded: form.yearFounded ? Number(form.yearFounded) : null, individualBusiness: individual };
      const data = new FormData();
      data.append('data', { string: JSON.stringify(payload), type: 'application/json' } as any);
      Object.entries(files).forEach(([part, file]) => { if (file) data.append(part, file as any); });
      // axios (XHR natif) et non fetch : le fetch d'Expo SDK 58 refuse les parts { uri } / { string }
      const next: KernelSpace = (await api.post('/api/v1/users/me/kernel-organization', data,
        { headers: { 'Content-Type': 'multipart/form-data' } })).data;
      if (next.ready) { onReady(); return; }
      setSpace(next);
      Alert.alert('✅', tr("Demande envoyée à Yowyob."));
    } catch (e: any) {
      Alert.alert(tr("Erreur"), e?.response?.data?.detail || tr("La demande n'a pas pu être envoyée."));
    } finally { setBusy(false); }
  };

  if (!space) return <View style={styles.center}><ActivityIndicator color={Colors.orange} /></View>;

  // Demande déjà faite : en attente de la validation Yowyob (profil business puis organisation)
  if (space.requestedOrganization || space.organizationId) {
    return (
      <View style={styles.waiting}>
        <View style={styles.bigIcon}><Ionicons name="time" size={28} color={Colors.orange} /></View>
        <Text style={styles.title}>{tr("Organisation en cours de validation")}</Text>
        {!!space.requestedOrganization && <Text style={styles.orgName}>{space.requestedOrganization}</Text>}
        <Text style={styles.subtitle}>{tr(space.message)}</Text>
        <TouchableOpacity style={[styles.submit, busy && { opacity: 0.6 }]} onPress={recheck} disabled={busy}>
          {busy ? <ActivityIndicator color="#FFFFFF" /> : <Text style={styles.submitText}>{tr("Vérifier à nouveau")}</Text>}
        </TouchableOpacity>
      </View>
    );
  }

  return (
    <ScrollView contentContainerStyle={styles.scroll} keyboardShouldPersistTaps="handled">
      <Ionicons name="business" size={28} color={Colors.orange} />
      <Text style={styles.title}>{tr("Créez votre organisation")}</Text>
      <Text style={styles.subtitle}>
        {tr("Pour conduire avec RidnGo, vous devez avoir une organisation Yowyob : vos véhicules y sont rattachés. Elle sera validée par Yowyob.")}
      </Text>
      {!!space.message && <Text style={styles.notice}>{tr(space.message)}</Text>}

      {FIELDS.map(f => (
        <View key={f.key} style={styles.inputGroup}>
          <Text style={styles.label}>{tr(f.label)}{f.required ? ' *' : ''}</Text>
          <TextInput style={[styles.input, f.key === 'description' && { minHeight: 80, textAlignVertical: 'top' }]}
            multiline={f.key === 'description'} value={form[f.key] || ''} keyboardType={f.keyboard || 'default'}
            autoCapitalize={f.keyboard ? 'none' : 'sentences'}
            placeholder={f.placeholder ? tr(f.placeholder) : undefined} placeholderTextColor={Colors.textMuted}
            onChangeText={v => setForm(prev => ({ ...prev, [f.key]: v }))} />
        </View>
      ))}

      <View style={styles.switchRow}>
        <Text style={[styles.label, { flex: 1 }]}>{tr("Entreprise individuelle (je travaille à mon compte)")}</Text>
        <Switch value={individual} onValueChange={setIndividual} trackColor={{ true: Colors.orange }} />
      </View>

      <Text style={styles.label}>{tr("Pièces justificatives (photos)")}</Text>
      {DOCUMENTS.map(doc => (
        <TouchableOpacity key={doc.part} style={styles.docRow} onPress={() => pick(doc.part)}>
          <Ionicons name={files[doc.part] ? 'checkmark-circle' : 'cloud-upload-outline'} size={20}
            color={files[doc.part] ? Colors.green : Colors.orange} />
          <View style={{ flex: 1 }}>
            <Text style={styles.docLabel}>{tr(doc.label)}{doc.required ? ' *' : ''}</Text>
            <Text style={styles.docFile}>{files[doc.part]?.name || tr("Aucun fichier choisi")}</Text>
          </View>
        </TouchableOpacity>
      ))}

      <TouchableOpacity style={[styles.submit, busy && { opacity: 0.6 }]} onPress={submit} disabled={busy}>
        {busy ? <ActivityIndicator color="#FFFFFF" /> : <Text style={styles.submitText}>{tr("Envoyer ma demande à Yowyob")}</Text>}
      </TouchableOpacity>
    </ScrollView>
  );
}

const makeStyles = (Colors: typeof DarkColors) => StyleSheet.create({
  center: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: Spacing.xl },
  scroll: { padding: Spacing.lg, gap: Spacing.md, paddingBottom: Spacing.xl * 2 },
  waiting: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: Spacing.lg, gap: Spacing.md },
  bigIcon: { width: 64, height: 64, borderRadius: 18, backgroundColor: Colors.orangeBg, alignItems: 'center', justifyContent: 'center' },
  title: { color: Colors.text, fontWeight: '900', fontSize: 26, letterSpacing: -0.5 },
  orgName: { color: Colors.text, fontWeight: '900', fontSize: 16 },
  subtitle: { color: Colors.textSecondary, fontSize: 14, lineHeight: 20 },
  notice: { color: Colors.orange, backgroundColor: Colors.orangeBg, borderRadius: Radius.md, padding: Spacing.sm, fontWeight: '700', fontSize: 13 },
  inputGroup: { gap: 6 },
  label: { color: Colors.textSecondary, fontWeight: '800', fontSize: 12 },
  input: { borderWidth: 1, borderColor: Colors.inputBorder, backgroundColor: Colors.input, borderRadius: Radius.md, padding: 12, color: Colors.text, fontSize: 15 },
  switchRow: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  docRow: { flexDirection: 'row', alignItems: 'center', gap: 12, borderWidth: 1, borderColor: Colors.cardBorder, backgroundColor: Colors.card, borderRadius: Radius.lg, padding: Spacing.md },
  docLabel: { color: Colors.text, fontWeight: '800', fontSize: 13 },
  docFile: { color: Colors.textMuted, fontSize: 12, marginTop: 2 },
  submit: { backgroundColor: Colors.orange, borderRadius: Radius.lg, paddingVertical: 16, alignItems: 'center', alignSelf: 'stretch' },
  submitText: { color: '#FFFFFF', fontWeight: '900', fontSize: 14, textTransform: 'uppercase', letterSpacing: 1 },
});
