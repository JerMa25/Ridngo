/* eslint-disable @typescript-eslint/no-explicit-any */
"use client"
import React, { useEffect, useRef, useState } from 'react';
import L from 'leaflet';
import 'leaflet/dist/leaflet.css';
import 'maplibre-gl/dist/maplibre-gl.css';
import { getYowyobMapStyle, mapService, withUserToken } from '@/lib/mapService';
import { tr } from '@/lib/i18n';

interface MapProps {
  pickup?: { lat: number | string; lon: number | string; name?: string };
  destination?: { lat: number | string; lon: number | string; name?: string };
  partnerPos?: { lat: number | string; lon: number | string };
  heatmapPoints?: any[];
  /** Clic sur la carte (choix d'un lieu quand la recherche ne trouve rien). */
  onMapClick?: (lat: number, lon: number) => void;
}

const createPinIcon = (color: string, label: string) =>
  L.divIcon({
    className: 'yowyob-custom-pin',
    html: `<div style="display:flex;align-items:center;justify-content:center;width:28px;height:28px;border-radius:9999px;background:${color};color:#fff;font-weight:900;font-size:11px;border:3px solid #fff;box-shadow:0 4px 12px rgba(0,0,0,0.35);">${label}</div>`,
    iconSize: [28, 28],
    iconAnchor: [14, 14],
  });

export default function MapView({ pickup, destination, partnerPos, heatmapPoints, onMapClick }: MapProps) {
  const mapRef = useRef<L.Map | null>(null);
  const containerRef = useRef<HTMLDivElement>(null);
  const layersRef = useRef<{
    pickup?: L.Marker;
    destination?: L.Marker;
    partner?: L.Marker;
    route?: L.Polyline;
    heatmap?: L.LayerGroup;
  }>({});
  const [isMapReady, setIsMapReady] = useState(false);
  const [tilesUnavailable, setTilesUnavailable] = useState(false);
  const onMapClickRef = useRef(onMapClick);
  useEffect(() => { onMapClickRef.current = onMapClick; }, [onMapClick]);

  // 1. Initialisation de la carte avec les tuiles Yowyob Maps
  useEffect(() => {
    if (!containerRef.current || mapRef.current) return;

    const map = L.map(containerRef.current, {
      center: [3.848, 11.502],
      zoom: 13,
      zoomControl: false,
      attributionControl: true,
    });

    // Fond Yowyob Maps : tuiles vectorielles « basemap » affichées par MapLibre sous les calques Leaflet,
    // par la passerelle RidnGo (les identifiants de la plateforme restent côté serveur).
    let disposed = false;
    let baseLayer: L.Layer | null = null;
    (async () => {
      try {
        await import('maplibre-gl');
        await import('@maplibre/maplibre-gl-leaflet');
        const style = await getYowyobMapStyle('LIGHT');
        if (disposed) return;
        let loadedTiles = 0;
        baseLayer = (L as any).maplibreGL({
          style,
          transformRequest: (url: string) => withUserToken(url),
          attributionControl: false,
        }).addTo(map);
        const gl = (baseLayer as any).getMaplibreMap?.();
        gl?.on('data', (e: any) => { if (e.dataType === 'source' && e.tile) { loadedTiles += 1; setTilesUnavailable(false); } });
        gl?.on('error', () => { if (loadedTiles === 0) setTilesUnavailable(true); });
      } catch {
        if (!disposed) setTilesUnavailable(true);
      }
    })();
    map.attributionControl.setPrefix(false);
    map.attributionControl.addAttribution('Yowyob Maps');
    map.on('click', (e: L.LeafletMouseEvent) => onMapClickRef.current?.(e.latlng.lat, e.latlng.lng));

    mapRef.current = map;
    const readyTimer = setTimeout(() => setIsMapReady(true), 0);

    const timer = setTimeout(() => {
      map.invalidateSize();
    }, 300);

    return () => {
      disposed = true;
      if (baseLayer) map.removeLayer(baseLayer);
      clearTimeout(readyTimer);
      clearTimeout(timer);
      setIsMapReady(false);
      map.off();
      map.remove();
      mapRef.current = null;
      layersRef.current = {};
    };
  }, []);

  // 2. Heatmap des zones de demande
  useEffect(() => {
    const map = mapRef.current;
    if (!isMapReady || !map) return;

    if (layersRef.current.heatmap) {
      map.removeLayer(layersRef.current.heatmap);
      layersRef.current.heatmap = undefined;
    }

    if (heatmapPoints && heatmapPoints.length > 0) {
      const cleanPoints: [number, number][] = heatmapPoints
        .map((p) => {
          if (Array.isArray(p) && p.length >= 2) {
            const lat = parseFloat(p[0]);
            const lon = parseFloat(p[1]);
            return !isNaN(lat) && !isNaN(lon) ? ([lat, lon] as [number, number]) : null;
          }
          return null;
        })
        .filter((p): p is [number, number] => p !== null);

      if (cleanPoints.length > 0) {
        const group = L.layerGroup();
        cleanPoints.forEach(([lat, lon]) => {
          L.circleMarker([lat, lon], {
            radius: 18,
            fillColor: '#ef4444',
            fillOpacity: 0.35,
            stroke: false,
          }).addTo(group);
          L.circleMarker([lat, lon], {
            radius: 7,
            fillColor: '#f97316',
            fillOpacity: 0.75,
            stroke: false,
          }).addTo(group);
        });
        group.addTo(map);
        layersRef.current.heatmap = group;
        map.fitBounds(cleanPoints, { padding: [50, 50], maxZoom: 15 });
      }
    }
  }, [heatmapPoints, isMapReady]);

  // 3. Marqueurs Départ/Arrivée + Tracé d'itinéraire via Yowyob Maps Routing
  useEffect(() => {
    const map = mapRef.current;
    if (!isMapReady || !map) return;
    if (heatmapPoints && heatmapPoints.length > 0) return;

    const pLat = parseFloat(pickup?.lat as string);
    const pLon = parseFloat(pickup?.lon as string);
    const dLat = parseFloat(destination?.lat as string);
    const dLon = parseFloat(destination?.lon as string);

    if (layersRef.current.pickup) {
      map.removeLayer(layersRef.current.pickup);
      layersRef.current.pickup = undefined;
    }
    if (layersRef.current.destination) {
      map.removeLayer(layersRef.current.destination);
      layersRef.current.destination = undefined;
    }
    if (layersRef.current.route) {
      map.removeLayer(layersRef.current.route);
      layersRef.current.route = undefined;
    }

    const hasPickup = !isNaN(pLat) && !isNaN(pLon);
    const hasDest = !isNaN(dLat) && !isNaN(dLon);

    if (hasPickup) {
      layersRef.current.pickup = L.marker([pLat, pLon], {
        icon: createPinIcon('#2563eb', 'A'),
      })
        .bindPopup(pickup?.name || tr("Départ"))
        .addTo(map);
    }

    if (hasDest) {
      layersRef.current.destination = L.marker([dLat, dLon], {
        icon: createPinIcon('#10b981', 'B'),
      })
        .bindPopup(destination?.name || tr("Arrivée"))
        .addTo(map);
    }

    if (!hasPickup || !hasDest) {
      if (hasPickup) map.setView([pLat, pLon], 14);
      else if (hasDest) map.setView([dLat, dLon], 14);
      return;
    }

    let cancelled = false;
    mapService
      .computeRoute(
        [
          { lat: pLat, lon: pLon },
          { lat: dLat, lon: dLon },
        ],
        'CAR'
      )
      .then((route) => {
        if (cancelled || !mapRef.current) return;
        const pts: [number, number][] =
          route && route.points.length >= 2
            ? route.points
            : [
                [pLat, pLon],
                [dLat, dLon],
              ];
        const color =
          route?.displayColorHint === 'RED'
            ? '#ef4444'
            : route?.displayColorHint === 'GREEN'
            ? '#10b981'
            : '#2563eb';
        const isFallback = !route || route.points.length < 2;

        const poly = L.polyline(pts, {
          color,
          weight: 5,
          opacity: 0.9,
          dashArray: isFallback ? '8, 8' : undefined,
        }).addTo(mapRef.current);

        layersRef.current.route = poly;
        mapRef.current.fitBounds(poly.getBounds(), { padding: [50, 50], maxZoom: 15 });
      });

    return () => {
      cancelled = true;
    };
  }, [pickup?.lat, pickup?.lon, pickup?.name, destination?.lat, destination?.lon, destination?.name, heatmapPoints, isMapReady]);

  // 4. Tracking temps réel du partenaire
  useEffect(() => {
    const map = mapRef.current;
    if (!isMapReady || !map) return;
    if (heatmapPoints && heatmapPoints.length > 0) return;

    const lat = parseFloat(partnerPos?.lat as string);
    const lon = parseFloat(partnerPos?.lon as string);
    if (isNaN(lat) || isNaN(lon)) return;

    if (layersRef.current.partner) {
      layersRef.current.partner.setLatLng([lat, lon]);
    } else {
      layersRef.current.partner = L.marker([lat, lon], {
        icon: createPinIcon('#f59e0b', '🚗'),
      })
        .bindPopup(tr("Position actuelle"))
        .addTo(map);
    }

    if (!pickup && !destination) {
      map.setView([lat, lon], 15);
    }
  }, [partnerPos?.lat, partnerPos?.lon, heatmapPoints, isMapReady, pickup, destination]);

  return (
    <div className="h-full w-full relative">
      <div
        id="yowyob-map-container"
        ref={containerRef}
        className="h-full w-full rounded-2xl"
        style={{ minHeight: '300px', background: '#e5e7eb' }}
      />
      {tilesUnavailable && (
        <div role="status" className="absolute left-1/2 top-4 z-[500] -translate-x-1/2 rounded-full bg-bleu-nuit/90 px-4 py-2 text-xs font-bold text-white shadow-lg">
          {tr("Carte Yowyob indisponible pour le moment.")}
        </div>
      )}
      <style jsx global>{`
        .leaflet-container {
          width: 100% !important;
          height: 100% !important;
          z-index: 1;
          border-radius: 1.5rem;
        }
      `}</style>
    </div>
  );
}
