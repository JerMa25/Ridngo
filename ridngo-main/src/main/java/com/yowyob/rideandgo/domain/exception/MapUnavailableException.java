package com.yowyob.rideandgo.domain.exception;

/** La plateforme cartographique Yowyob (map.yowyob.com) ne répond pas ou refuse l'application. */
public class MapUnavailableException extends RuntimeException {
    public MapUnavailableException() {
        super("Carte Yowyob indisponible pour le moment.");
    }
}
