pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "qiwi-maker"

// Módulos JVM puros: compilam e testam em qualquer máquina com JDK 17+.
include(":core:model")
include(":core:domain")
include(":integration:printer-moonraker")
include(":integration:slicer-client")
include(":tools:q2-probe")

// Módulos Android: só entram quando há Android SDK (ANDROID_HOME/ANDROID_SDK_ROOT
// ou sdk.dir em local.properties). Ver docs/adr/ADR-013-build-split.md.
val localProps = java.util.Properties().apply {
    val f = file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val androidSdk = localProps.getProperty("sdk.dir")
    ?: System.getenv("ANDROID_HOME")
    ?: System.getenv("ANDROID_SDK_ROOT")
val hasAndroidSdk = androidSdk != null && file(androidSdk).exists()
gradle.extra["hasAndroidSdk"] = hasAndroidSdk
if (hasAndroidSdk) {
    include(":android:app")
} else {
    logger.lifecycle("QIWI Maker: Android SDK não encontrado — compilando apenas módulos JVM.")
}
