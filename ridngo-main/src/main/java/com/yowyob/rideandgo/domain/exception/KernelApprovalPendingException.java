package com.yowyob.rideandgo.domain.exception;

/** Le Kernel refuse une étape tant que la gouvernance n'a pas validé le business actor ou l'organisation. */
public class KernelApprovalPendingException extends RuntimeException {
    public KernelApprovalPendingException(String message) {
        super(message);
    }
}
