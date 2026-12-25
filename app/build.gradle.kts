// YosraVpn.
// Part of YosraVpn.
// Licensed under the YosraVpn license; see LICENSE.
// Copyright (c) 2026 YosraVpn contributors
// SPDX-License-Identifier: Apache-2.0
// Pre-existing and third-party authorship, rights, and licenses are preserved.

import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val signingPropertiesFile = providers.gradleProperty("yosraSigningProperties").orNull
    ?.let(::file)
    ?: providers.environmentVariable("Yosra_SIGNING_PROPERTIES").orNull?.let(::file)
    ?: rootProject.file("signing.properties").let { if (it.isFile) it else rootProject.file("../signing.properties") }
val signingProperties = Properties().apply {
    if (signingPropertiesFile.isFile) {
        signingPropertiesFile.inputStream().use { load(it) }
    }
}
val releaseSigningAvailable = signingPropertiesFile.isFile &&
    signingProperties.getProperty("storeFile").orEmpty().isNotBlank()

val gpsMockTest = providers.gradleProperty("yosraGpsMockTest").orNull == "true"
if (gpsMockTest) {
    layout.buildDirectory.set(rootProject.layout.buildDirectory.dir("gps-mock-test/app"))
}

android {
    namespace = "com.yosra.vpn"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    ndkVersion = "26.3.11579264"

    defaultConfig {
        applicationId = "com.yosra.vpn"
        minSdk = 24
        targetSdk = 35
        versionCode = 601
        versionName = "2.1.5"

        buildConfigField("boolean", "TV_MODE", "false")
        buildConfigField("boolean", "GPS_MOCK_TEST", "false")
        // Build run embedded for in-app update detection: the release tag stays
        // v2.1.5, so updates are recognised by run number (asset …-runNNN-…).
        buildConfigField("int", "BUILD_RUN", "137")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseSigningAvailable) {
            create("release") {
                // AGP 8.7 has no lineage field. This pre-signs with the original key.
                // signReleaseWithRotation re-signs with that key plus the new key:
                // API 24-32 keep the original certificate, API 33+ use the new one.
                storeFile = signingPropertiesFile.parentFile.resolve(signingProperties.getProperty("storeFile"))
                storePassword = signingProperties.getProperty("storePassword")
                keyAlias = signingProperties.getProperty("keyAlias")
                keyPassword = signingProperties.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = false
            }
        }
    }

    buildTypes {
        debug {
            if (gpsMockTest) {
                buildConfigField("boolean", "GPS_MOCK_TEST", "true")
            }
            if (releaseSigningAvailable) {
                signingConfig = signingConfigs.getByName("release")
            }
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
        // Release optimization with isolated render fixtures; never shipped as release.
        create("benchmark") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
        }
        create("tv") {
            initWith(getByName("debug"))
            buildConfigField("boolean", "TV_MODE", "true")
            ndk {
                abiFilters.clear()
                abiFilters += "armeabi-v7a"
            }
            matchingFallbacks += listOf("debug")
        }
    }

    sourceSets.getByName("debug").java.srcDir("src/renderBenchmark/java")
    if (gpsMockTest) {
        sourceSets.getByName("debug").manifest.srcFile("src/gpsMockTest/AndroidManifest.xml")
    }
    sourceSets.getByName("benchmark") {
        java.srcDirs("src/renderBenchmark/java", "src/release/java")
        manifest.srcFile("src/debug/AndroidManifest.xml")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
            isUniversalApk = true
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
            // Go PT binaries are already built with -s -w; stripping them
            // again is slow and memory-heavy in CI (daemon OOM).
            // libaether.so is the official unmodified Aether v2.5.0 binary
            // (see THIRD_PARTY_NOTICES.md): it must ship byte-identical, so
            // AGP must not strip it either. Legacy packaging above also
            // extracts it as an executable file for the child process.
            keepDebugSymbols += listOf("**/liblyrebird.so", "**/libconjure.so", "**/libaether.so", "**/libamneziawg.so", "**/libovpn3.so")
            // Restored source-parts from pre-removal builds must never
            // reintroduce the removed Direct engine libraries, the old
            // in-house EoW core (libyosra, replaced by official Aether) or
            // the OpenVPN libraries of the removed Riseup/VPN Gate exits.
            excludes += listOf(
                "**/libDirect.so", "**/libdirect_jni.so", "**/libbyedpi.so",
                "**/libyosra.so", "**/libopenvpn.so", "**/libovpnexec.so",
            )
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/versions/**/OSGI-INF/MANIFEST.MF"
        }
    }
}

android.applicationVariants.configureEach {
    val version = versionName
    outputs.configureEach {
        val apkOutput = this as com.android.build.gradle.internal.api.ApkVariantOutputImpl
        val abi = apkOutput.getFilter("ABI") ?: "universal"
        if (gpsMockTest && buildType.name == "debug") {
            apkOutput.outputFileName = "YosraVpn-${version}-gps-mock-test-${abi}.apk"
        } else if (buildType.name == "release") {
            apkOutput.outputFileName = "YosraVpn-${version}-${abi}.apk"
        }
    }
}

tasks.register("signReleaseWithRotation") {
    val apkDir = layout.buildDirectory.dir(if (gpsMockTest) "outputs/apk/debug" else "outputs/apk/release")
    val apksignerJar = android.sdkDirectory.resolve("build-tools/${android.buildToolsVersion}/lib/apksigner.jar")
    val lineage = rootProject.file("signing/rotation-lineage")
    val newSigningFile = rootProject.file("signing/new-signing.properties")
    doLast {
        check(lineage.isFile) { "Missing ${lineage.absolutePath}. Create it with apksigner rotate." }
        check(newSigningFile.isFile) { "Missing ${newSigningFile.absolutePath}" }
        val rotated = Properties().apply { newSigningFile.inputStream().use { load(it) } }
        val oldStore = signingPropertiesFile.parentFile.resolve(signingProperties.getProperty("storeFile"))
        val newStore = newSigningFile.parentFile.resolve(rotated.getProperty("storeFile"))
        val version = checkNotNull(android.defaultConfig.versionName)
        val apks = apkDir.get().asFile.listFiles { file ->
            file.isFile && file.name.startsWith("YosraVpn-$version-") && file.extension.equals("apk", ignoreCase = true)
        }.orEmpty()
        check(apks.isNotEmpty()) { "No release APKs to rotate in ${apkDir.get().asFile}" }
        apks.forEach { apk ->
            project.exec {
                environment("Yosra_OLD_KS_PASS", signingProperties.getProperty("storePassword"))
                environment("Yosra_OLD_KEY_PASS", signingProperties.getProperty("keyPassword"))
                environment("Yosra_NEW_KS_PASS", rotated.getProperty("storePassword"))
                environment("Yosra_NEW_KEY_PASS", rotated.getProperty("keyPassword"))
                commandLine(
                    "java", "-jar", apksignerJar.absolutePath, "sign",
                    "--ks", oldStore.absolutePath,
                    "--ks-key-alias", signingProperties.getProperty("keyAlias"),
                    "--ks-pass", "env:Yosra_OLD_KS_PASS",
                    "--key-pass", "env:Yosra_OLD_KEY_PASS",
                    "--next-signer",
                    "--ks", newStore.absolutePath,
                    "--ks-key-alias", rotated.getProperty("keyAlias"),
                    "--ks-pass", "env:Yosra_NEW_KS_PASS",
                    "--key-pass", "env:Yosra_NEW_KEY_PASS",
                    "--lineage", lineage.absolutePath,
                    apk.absolutePath,
                )
            }
            apk.parentFile.resolve("${apk.name}.idsig").delete()
        }
    }
}

// YosraVpn uses its own signing key from the first release, so there is no
// key-rotation lineage to apply; signReleaseWithRotation stays available as a
// manual task but is not wired into packaging.

val syncReleaseReadmes = tasks.register("syncReleaseReadmes") {
    group = "documentation"
    description = "Synchronize the release headings and APK names in both READMEs."
    doLast {
        val version = checkNotNull(android.defaultConfig.versionName)
        val versionLabel = "[0-9]+(?:\\.[0-9]+)+(?:[-+][A-Za-z0-9.+-]+)?"
        val apkName = Regex("YosraVpn-$versionLabel-(arm64-v8a|armeabi-v7a|x86_64|x86|universal)\\.apk")
        listOf(
            Triple("README.md", "تغییرات نسخه", "تغییرات-نسخه"),
            Triple("README.en.md", "What's new in", "whats-new-in"),
        ).forEach { (name, title, anchor) ->
            val readme = rootProject.file(name)
            val original = readme.readText()
            val heading = Regex("(?m)^## ${Regex.escape(title)} $versionLabel$")
            val contentsLink = Regex("(?m)^- \\[${Regex.escape(title)} $versionLabel\\]\\(#$anchor-[^)]*\\)$")
            val versionAnchor = version.lowercase().replace(Regex("[^a-z0-9-]"), "")
            val updated = original
                .replace(heading) { "## $title $version" }
                .replace(contentsLink) { "- [$title $version](#$anchor-$versionAnchor)" }
                .replace(apkName) { "YosraVpn-$version-${it.groupValues[1]}.apk" }
            if (updated != original) readme.writeText(updated)
        }
    }
}

tasks.matching { it.name == "assembleRelease" }.configureEach {
    dependsOn(syncReleaseReadmes)
    doLast {
        val dir = layout.buildDirectory.dir("outputs/apk/release").get().asFile
        val version = checkNotNull(android.defaultConfig.versionName)
        dir.resolve("YosraVpn-$version-universal.apk").copyTo(dir.resolve("app-release.apk"), overwrite = true)
        dir.resolve("WHICH-APK.txt").writeText(
            """
            YosraVpn $version
            Ù‡Ù…Ù‡ Ø§ÛŒÙ† ÙØ§ÛŒÙ„â€ŒÙ‡Ø§ Ø­Ø¯Ø§Ù‚Ù„ Ø§Ù†Ø¯Ø±ÙˆÛŒØ¯ Û· (Android 7.0) Ù…ÛŒâ€ŒØ®ÙˆØ§Ù‡Ù†Ø¯.
            All of these APKs require Android 7.0 or newer.

            YosraVpn-$version-arm64-v8a.apk
              Ú¯ÙˆØ´ÛŒâ€ŒÙ‡Ø§ÛŒ Û¶Û´ Ø¨ÛŒØªÛŒ â€” ØªÙ‚Ø±ÛŒØ¨Ø§Ù‹ Ù‡Ù…Ù‡ Ú¯ÙˆØ´ÛŒâ€ŒÙ‡Ø§ÛŒ Û²Û°Û±Û· Ø¨Ù‡ Ø¨Ø¹Ø¯. Ø³Ø¨Ú©â€ŒØªØ± Ø§Ø³Øª. Ù¾ÛŒØ´Ù†Ù‡Ø§Ø¯ Ø§ØµÙ„ÛŒ.
              64-bit phones (most devices from 2017 on). Smaller. Recommended.

            YosraVpn-$version-armeabi-v7a.apk
              Ú¯ÙˆØ´ÛŒâ€ŒÙ‡Ø§ÛŒ Û³Û² Ø¨ÛŒØªÛŒ Ù‚Ø¯ÛŒÙ…ÛŒ.
              32-bit phones only.

            YosraVpn-$version-universal.apk
              Ø±ÙˆÛŒ Ù‡Ù…Ù‡ Ù…Ø¹Ù…Ø§Ø±ÛŒâ€ŒÙ‡Ø§ Ù†ØµØ¨ Ù…ÛŒâ€ŒØ´ÙˆØ¯. Ø­Ø¬Ù… Ø¨ÛŒØ´ØªØ±.
              Works on every CPU. Largest file.
              app-release.apk Ù‡Ù…ÛŒÙ† ÙØ§ÛŒÙ„ Ø§Ø³Øª.

            YosraVpn-$version-x86_64.apk
            YosraVpn-$version-x86.apk
              Ø§Ù…ÙˆÙ„Ø§ØªÙˆØ± / Ø´Ø¨ÛŒÙ‡â€ŒØ³Ø§Ø². Ø¨Ø±Ø§ÛŒ Ú¯ÙˆØ´ÛŒ ÙˆØ§Ù‚Ø¹ÛŒ Ù†ÛŒØ³Øª.
              Emulators only, not real phones.

            Ù†Ø³Ø®Ù‡ universal Ø±Ø§ Ù…ÛŒâ€ŒØªÙˆØ§Ù† Ø¨Ø§ arm64 Ø±ÙˆÛŒ Ù‡Ù…Ø§Ù† Ú¯ÙˆØ´ÛŒ Û¶Û´ Ø¨ÛŒØªÛŒ Ø¢Ù¾Ø¯ÛŒØª Ú©Ø±Ø¯
            (Ù‡Ù…Ø§Ù† Ø§Ù…Ø¶Ø§ Ùˆ versionCode Ø¨Ø§Ù„Ø§ØªØ± ÛŒØ§ Ù…Ø³Ø§ÙˆÛŒ).
            """.trimIndent() + "\n",
            Charsets.UTF_8,
        )
    }
}

tasks.register("copyTvApkNextToDebug") {
    dependsOn("assembleTv")
    doLast {
        copy {
            from(layout.buildDirectory.dir("outputs/apk/tv")) {
                include("*.apk")
                rename { "app-tv-armeabi-v7a.apk" }
            }
            into(layout.buildDirectory.dir("outputs/apk/debug"))
        }
    }
}

val generatedPowAars = layout.buildDirectory.dir("generated/pow-aars")

val isolatePsiphonAar = tasks.register<Exec>("isolatePsiphonAar") {
    val out = generatedPowAars.map { it.file("psiphontunnel-isolated.aar") }
    inputs.file(file("libs/psiphontunnel-2.0.44.aar"))
    inputs.file(rootProject.file("scripts/isolate_psiphon_aar.py"))
    outputs.file(out)
    commandLine("python", rootProject.file("scripts/isolate_psiphon_aar.py").absolutePath)
    environment("POW_PSIPHON_SRC", file("libs/psiphontunnel-2.0.44.aar").absolutePath)
    environment("POW_PSIPHON_DST", out.get().asFile.absolutePath)
}

val patchV2raySeqAar = tasks.register<Exec>("patchV2raySeqAar") {
    val out = generatedPowAars.map { it.file("libv2ray-seqpatched.aar") }
    inputs.file(file("libs/libv2ray-native-tun.aar"))
    inputs.file(rootProject.file("scripts/patch_v2ray_seq.py"))
    outputs.file(out)
    commandLine("python", rootProject.file("scripts/patch_v2ray_seq.py").absolutePath)
    environment("POW_V2RAY_SRC", file("libs/libv2ray-native-tun.aar").absolutePath)
    environment("POW_V2RAY_DST", out.get().asFile.absolutePath)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")

    implementation(isolatePsiphonAar.map { it.outputs.files })
    implementation(patchV2raySeqAar.map { it.outputs.files })
    implementation("com.facebook.fresco:fresco:3.6.0")
    implementation("com.facebook.fresco:animated-webp:3.6.0")
    implementation("com.facebook.fresco:webpsupport:3.6.0")

    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    implementation("com.google.zxing:core:3.5.3")
    // OpenVPN3 personal-config engine (Apache-2.0); its bundled VpnService
    // is removed in the manifest — YosraVpnService hosts the engine itself.
    implementation("io.github.tim06:openvpn:1.1.3")
    implementation("io.github.tim06:basevpnprotocols:1.1.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

// Official Aether core (unmodified v2.5.0 binary, child process).
// CI downloads the pinned release archive per ABI, verifies its sha256
// and installs the binary as libaether.so; see .github/workflows/build.yml
// and THIRD_PARTY_NOTICES.md. The old in-house core is not built any more.
val officialAetherAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
val nativeNoticeAssets = layout.buildDirectory.dir("generated/nativeCoreNotices/assets")
val copyNativeCoreNotices = tasks.register<Sync>("copyNativeCoreNotices") {
    from(rootProject.file("THIRD_PARTY_NOTICES.md"))
    into(nativeNoticeAssets.map { it.dir("licenses") })
}
android.sourceSets.getByName("main").assets.srcDir(nativeNoticeAssets)
tasks.named("preBuild").configure { dependsOn(copyNativeCoreNotices) }

tasks.matching { it.name == "preReleaseBuild" }.configureEach {
    doLast {
        for (abi in officialAetherAbis) {
            val binary = file("src/main/jniLibs/$abi/libaether.so")
            check(binary.isFile && binary.length() > 1_000_000L) {
                "Official Aether libaether.so missing for $abi; CI fetches the pinned v2.5.0 archive."
            }
            for (removed in listOf("libyosra.so", "libopenvpn.so", "libovpnexec.so", "libDirect.so")) {
                check(!file("src/main/jniLibs/$abi/$removed").isFile) {
                    "$removed must not ship after the official-core migration ($abi)."
                }
            }
        }
    }
}
