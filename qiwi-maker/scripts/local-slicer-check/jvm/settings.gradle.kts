// Projeto auxiliar (fora do build principal): compila e testa na JVM a lógica pura de
// android/app/src/main/kotlin/app/qiwi/q2/android/slicing/local, exporta o perfil Q2 em JSON
// para a validação no Chromium e faz checagem de tipos das classes Android contra o android-all
// do Robolectric (Maven Central), já que o container não tem Android SDK.
pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "local-slicer-jvm"
