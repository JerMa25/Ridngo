import { BASE_URL } from './api';
import { getYowyobStyleUrl, getYowyobTileUrl } from './mapService';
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
 * Fond de carte Yowyob (à insérer après la création de `map`) : tuiles vectorielles « basemap » affichées par
 * MapLibre sous les calques Leaflet (marqueurs, tracés), avec le style publié par Yowyob Maps dont les tuiles
 * passent par le serveur RidnGo. Si la carte ne se charge pas, un bandeau le dit au lieu d'une carte grise muette.
 */
export const mapTileLayer = () => `(function(){
  var banner = null, loaded = 0;
  var tileBase = ${JSON.stringify(getYowyobTileUrl('__SET__'))};
  function unavailable() {
    if (loaded || banner) return;
    banner = document.createElement('div');
    banner.className = 'map-unavailable';
    banner.textContent = ${JSON.stringify(tr("Carte Yowyob indisponible pour le moment."))};
    document.body.appendChild(banner);
  }
  function load(src, css) {
    return new Promise(function (resolve, reject) {
      var el = document.createElement(css ? 'link' : 'script');
      if (css) { el.rel = 'stylesheet'; el.href = src; } else { el.src = src; }
      el.onload = resolve; el.onerror = reject;
      document.head.appendChild(el);
    });
  }
  function proxied(style) {
    var out = Object.assign({ version: 8 }, style, { sources: {} });
    Object.keys(style.sources || {}).forEach(function (id) {
      var src = Object.assign({}, style.sources[id]);
      if (Array.isArray(src.tiles)) src.tiles = src.tiles.map(function (url) {
        var marker = '/tiles/tilesets/', at = url.indexOf(marker);
        if (at < 0) return url;
        var set = url.slice(at + marker.length).split('/')[0];
        return tileBase.replace('__SET__', set);
      });
      out.sources[id] = src;
    });
    if (!out.glyphs) out.glyphs = 'https://demotiles.maplibre.org/font/{fontstack}/{range}.pbf';
    out.layers = (style.layers || []).map(function (l) {
      if (l.type !== 'symbol' || !l.layout || !l.layout['text-field'] || l.layout['text-font']) return l;
      return Object.assign({}, l, { layout: Object.assign({}, l.layout, { 'text-font': ['Open Sans Semibold'] }) });
    });
    return out;
  }
  L.control.attribution({ prefix: false, position: 'bottomleft' }).addAttribution('Yowyob Maps').addTo(map);
  load('https://unpkg.com/maplibre-gl@4.7.1/dist/maplibre-gl.css', true)
    .then(function () { return load('https://unpkg.com/maplibre-gl@4.7.1/dist/maplibre-gl.js'); })
    .then(function () { return load('https://unpkg.com/@maplibre/maplibre-gl-leaflet@0.1.4/leaflet-maplibre-gl.js'); })
    .then(function () { return fetch(${JSON.stringify(getYowyobStyleUrl('LIGHT'))}); })
    .then(function (r) { if (!r.ok) throw new Error('style ' + r.status); return r.json(); })
    .then(function (data) {
      var raw = (data && (data.styleJson || (data.data && data.data.styleJson)));
      var style = typeof raw === 'string' ? JSON.parse(raw) : raw;
      var layer = L.maplibreGL({ style: proxied(style), attributionControl: false }).addTo(map);
      var gl = layer.getMaplibreMap();
      gl.on('data', function (e) { if (e.dataType === 'source' && e.tile) { loaded++; if (banner) { banner.remove(); banner = null; } } });
      gl.on('error', unavailable);
    })
    .catch(unavailable);
})();`;

/** Attribution discrète et bandeau « carte indisponible ». */
export const MAP_ATTRIBUTION_CSS =
  '.leaflet-control-attribution{font-size:9px;background:rgba(255,255,255,0.6)!important;padding:0 4px;}' +
  '.map-unavailable{position:absolute;top:12px;left:50%;transform:translateX(-50%);z-index:1000;' +
  'background:rgba(27,38,59,0.9);color:#fff;font:700 12px sans-serif;padding:8px 14px;border-radius:999px;}';
