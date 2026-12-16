// YosraVpn Direct Core
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Third-party rights and attributions are preserved.

package com.yosra.vpn.engine

/**
 * Open on Direct once when installing or updating to 2.1.4.
 * Later launches keep whatever the user last picked.
 */
internal object EngineDirectIntro {
    const val FLAG_KEY = "direct_intro_214"

    fun resolve(stored: EngineMode, introApplied: Boolean): EngineMode =
        if (introApplied) stored else EngineMode.Yosra_DIRECT
}
