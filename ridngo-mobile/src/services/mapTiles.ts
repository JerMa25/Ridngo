import { BASE_URL } from './api';
import { getYowyobTileUrl } from './mapService';
import { tr } from '../i18n';

/**
 * Cartes Leaflet affichées dans des WebView, sur le fond Yowyob Maps servi par le serveur RidnGo
 * (/api/v1/maps/tiles : les identifiants de la plateforme restent côté serveur).
 *
 * La page prend l'origine du serveur RidnGo (mapSource) : les tuiles et les appels à /api/v1/maps sont alors
 * de même origine, sans CORS ni contenu mixte (serveur local en http compris).
 */
export const MAP_WEBVIEW_BASE_URL = process.env.EXPO_PUBLIC_MAP_ORIGIN || `${BASE_URL.replace(/\/$/, '')}/`;

/** Source WebView avec origine : à utiliser à la place de { html }. */
export const mapSource = (html: string) => ({ html, baseUrl: MAP_WEBVIEW_BASE_URL });

/**
 * Fond de carte Yowyob (à insérer après la création de `map`). Si aucune tuile ne se charge (carte Yowyob
 * indisponible), un bandeau le dit au lieu d'une carte grise muette.
 */
export const mapTileLayer = () => `(function(){
  var loaded = 0, banner = null;
  L.tileLayer('${getYowyobTileUrl()}', { maxZoom: 19 })
    .on('tileload', function () { loaded++; if (banner) { banner.remove(); banner = null; } })
    .on('tileerror', function () {
      if (loaded || banner) return;
      banner = document.createElement('div');
      banner.className = 'map-unavailable';
      banner.textContent = ${JSON.stringify(tr("Carte Yowyob indisponible pour le moment."))};
      document.body.appendChild(banner);
    })
    .addTo(map);
  L.control.attribution({ prefix: false, position: 'bottomleft' }).addAttribution('Yowyob Maps').addTo(map);
})();`;

/** Attribution discrète et bandeau « carte indisponible ». */
export const MAP_ATTRIBUTION_CSS =
  '.leaflet-control-attribution{font-size:9px;background:rgba(255,255,255,0.6)!important;padding:0 4px;}' +
  '.map-unavailable{position:absolute;top:12px;left:50%;transform:translateX(-50%);z-index:1000;' +
  'background:rgba(27,38,59,0.9);color:#fff;font:700 12px sans-serif;padding:8px 14px;border-radius:999px;}';
