package com.yosra.vpn.engine.pow

/**
 * H3-first Auto carrier handling for MASQUE (idea only, written from scratch).
 *
 * A carrier that handshakes but blackholes (data never flows, keepalive
 * PONGs missed, watchdog "accepted traffic but answered nothing") should
 * not be retried forever: after [BLACKHOLE_STRIKES_TO_FLIP] consecutive
 * blackhole deaths the other carrier gets its turn. The carrier choice
 * is the single H2/H3 choice. In Auto, the fastest mode, MASQUE HTTP/3,
 * is tried first at connect time; HTTP/2 is the fallback when H3 fails or
 * carries nothing. Flipping on
 * blackhole during a session additionally needs its switch on. A manual
 * pin is never overridden, even if the stored switch is still on.
 */
internal object PowCarrierFlip {
    const val BLACKHOLE_STRIKES_TO_FLIP = 2

    /** Auto priority: fastest MASQUE mode first, then the fallback. */
    val AUTO_CARRIER_ORDER: List<String> = listOf(
        PowEngineSettings.CARRIER_H3,
        PowEngineSettings.CARRIER_H2,
    )

    fun initialAutoCarrier(): String = AUTO_CARRIER_ORDER.first()

    fun autoFallbackCarrier(currentCarrier: String): String = otherCarrier(currentCarrier)

    fun choiceForCarrier(carrier: String): String = when (carrier) {
        PowEngineSettings.CARRIER_H3 -> PowCoreConfig.CHOICE_MASQUE_H3
        else -> PowCoreConfig.CHOICE_MASQUE_H2
    }

    /** Carrier a recipe rides on, or null for non-MASQUE recipes. */
    fun carrierOfRecipe(recipe: String): String? = when (recipe) {
        PowCoreConfig.RECIPE_MASQUE_H3,
        PowCoreConfig.RECIPE_MASQUE_H3_EXPERIMENTAL,
        PowCoreConfig.RECIPE_MASQUE_H3_OVER_H2 -> PowEngineSettings.CARRIER_H3
        PowCoreConfig.RECIPE_MASQUE_H2,
        PowCoreConfig.RECIPE_MASQUE_H2_SPLIT,
        PowCoreConfig.RECIPE_MASQUE_H2_SAVED -> PowEngineSettings.CARRIER_H2
        // Auto starts on H3 (fastest first); H2 is only the fallback.
        PowCoreConfig.RECIPE_AUTO -> PowEngineSettings.CARRIER_H3
        else -> null
    }

    fun otherCarrier(carrier: String): String =
        if (carrier == PowEngineSettings.CARRIER_H3) {
            PowEngineSettings.CARRIER_H2
        } else {
            PowEngineSettings.CARRIER_H3
        }

    /**
     * Settings actually used for a connect: a previously flipped carrier
     * rewrites only the Auto carrier choice while flipping is on. Manual
     * pins and non-MASQUE choices are untouched. A legacy pinned carrier
     * is migrated into the choice by validated(), with flipping off, so
     * it is never overridden here.
     */
    fun effectiveSettings(
        settings: PowEngineSettings,
        flippedCarrier: String?,
    ): PowEngineSettings {
        val s = settings.validated()
        if (!autoCarrier(s)) return s
        val carrier = flippedCarrier ?: return s
        return s.copy(carrierChoice = choiceForCarrier(carrier)).validated()
    }

    /** Auto carrier (H3 first, H2 fallback). */
    fun autoCarrier(settings: PowEngineSettings): Boolean =
        settings.validated().carrierChoice == PowCoreConfig.CHOICE_AUTO

    /** Blackhole flipping is an Auto-carrier behaviour only; manual pins win. */
    fun flipAllowed(settings: PowEngineSettings): Boolean {
        val s = settings.validated()
        return s.carrierFlipEnabled && s.carrierChoice == PowCoreConfig.CHOICE_AUTO
    }

    /**
     * Next flip state after a blackhole death. Returns the carrier to use
     * from now on, or null when no flip happens yet / flipping is off.
     * [strikes] is the consecutive-blackhole count including this death.
     */
    fun carrierAfterBlackhole(
        settings: PowEngineSettings,
        currentCarrier: String?,
        strikes: Int,
    ): String? {
        if (!flipAllowed(settings)) return null
        if (strikes < BLACKHOLE_STRIKES_TO_FLIP) return null
        val current = currentCarrier ?: carrierOfRecipe(settings.validated().linkRecipe)
            ?: return null
        return otherCarrier(current)
    }
}
