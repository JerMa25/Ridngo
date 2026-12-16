package com.yowyob.rideandgo.domain.model;

import java.util.Locale;
import java.util.UUID;

/**
 * Codes Kernel stables, dérivés de l'identifiant de l'utilisateur : ils permettent de retrouver son
 * organisation freelance RidnGo parmi ses éventuelles autres organisations, et de ne jamais la recréer.
 */
public final class KernelSpaceCodes {

    private KernelSpaceCodes() {
    }

    public static String organizationCode(UUID userId) {
        return "RIDNGO-" + compact(userId);
    }

    public static String agencyCode(UUID userId) {
        return "RIDNGO-" + compact(userId) + "-A1";
    }

    public static String businessActorCode(UUID userId) {
        return "RIDNGO-BA-" + compact(userId);
    }

    private static String compact(UUID userId) {
        return userId.toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
    }
}
