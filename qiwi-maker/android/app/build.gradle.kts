import java.security.KeyStore
import java.security.cert.X509Certificate

plugins {
    id("com.android.application")
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

val releaseStore = providers.environmentVariable("QIWI_RELEASE_STORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("QIWI_RELEASE_STORE_PASSWORD").orNull
val releaseAlias = providers.environmentVariable("QIWI_RELEASE_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("QIWI_RELEASE_KEY_PASSWORD").orNull
val releaseSigningConfigured = listOf(releaseStore, releaseStorePassword, releaseAlias, releaseKeyPassword).all { !it.isNullOrBlank() }
val sourceRevision = providers.environmentVariable("QIWI_SOURCE_REVISION").orNull
    ?.takeIf { it.matches(Regex("[0-9a-fA-F]{7,40}")) }?.take(8) ?: "local"

val updateRepository = providers.environmentVariable("QIWI_UPDATE_REPOSITORY").orNull.orEmpty()
require(updateRepository.isEmpty() || updateRepository.matches(Regex("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}"))) {
    "QIWI_UPDATE_REPOSITORY must be the owner/name of a public GitHub release repository."
}

android {
    namespace = "app.qiwi.q2.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.qiwi.q2"
        minSdk = 26
        targetSdk = 36
        versionCode = 14
        versionName = "0.3.2"
        buildConfigField("String", "SOURCE_REVISION", "\"$sourceRevision\"")
        buildConfigField("String", "UPDATE_REPOSITORY", "\"$updateRepository\"")
        testInstrumentationRunner = "app.qiwi.q2.android.QiwiTestRunner"
    }

    if (updateRepository.isNotEmpty()) {
        sourceSets.getByName("release").apply {
            manifest.srcFile("src/directDistribution/AndroidManifest.xml")
            res.srcDir("src/directDistribution/res")
        }
    }

    signingConfigs {
        if (releaseSigningConfigured) create("publication") {
            storeFile = file(releaseStore!!)
            storePassword = releaseStorePassword
            keyAlias = releaseAlias
            keyPassword = releaseKeyPassword
        }
        // Keystore de DEBUG versionada de propósito (senha pública "android"): mantém a mesma
        // assinatura entre builds de CI para o APK atualizar no celular. Nunca usar em release.
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("publication")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // Uso pessoal: otimizado como release (Compose rápido), assinado com a keystore pinada para
        // atualizar por cima. Mesmo applicationId do release (app.qiwi.q2). Task: assemblePersonal.
        create("personal") {
            initWith(getByName("release"))
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            versionNameSuffix = "-personal"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    androidResources {
        generateLocaleConfig = true
        localeFilters += listOf("en", "pt-rBR", "pt-rPT", "de", "es", "fr", "hu", "in", "it", "ja", "ko", "nl", "pl", "ru", "sv", "th", "vi", "b+zh+Hans", "b+zh+Hant")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        // These pinned AndroidX binaries already ship stripped (all four ABIs, ELF checked).
        // Preserve their upstream bytes instead of requiring an NDK to strip them a second time.
        // This applies only to these prebuilt libraries, never to future project-native code.
        jniLibs.keepDebugSymbols += setOf("**/libandroidx.graphics.path.so", "**/libdatastore_shared_counter.so")
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "META-INF/versions/9/OSGI-INF/MANIFEST.MF")
    }

    // Manual language switching must work offline after an App Bundle install as well.
    bundle { language { enableSplit = false } }

    testOptions { unitTests.isReturnDefaultValues = true }
    lint {
        abortOnError = true
        warningsAsErrors = true
        xmlReport = true
        htmlReport = true
    }
}

// The shared public debug keystore is for community testing, never for a store submission.
gradle.taskGraph.whenReady {
    val publishing = allTasks.any { it.project.path == ":android:app" && it.name in setOf("assembleRelease", "bundleRelease") }
    check(updateRepository.isEmpty() || allTasks.none { it.project.path == ":android:app" && it.name == "bundleRelease" }) {
        "Build the Play Store bundle without QIWI_UPDATE_REPOSITORY."
    }
    if (publishing) {
        check(releaseSigningConfigured) { "Configure QIWI_RELEASE_STORE_FILE, QIWI_RELEASE_STORE_PASSWORD, QIWI_RELEASE_KEY_ALIAS and QIWI_RELEASE_KEY_PASSWORD for a public release. Never use debug.keystore." }
        val keyStore = KeyStore.getInstance(file(releaseStore!!), releaseStorePassword!!.toCharArray())
        val certificate = keyStore.getCertificate(releaseAlias) as? X509Certificate
        val sharedDebug = requireNotNull(KeyStore.getInstance(file("debug.keystore"), "android".toCharArray()).getCertificate("androiddebugkey"))
        check(certificate != null && keyStore.isKeyEntry(releaseAlias) &&
            !certificate.publicKey.encoded.contentEquals(sharedDebug.publicKey.encoded) &&
            !certificate.subjectX500Principal.name.contains("CN=Android Debug", ignoreCase = true)) {
            "The public release requires a private production signing certificate, not Android Debug or the shared project debug key."
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.webkit)
    implementation(project(":core:domain"))
    implementation(project(":integration:printer-moonraker"))
    implementation(project(":integration:slicer-client"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.splashscreen)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.core)
    implementation(libs.compose.material.icons.extended)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.work.runtime.ktx)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.okhttp.mockwebserver)
}

// Kotlin compiler options replace the deprecated kotlinOptions Android DSL.
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
