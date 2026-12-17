#!/usr/bin/env bash
# Vérifie Yowyob Maps exactement comme le serveur RidnGo l'appelle : X-Client-Id + X-Api-Key, sans tenant ni
# organisation. Usage : KERNEL_CLIENT_ID=... KERNEL_API_KEY=... ./scripts/check-yowyob-maps.sh
set -u
M=${MAP_API_URL:-https://map.yowyob.com}/maas-api/v1
H=(-H "X-Client-Id: ${KERNEL_CLIENT_ID:?KERNEL_CLIENT_ID manquant}" -H "X-Api-Key: ${KERNEL_API_KEY:?KERNEL_API_KEY manquant}")
check() { # nom attendu méthode url [corps]
  local name=$1 method=$2 url=$3 body=${4:-}
  local out code
  if [ -n "$body" ]; then
    out=$(curl -sS --max-time 30 "${H[@]}" -X "$method" -H "Content-Type: application/json" -d "$body" -w $'\n%{http_code}' "$M$url")
  else
    out=$(curl -sS --max-time 30 "${H[@]}" -X "$method" -w $'\n%{http_code}' "$M$url")
  fi
  code=${out##*$'\n'}; out=${out%$'\n'*}
  printf '%-28s HTTP %s  %s\n' "$name" "$code" "$(printf '%s' "$out" | tr -d '\0' | head -c 180 | tr '\n' ' ')"
}
check "Style LIGHT"             GET  "/tiles/styles/LIGHT"
check "Tuile basemap z12"       GET  "/tiles/tilesets/basemap/12/2154/1986"
check "Tuile basemap z5"        GET  "/tiles/tilesets/basemap/5/16/15"
check "Autocomplétion 'poste'"  GET  "/places/autocomplete?prefix=poste&lat=3.866&lon=11.516"
check "Géocodage 'Yaounde'"     GET  "/geocode/forward?query=Yaounde"
check "Géocodage inverse"       GET  "/geocode/reverse?lat=3.8667&lon=11.5167"
check "Itinéraire voiture"      POST "/routing/route" '{"waypoints":[{"lat":3.8667,"lon":11.5167},{"lat":3.84,"lon":11.50}],"mode":"CAR"}'
