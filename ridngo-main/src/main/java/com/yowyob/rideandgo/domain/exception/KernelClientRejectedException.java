package com.yowyob.rideandgo.domain.exception;

/** Le Kernel ne reconnaît pas l'application RidnGo (identifiants client X-Client-Id / X-Api-Key refusés). */
public class KernelClientRejectedException extends RuntimeException {
    public KernelClientRejectedException() {
        super("Connexion Yowyob momentanément indisponible : l'application RidnGo n'est pas reconnue par Yowyob.");
    }
}
