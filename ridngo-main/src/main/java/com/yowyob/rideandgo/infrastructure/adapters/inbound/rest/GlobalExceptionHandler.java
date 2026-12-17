package com.yowyob.rideandgo.infrastructure.adapters.inbound.rest;

import com.yowyob.rideandgo.domain.exception.AuthenticationFailedException;
import com.yowyob.rideandgo.domain.exception.OfferNotFoundException;
import com.yowyob.rideandgo.domain.exception.OfferStatutNotMatchException;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(OfferNotFoundException.class)
    public ProblemDetail handleOfferNotFound(OfferNotFoundException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(AuthenticationFailedException.class)
    public ProblemDetail handleAuthenticationFailed(AuthenticationFailedException e) {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, e.getMessage());
        problemDetail.setTitle("Échec d'authentification");
        return problemDetail;
    }

    @ExceptionHandler(IllegalStateException.class)
    public ProblemDetail handleIllegalState(IllegalStateException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(OfferStatutNotMatchException.class)
    public ProblemDetail handleStatutMatch(OfferStatutNotMatchException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler(com.yowyob.rideandgo.domain.exception.WalletNotFoundException.class)
    public ProblemDetail handleWalletNotFound(com.yowyob.rideandgo.domain.exception.WalletNotFoundException e) {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
        problemDetail.setTitle("Portefeuille introuvable");
        return problemDetail;
    }

    @ExceptionHandler(com.yowyob.rideandgo.domain.exception.DriverProfileNotValidatedException.class)
    public ProblemDetail handleDriverNotValidated(
            com.yowyob.rideandgo.domain.exception.DriverProfileNotValidatedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, e.getMessage());
    }

    // Organisation freelance / agence Kernel de l'utilisateur pas encore utilisable (validation en attente...)
    @ExceptionHandler(com.yowyob.rideandgo.domain.exception.KernelSpaceNotReadyException.class)
    public ProblemDetail handleKernelSpaceNotReady(
            com.yowyob.rideandgo.domain.exception.KernelSpaceNotReadyException e) {
        ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
        problemDetail.setTitle("Espace Yowyob non prêt");
        return problemDetail;
    }

    // Identifiants client RidnGo refusés par le Kernel : problème de configuration serveur, pas de l'utilisateur
    @ExceptionHandler(com.yowyob.rideandgo.domain.exception.MapUnavailableException.class)
    public ProblemDetail handleMapUnavailable(com.yowyob.rideandgo.domain.exception.MapUnavailableException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler(com.yowyob.rideandgo.domain.exception.FareUnavailableException.class)
    public ProblemDetail handleFareUnavailable(com.yowyob.rideandgo.domain.exception.FareUnavailableException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler(com.yowyob.rideandgo.domain.exception.KernelClientRejectedException.class)
    public ProblemDetail handleKernelClientRejected(
            com.yowyob.rideandgo.domain.exception.KernelClientRejectedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    // Kernel / services externes injoignables : 503 explicite au lieu d'un 500 générique
    @ExceptionHandler(org.springframework.web.reactive.function.client.WebClientRequestException.class)
    public ProblemDetail handleUpstreamUnavailable(Exception e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Service externe momentanément indisponible, réessayez dans quelques instants.");
    }
}
