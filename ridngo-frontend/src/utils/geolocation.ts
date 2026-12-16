import { mapService } from '@/lib/mapService';

/** Adresse de la position (Yowyob Maps, par le serveur RidnGo) ; les coordonnées si elle est inconnue. */
export const reverseGeocode = (latitude: number, longitude: number): Promise<string> =>
  mapService.reverseGeocode(latitude, longitude);

export interface UserLocation {
  label: string;
  lat: number;
  lon: number;
}
