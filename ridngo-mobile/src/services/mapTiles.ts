/**
 * Cartes Leaflet affichées dans des WebView.
 *
 * Les serveurs de tuiles OpenStreetMap renvoient une tuile « Access blocked » (HTTP 200) à toute requête
 * sans en-tête Referer. Une WebView chargée avec source={{ html }} n'a pas d'origine, donc pas de Referer :
 * la carte ne montrait que des tuiles bloquées. On donne une origine RidnGo à la page (mapSource) et on
 * affiche l'attribution exigée par la politique d'usage d'OSM.
 */
export const MAP_WEBVIEW_BASE_URL = process.env.EXPO_PUBLIC_MAP_ORIGIN || 'https://ridngo-dev.yowyob.com/';

/** Source WebView avec origine : à utiliser à la place de { html }. */
export const mapSource = (html: string) => ({ html, baseUrl: MAP_WEBVIEW_BASE_URL });

const attribution = (text: string) =>
  `L.control.attribution({prefix:false,position:'bottomleft'}).addAttribution('${text}').addTo(map);`;

/** Fond de carte OSM standard (à insérer après la création de `map`). */
export const OSM_TILE_LAYER =
  "L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19}).addTo(map);" +
  attribution('&copy; OpenStreetMap');

/** Fond sombre CARTO (carte de chaleur). */
export const DARK_TILE_LAYER =
  "L.tileLayer('https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png',{maxZoom:19}).addTo(map);" +
  attribution('&copy; OpenStreetMap &copy; CARTO');

/** Style discret de l'attribution, pour qu'elle reste lisible sans gêner la carte. */
export const MAP_ATTRIBUTION_CSS =
  '.leaflet-control-attribution{font-size:9px;background:rgba(255,255,255,0.6)!important;padding:0 4px;}';
