package com.yowyob.rideandgo.domain.exception;

/** Le calculateur de prix Yowyob ne répond pas : le passager propose alors son prix lui-même. */
public class FareUnavailableException extends RuntimeException {
    public FareUnavailableException() {
        super("Estimation du prix indisponible pour le moment : proposez votre prix.");
    }
}
