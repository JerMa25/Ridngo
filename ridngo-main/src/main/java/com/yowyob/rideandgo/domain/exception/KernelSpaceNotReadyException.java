package com.yowyob.rideandgo.domain.exception;

/** L'organisation / l'agence Kernel de l'utilisateur n'est pas encore utilisable (validation en attente...). */
public class KernelSpaceNotReadyException extends RuntimeException {
    public KernelSpaceNotReadyException(String message) {
        super(message);
    }
}
