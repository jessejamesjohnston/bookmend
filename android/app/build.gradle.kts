import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlinx.kover")
    id("io.github.takahirom.roborazzi")
    // Open-source licenses screen: generates res/raw/aboutlibraries.json per variant.
    id("com.mikepenz.aboutlibraries.plugin.android")
}

kotlin {
    compilerOptions {
        // Zero warnings is the bar, in app and test code: a new compiler warning fails the build.
        // A suppression names its reason beside it.
        allWarningsAsErrors.set(true)
    }
}

android {
    namespace = "com.merrimentlabs.bookmend"
    compileSdk = 37
    // One small C file (src/main/jni/usbfs.c): the usbfs requests a port reset needs, which
    // Android's USB API doesn't offer. No other native code, no C++ runtime.
    ndkVersion = "28.2.13676358"
    externalNativeBuild {
        ndkBuild {
            path = file("src/main/jni/Android.mk")
        }
    }

    defaultConfig {
        applicationId = "com.merrimentlabs.bookmend"
        minSdk = 26
        targetSdk = 36
        // Every ABI Android runs on, so no device that installs Bookmend today stops matching.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")
        }
        versionCode = 5
        versionName = "0.1.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Release signing uses a key you supply, from the environment (BOOKMEND_KEYSTORE_PATH,
    // _KEYALIAS, _STOREPASSWORD, _KEYPASSWORD; scripts/release.sh sets these) or else from
    // ~/.config/bookmend/keystore.properties (storeFile, storePassword, keyAlias, keyPassword).
    // Neither ever enters the repository. That file is opened only when a release build that signs
    // was asked for: never for debug builds, tests or lint. -PbookmendKeystoreProperties=<file>
    // names another file (scripts/check-signing-isolation.sh uses it). -PdebugSignRelease signs a
    // release build with the debug key, for checking a shrunk build on an emulator; it is never
    // published, and doesn't open the file.
    val keystoreProps = (findProperty("bookmendKeystoreProperties") as String?)?.let(::File)
        ?: File(System.getProperty("user.home"), ".config/bookmend/keystore.properties")
    val releaseSigningAsked = !project.hasProperty("debugSignRelease") &&
        gradle.startParameter.taskNames.any { Regex("(^|:)(assemble|bundle|package|install)Release$").containsMatchIn(it) }
    val props = Properties().apply { if (releaseSigningAsked && keystoreProps.exists()) keystoreProps.inputStream().use { load(it) } }
    fun signing(env: String, prop: String): String? = System.getenv("BOOKMEND_KEYSTORE_$env") ?: props.getProperty(prop)
    val releaseStore = signing("PATH", "storeFile")
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = file(releaseStore)
                storePassword = signing("STOREPASSWORD", "storePassword")
                keyAlias = signing("KEYALIAS", "keyAlias")
                keyPassword = signing("KEYPASSWORD", "keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = when {
                releaseStore != null -> signingConfigs.getByName("release")
                project.hasProperty("debugSignRelease") -> signingConfigs.getByName("debug")
                else -> null
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    sourceSets {
        // Fixtures both the JVM tests and the on-device tests use.
        getByName("test").kotlin.directories += "src/sharedTest/java"
        getByName("androidTest").kotlin.directories += "src/sharedTest/java"
    }
    lint {
        // Zero warnings is the bar: a new lint warning fails the build. A check that is switched off
        // or suppressed says why where it is (app/lint.xml, or a comment beside the suppression).
        warningsAsErrors = true
        abortOnError = true
        lintConfig = file("lint.xml")
    }
    testOptions {
        unitTests {
            // Robolectric needs merged resources so code under test can load its strings.
            isIncludeAndroidResources = true
        }
    }
}

// Open-source licenses screen. The plugin writes res/raw/aboutlibraries.json for each variant
// from the RUNTIME classpath, so the release file lists exactly what ships (no test libraries).
// LicensesScreen reads it and adds the few things that aren't Gradle dependencies.
aboutLibraries {
    // The build never fetches license texts from the network (reproducible output).
    offlineMode = true
    collect {
        // License texts are vendored in aboutlibraries/licenses/ (offline mode has no other
        // source).
        configPath = file("aboutlibraries")
        // BOMs are version constraints, not code that ships.
        includePlatform = false
    }
    export {
        excludeFields.addAll("funding", "scm")
    }
    license {
        // A dependency under any other license fails the build, so a new one is a deliberate
        // review, not a silent addition to the screen.
        strictMode = com.mikepenz.aboutlibraries.plugin.StrictMode.FAIL
        allowedLicenses.addAll("Apache-2.0")
    }
}

dependencies {

    implementation("androidx.core:core-ktx:1.19.0")
    implementation("androidx.core:core-splashscreen:1.2.0")
    // Custom Tabs: links that leave the app open in an in-app browser tab on phones and tablets.
    implementation("androidx.browser:browser:1.10.0")
    // Matches what the instrumented-test stack (androidx.test 1.7) needs, so
    // the test classpath can agree with the app's.
    implementation("androidx.concurrent:concurrent-futures:1.2.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // Pinned past the BOM's 1.4.0: every Material 3 Expressive API (wavy progress,
    // LoadingIndicator, MaterialExpressiveTheme, MaterialShapes) lives on the
    // 1.5.0-alpha track. Expressive was removed from the 1.4 line at beta01.
    implementation("androidx.compose.material3:material3:1.5.0-alpha23")
    // material3 stopped depending on material-icons transitively in newer BOMs;
    // the icons artifacts are frozen at 1.7.x and are no longer BOM-managed.
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")

    // The wizard's steps, the back stack and predictive back between them.
    implementation("androidx.navigation:navigation-compose:2.9.8")

    // Adaptive layouts (window size classes + list-detail pane scaffold).
    // material3-adaptive-navigation-suite is deliberately absent: it exists for
    // apps with top-level destinations (bar/rail/drawer); a linear wizard has none.
    implementation("androidx.compose.material3.adaptive:adaptive:1.2.0")
    implementation("androidx.compose.material3.adaptive:adaptive-layout:1.2.0")
    implementation("androidx.compose.material3.adaptive:adaptive-navigation:1.2.0")

    // The download, the write and the check run off the main thread, and the screens follow them.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Reads Google's catalog JSON into data classes.
    implementation("com.google.code.gson:gson:2.14.0")

    testImplementation("junit:junit:4.13.2")
    // 4.16.1, not 4.17: on JDK 21, 4.17's FileDescriptor interceptor needs
    // jdk.internal.access and every Robolectric test fails at startup.
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.compose.ui:ui-test-junit4-accessibility")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.77.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.77.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4-accessibility")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

// Reference pictures of the main screens: compared by the unit tests, redrawn by recordPictures.
apply(from = rootProject.file("gradle/pictures.gradle.kts"))

// Coverage: everything counts except code marked @CoverageExempt (a thin
// layer over physical USB, Android 17 APIs Robolectric can't run), each with
// its reason in the source. The README lists them. CI fails below the bound.
kover {
    reports {
        filters {
            excludes {
                annotatedBy("com.merrimentlabs.bookmend.util.CoverageExempt")
            }
        }
        variant("debug") {
            verify {
                rule("line") { minBound(95, kotlinx.kover.gradle.plugin.dsl.CoverageUnit.LINE) }
            }
        }
    }
}

// The accessibility checks (ATF) bring full Guava, which already contains
// ListenableFuture and asks for the standalone artifact's empty placeholder,
// while the app pins listenablefuture 1.0. Instrumented-test classpaths drop
// the standalone artifact; the app's own APK still carries it.
configurations.matching { it.name.contains("AndroidTest") }.configureEach {
    exclude(group = "com.google.guava", module = "listenablefuture")
}
