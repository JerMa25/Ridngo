package com.yowyob.rideandgo.domain.model;

import java.util.List;

/**
 * Organisation demandée par un chauffeur depuis RidnGo (champs de CreateOrganizationRequest du Kernel) et ses
 * pièces, déjà déposées au Kernel. Gardée avec son espace : elle part au Kernel dès que son business actor est
 * approuvé, puis la gouvernance Yowyob valide l'organisation.
 */
public record KernelOrganizationRequest(
        String shortName,
        String longName,
        String description,
        String email,
        String phone,
        String businessRegistrationNumber,
        String taxNumber,
        String legalForm,
        String ceoName,
        Integer yearFounded,
        String websiteUrl,
        boolean individualBusiness,
        List<Document> documents) {

    public KernelOrganizationRequest {
        documents = documents == null ? List.of() : List.copyOf(documents);
    }

    public KernelOrganizationRequest withDocuments(List<Document> newDocuments) {
        return new KernelOrganizationRequest(shortName, longName, description, email, phone,
                businessRegistrationNumber, taxNumber, legalForm, ceoName, yearFounded, websiteUrl,
                individualBusiness, newDocuments);
    }

    /** Pièce déposée au Kernel (POST /api/files) ; category : IDENTIFICATION, REGISTRE_COMMERCE... */
    public record Document(String fileId, String category, String label) {
    }

    /** Catégories de pièces d'une organisation (TierDocument.documentType du Kernel). */
    public static final List<String> CATEGORIES = List.of(
            "IDENTIFICATION", "REGISTRE_COMMERCE", "CARTE_CONTRIBUABLE", "STATUTS", "AUTRE");
}
