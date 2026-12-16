"use client"
import { useEffect, useRef, useState } from 'react';
import { rideService } from './rideService';
import { tr } from '@/lib/i18n';
import { mapService, RouteInstruction } from '@/lib/mapService';

export type LatLon = { lat: number; lon: number };

/** Distance en mètres (Haversine). */
export const metersBetween = (a: LatLon, b: LatLon) => {
  const R = 6371000, toRad = (d: number) => (d * Math.PI) / 180;
  const dLat = toRad(b.lat - a.lat), dLon = toRad(b.lon - a.lon);
  const h = Math.sin(dLat / 2) ** 2 + Math.cos(toRad(a.lat)) * Math.cos(toRad(b.lat)) * Math.sin(dLon / 2) ** 2;
  return 2 * R * Math.asin(Math.sqrt(h));
};

export const formatDistance = (m: number) => (m >= 1000 ? `${(m / 1000).toFixed(1)} km` : `${Math.max(0, Math.round(m / 10) * 10)} m`);

/**
 * Guidage du chauffeur vers `target` : position GPS réelle (envoyée au backend toutes les 5 s),
 * itinéraire Yowyob Maps (/maas-api/v1/routing/route), prochaine instruction, distances restante et parcourue.
 */
export function useNavigation(target: LatLon | null, active: boolean) {
  const [position, setPosition] = useState<LatLon | null>(null);
  const [geoError, setGeoError] = useState('');
  const [route, setRoute] = useState<{ from: LatLon; distance: number; duration: number; instructions: RouteInstruction[] } | null>(null);
  const [traveled, setTraveled] = useState(0);
  const last = useRef<LatLon | null>(null);
  const lastRouted = useRef<{ from: LatLon; at: number } | null>(null);

  // Position réelle + distance parcourue (on ignore le bruit GPS < 5 m)
  useEffect(() => {
    if (!active) return;
    if (!navigator.geolocation) return; // signalé par `unsupported` ci-dessous
    const id = navigator.geolocation.watchPosition(
      p => {
        const here = { lat: p.coords.latitude, lon: p.coords.longitude };
        if (last.current) {
          const d = metersBetween(last.current, here);
          if (d >= 5) setTraveled(t => t + d);
        }
        last.current = here;
        setPosition(here);
        setGeoError('');
      },
      e => setGeoError(e.code === 1 ? tr("Autorisez la localisation pour être guidé et terminer la course.") : tr("Position GPS indisponible.")),
      { enableHighAccuracy: true, maximumAge: 3000, timeout: 15000 },
    );
    return () => navigator.geolocation.clearWatch(id);
  }, [active]);

  // Envoi de la position au backend (suivi passager + contrôle d'arrivée)
  useEffect(() => {
    if (!active) return;
    const id = setInterval(() => { if (last.current) rideService.updateLocation(last.current.lat, last.current.lon); }, 5000);
    return () => clearInterval(id);
  }, [active]);

  // Itinéraire recalculé via Yowyob Maps si on a bougé de 40 m ou toutes les 30 s
  useEffect(() => {
    if (!active || !position || !target) return;
    const prev = lastRouted.current;
    if (prev && metersBetween(prev.from, position) < 40 && Date.now() - prev.at < 30000) return;
    lastRouted.current = { from: position, at: Date.now() };

    const from = position;
    mapService.computeRoute([from, target], 'CAR').then(res => {
      if (res) {
        setRoute({
          from,
          distance: res.distanceMeters,
          duration: res.durationSeconds,
          instructions: res.instructions || [],
        });
      }
    });
  }, [active, position, target]);

  const straight = position && target ? metersBetween(position, target) : null;
  // Chaque instruction = une manœuvre puis la distance à parcourir jusqu'à la suivante : la prochaine manœuvre
  // est la 2ᵉ, à la distance de la 1ʳᵉ moins ce qui a été roulé depuis le calcul de l'itinéraire.
  const steps = route?.instructions ?? [];
  const upcoming = steps.length > 1 ? steps[1] : undefined;
  const sinceRouted = position && route ? metersBetween(route.from, position) : 0;
  const toUpcoming = upcoming ? Math.max(0, (steps[0].distanceMeters ?? 0) - sinceRouted) : 0;
  const instruction = straight !== null && straight < 50 ? tr("Vous êtes arrivé")
    : upcoming?.text ? tr('Dans {distance}, {instruction}', { distance: formatDistance(toUpcoming), instruction: upcoming.text })
    : steps[0]?.text || tr("Suivez l’itinéraire");

  const unsupported = active && typeof navigator !== 'undefined' && !navigator.geolocation;
  return {
    position, instruction,
    geoError: unsupported ? tr("La géolocalisation n'est pas disponible sur cet appareil.") : geoError,
    remaining: route?.distance ?? straight,
    etaMinutes: route && route.duration > 0 ? Math.max(1, Math.round(route.duration / 60)) : null,
    toTarget: straight, traveled,
  };
}
