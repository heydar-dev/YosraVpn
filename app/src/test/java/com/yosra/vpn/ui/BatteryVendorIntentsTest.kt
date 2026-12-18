// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0

package com.yosra.vpn.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryVendorIntentsTest {

    @Test
    fun detectsEachMakerFamilyFromManufacturerOrBrand() {
        val cases = listOf(
            Triple("Xiaomi", "Redmi", BatteryVendor.XIAOMI),
            Triple("Xiaomi", "POCO", BatteryVendor.XIAOMI),
            Triple("Redmi", "redmi", BatteryVendor.XIAOMI),
            Triple("HUAWEI", "HUAWEI", BatteryVendor.HUAWEI),
            Triple("HONOR", "HONOR", BatteryVendor.HUAWEI),
            Triple("OPPO", "OPPO", BatteryVendor.OPPO),
            Triple("realme", "RMX3771", BatteryVendor.OPPO),
            Triple("OnePlus", "OnePlus", BatteryVendor.OPPO),
            Triple("vivo", "vivo", BatteryVendor.VIVO),
            Triple("vivo", "iQOO", BatteryVendor.VIVO),
            Triple("samsung", "samsung", BatteryVendor.SAMSUNG),
            Triple("asus", "asus", BatteryVendor.ASUS),
            Triple("HMD Global", "Nokia", BatteryVendor.NOKIA),
            Triple("Nokia", "Nokia", BatteryVendor.NOKIA),
            Triple("Google", "google", BatteryVendor.UNKNOWN),
            Triple(null, null, BatteryVendor.UNKNOWN),
            Triple("", "  ", BatteryVendor.UNKNOWN),
            Triple("unknown", "unknown", BatteryVendor.UNKNOWN),
        )
        cases.forEach { (manufacturer, brand, expected) ->
            assertEquals(
                "$manufacturer/$brand",
                expected,
                BatteryVendorIntents.detectVendor(manufacturer, brand),
            )
        }
    }

    @Test
    fun everyKnownVendorHasTargetsAndUnknownHasNone() {
        BatteryVendor.entries.forEach { vendor ->
            val targets = BatteryVendorIntents.vendorTargets(vendor)
            if (vendor == BatteryVendor.UNKNOWN) {
                assertTrue(targets.isEmpty())
            } else {
                assertTrue("$vendor has no vendor screens", targets.isNotEmpty())
                // Class names usually live under the package, but a few OEM
                // screens (e.g. ColorOS power usage) do not, so only the
                // fully-qualified shape is asserted.
                assertTrue(targets.all { it.packageName.isNotBlank() && '.' in it.activityClassName })
                assertEquals("duplicate targets for $vendor", targets.size, targets.distinct().size)
            }
        }
    }

    @Test
    fun autostartScreensComeBeforeBatteryScreens() {
        BatteryVendor.entries.forEach { vendor ->
            val purposes = BatteryVendorIntents.vendorTargets(vendor).map { it.purpose }
            val firstBattery = purposes.indexOf(VendorSettingsPurpose.BATTERY)
            if (firstBattery >= 0) {
                assertTrue(
                    "$vendor lists an autostart screen after a battery screen",
                    purposes.drop(firstBattery).none { it == VendorSettingsPurpose.AUTOSTART },
                )
            }
        }
    }

    @Test
    fun planIsVendorScreensThenStandardFallbacksInOrder() {
        val plan = BatteryVendorIntents.openPlan(BatteryVendor.XIAOMI)
        val vendorSteps = plan.filterIsInstance<BatteryOpenStep.Vendor>()
        val standardSteps = plan.filterIsInstance<BatteryOpenStep.Standard>()
        assertEquals(BatteryVendorIntents.vendorTargets(BatteryVendor.XIAOMI), vendorSteps.map { it.target })
        assertEquals(plan.size, vendorSteps.size + standardSteps.size)
        assertTrue(plan.take(vendorSteps.size).all { it is BatteryOpenStep.Vendor })
        assertEquals(
            listOf(
                BatteryVendorIntents.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                BatteryVendorIntents.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
                BatteryVendorIntents.ACTION_APPLICATION_DETAILS_SETTINGS,
            ),
            standardSteps.map { it.action },
        )
        // The direct request and the app-details page need the package URI;
        // the optimisation list must not carry one.
        assertEquals(listOf(true, false, true), standardSteps.map { it.withPackageUri })
    }

    @Test
    fun unknownMakerPlanIsOnlyTheStandardFallbacks() {
        val plan = BatteryVendorIntents.openPlan(BatteryVendor.UNKNOWN)
        assertEquals(3, plan.size)
        assertTrue(plan.all { it is BatteryOpenStep.Standard })
    }

    @Test
    fun standardActionsMatchTheFrameworkStrings() {
        assertEquals(
            "android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            BatteryVendorIntents.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        )
        assertEquals(
            "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS",
            BatteryVendorIntents.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
        )
        assertEquals(
            "android.settings.APPLICATION_DETAILS_SETTINGS",
            BatteryVendorIntents.ACTION_APPLICATION_DETAILS_SETTINGS,
        )
    }
}
