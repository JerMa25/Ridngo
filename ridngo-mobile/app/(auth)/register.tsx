import { useLocalSearchParams } from 'expo-router';
import { YowyobAuthScreen } from '../../src/components/YowyobAuthScreen';

// ?role=driver (« Devenir chauffeur ») ou ?role=passenger présélectionne le profil
export default function RegisterScreen() {
  const { role } = useLocalSearchParams<{ role?: string }>();
  return <YowyobAuthScreen mode="register"
    initialRole={role === 'driver' ? 'RIDE_AND_GO_DRIVER' : role === 'passenger' ? 'RIDE_AND_GO_PASSENGER' : undefined} />;
}
