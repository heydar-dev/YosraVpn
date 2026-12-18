package com.yosra.vpn.engine.pow

/**
 * Equal H2/H3 carrier handling for MASQUE (idea only, written from scratch).
 *
 * A carrier that handshakes but blackholes (data never flows, keepalive
 * PONGs missed, watchdog "accepted traffic but answered nothing") should
 * not be retried forever: after [BLACKHOLE_STRIKES_TO_FLIP] consecutive
 * blackhole deaths the other carrier gets its turn. The connection
 * method (linkRecipe) is the single H2/H3 choice; flipping only applies
 * in Auto method while its switch is on. A manual H2/H3 pin is never
 * overridden by flipping, even if the stored switch is still on.
 */
internal object PowCarrierFlip {
    const val BLACKHOLE_STRIKES_TO_FLIP = 2

    fun recipeForCarrier(carrier: String): String = when (carrier) {
        PowEngineSettings.CARRIER_H3 -> PowCoreConfig.RECIPE_MASQUE_H3
        else -> PowCoreConfig.RECIPE_MASQUE_H2
    }

    /** Carrier a recipe rides on, or null for non-MASQUE recipes. */
    fun carrierOfRecipe(recipe: String): String? = when (recipe) {
        PowCoreConfig.RECIPE_MASQUE_H3,
        PowCoreConfig.RECIPE_MASQUE_H3_EXPERIMENTAL,
        PowCoreConfig.RECIPE_MASQUE_H3_OVER_H2 -> PowEngineSettings.CARRIER_H3
        PowCoreConfig.RECIPE_MASQUE_H2,
        PowCoreConfig.RECIPE_MASQUE_H2_SPLIT,
        PowCoreConfig.RECIPE_MASQUE_H2_SAVED,
        PowCoreConfig.RECIPE_AUTO -> PowEngineSettings.CARRIER_H2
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
     * rewrites only the Auto recipe while flipping is on. Manual H2/H3
     * pins, non-MASQUE recipes and specialised MASQUE recipes
     * (split/saved/experimental) are untouched. A legacy pinned carrier
     * is migrated into the recipe by validated(), with flipping off, so
     * it is never overridden here.
     */
    fun effectiveSettings(
        settings: PowEngineSettings,
        flippedCarrier: String?,
    ): PowEngineSettings {
        val s = settings.validated()
        if (!flipAllowed(s)) return s
        val carrier = flippedCarrier ?: return s
        return s.copy(linkRecipe = recipeForCarrier(carrier))
    }

    /** Flipping is an Auto-method behaviour only; manual pins win. */
    fun flipAllowed(settings: PowEngineSettings): Boolean {
        val s = settings.validated()
        return s.carrierFlipEnabled && s.linkRecipe == PowCoreConfig.RECIPE_AUTO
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
