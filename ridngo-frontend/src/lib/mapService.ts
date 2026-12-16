/* eslint-disable @typescript-eslint/no-explicit-any */
import api from './api-client';

export interface MapPoint {
  lat: number;
  lon: number;
}

export interface PlaceSuggestion {
  label: string;
  address: string;
  lat: number;
  lon: number;
  category?: string;
  source?: string;
}

export interface RouteInstruction {
  text: string;
  distanceMeters: number;
  maneuverType?: string;
}

export interface ComputedRoute {
  distanceMeters: number;
  durationSeconds: number;
  points: [number, number][];
  instructions: RouteInstruction[];
  displayColorHint?: string;
}

const API_BASE = (process.env.NEXT_PUBLIC_API_BASE_URL || 'http://localhost:8080').replace(/\/$/, '');

/**
 * URL des tuiles cartographiques Yowyob Maps (passerelle backend authentifiée).
 */
export function getYowyobTileUrl(tileSetId = 'default'): string {
  return `${API_BASE}/api/v1/maps/tiles/tilesets/${encodeURIComponent(tileSetId)}/{z}/{x}/{y}`;
}

/**
 * Parse une durée ISO-8601 (ex: "PT12M30S") ou numérique en secondes.
 */
export function parseIsoDurationSeconds(raw?: string | number | null): number {
  if (raw == null) return 0;
  if (typeof raw === 'number') return raw;
  const s = String(raw).trim();
  if (!s) return 0;
  const num = Number(s);
  if (!Number.isNaN(num)) return num;
  const match = s.match(/^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/i);
  if (!match) return 0;
  const hours = parseFloat(match[1] || '0');
  const mins = parseFloat(match[2] || '0');
  const secs = parseFloat(match[3] || '0');
  return hours * 3600 + mins * 60 + secs;
}

/**
 * Décode une polyline encodée (précision 1e5).
 */
export function decodePolyline(encoded: string): [number, number][] {
  if (!encoded) return [];
  const points: [number, number][] = [];
  let index = 0;
  let lat = 0;
  let lng = 0;

  while (index < encoded.length) {
    let shift = 0;
    let result = 0;
    let b: number;
    do {
      b = encoded.charCodeAt(index++) - 63;
      result |= (b & 0x1f) << shift;
      shift += 5;
    } while (b >= 0x20 && index < encoded.length);
    const dlat = result & 1 ? ~(result >> 1) : result >> 1;
    lat += dlat;

    shift = 0;
    result = 0;
    do {
      b = encoded.charCodeAt(index++) - 63;
      result |= (b & 0x1f) << shift;
      shift += 5;
    } while (b >= 0x20 && index < encoded.length);
    const dlng = result & 1 ? ~(result >> 1) : result >> 1;
    lng += dlng;

    points.push([lat / 1e5, lng / 1e5]);
  }
  return points;
}

export const mapService = {
  /**
   * Autocomplétion de lieux via Yowyob Maps (/maas-api/v1/places/autocomplete).
   * Repli automatique sur /geocode/forward si aucun résultat.
   */
  autocompletePlaces: async (
    prefix: string,
    lat = 3.848,
    lon = 11.502
  ): Promise<PlaceSuggestion[]> => {
    try {
      const { data } = await api.get('/api/v1/maps/places/autocomplete', {
        params: { prefix, lat, lon },
      });
      const list = Array.isArray(data) ? data : [];
      const mapped: PlaceSuggestion[] = list
        .filter((item: any) => item?.location?.lat != null && item?.location?.lon != null)
        .map((item: any) => ({
          label: item.label || item.address || 'Lieu',
          address: item.address || item.label || '',
          lat: Number(item.location.lat),
          lon: Number(item.location.lon),
          category: item.category,
          source: item.source,
        }));

      if (mapped.length > 0) return mapped;

      // Repli sur forward geocode si autocomplete est vide
      const geoRes = await api.get('/api/v1/maps/geocode/forward', {
        params: { query: prefix, localeHint: 'fr' },
      });
      const geoList = Array.isArray(geoRes.data) ? geoRes.data : [];
      return geoList
        .filter((g: any) => g?.location?.lat != null && g?.location?.lon != null)
        .map((g: any) => ({
          label: g.matchedAddress || prefix,
          address: g.matchedAddress || '',
          lat: Number(g.location.lat),
          lon: Number(g.location.lon),
        }));
    } catch {
      return [];
    }
  },

  /**
   * Géocodage inverse via Yowyob Maps (/maas-api/v1/geocode/reverse).
   */
  reverseGeocode: async (lat: number, lon: number): Promise<string> => {
    try {
      const { data } = await api.get('/api/v1/maps/geocode/reverse', {
        params: { lat, lon },
      });
      return data?.nearestAddress || `${lat.toFixed(4)}, ${lon.toFixed(4)}`;
    } catch {
      return `${lat.toFixed(4)}, ${lon.toFixed(4)}`;
    }
  },

  /**
   * Calcul d'itinéraire via Yowyob Maps (/maas-api/v1/routing/route).
   */
  computeRoute: async (
    waypoints: MapPoint[],
    mode: 'CAR' | 'MOTORCYCLE' | 'BICYCLE' | 'PEDESTRIAN' | 'TRUCK' = 'CAR'
  ): Promise<ComputedRoute | null> => {
    try {
      const { data } = await api.post('/api/v1/maps/routing/route', {
        waypoints,
        mode,
      });
      const r0 = data?.routes?.[0];
      if (!r0) return null;

      let points: [number, number][] = [];
      if (Array.isArray(r0.corridorPoints) && r0.corridorPoints.length > 0) {
        points = r0.corridorPoints
          .filter((p: any) => p?.latitude != null && p?.longitude != null)
          .map((p: any) => [Number(p.latitude), Number(p.longitude)] as [number, number]);
      } else if (r0.encodedGeometry) {
        points = decodePolyline(r0.encodedGeometry);
      }

      return {
        distanceMeters: Number(r0.distanceMeters ?? 0),
        durationSeconds: parseIsoDurationSeconds(r0.duration),
        points,
        instructions: Array.isArray(r0.instructions) ? r0.instructions : [],
        displayColorHint: r0.displayColorHint,
      };
    } catch {
      return null;
    }
  },

  /**
   * Récupère le style cartographique Yowyob Maps (LIGHT / DARK / BRANDED).
   */
  getStyle: async (themeType: 'LIGHT' | 'DARK' | 'BRANDED' = 'LIGHT') => {
    const { data } = await api.get(`/api/v1/maps/tiles/styles/${themeType}`);
    return data;
  },
};
