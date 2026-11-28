plugins { kotlin("jvm") version "2.1.0" }

val repo = rootDir.resolve("../../..").canonicalFile
val local = repo.resolve("android/app/src/main/kotlin/app/qiwi/q2/android/slicing/local")
val localTest = repo.resolve("android/app/src/test/kotlin/app/qiwi/q2/android/slicing/local")
/** Arquivos que usam android.*: só entram na checagem de tipos (sourceSet androidCheck). */
val androidOnly = setOf("LocalSliceEngine.kt", "WebViewSliceHost.kt", "LocalSlicerRegistrar.kt", "LocalSlicerAvailability.kt", "LocalProjectInspector.kt")

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

sourceSets {
    main { kotlin.setSrcDirs(listOf(local)); kotlin.exclude { it.file.name in androidOnly } }
    test { kotlin.setSrcDirs(listOf(localTest)) }
    create("dump") {
        kotlin.srcDir("src/dump/kotlin")
        // O gerador de sintéticos mora nos testes do app (usado pelos testes e pelo corpus).
        kotlin.srcDir(localTest); kotlin.include("**/SyntheticProjects.kt", "DumpProfiles.kt", "DumpCorpus.kt")
        compileClasspath += main.get().output + main.get().compileClasspath; runtimeClasspath += main.get().output + main.get().runtimeClasspath }
    create("androidCheck") {
        kotlin.setSrcDirs(listOf(local, file("src/androidStub/kotlin")))
        compileClasspath += main.get().compileClasspath
    }
}
val coreJars = files(repo.resolve("core/domain/build/libs/domain.jar"), repo.resolve("core/model/build/libs/model.jar"))
dependencies {
    implementation(coreJars)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    "androidCheckCompileOnly"("org.robolectric:android-all:14-robolectric-10818077")
    "androidCheckCompileOnly"(coreJars)
    "androidCheckCompileOnly"("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.9.0")
}
tasks.test { testLogging { events("passed", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
tasks.register<JavaExec>("dumpProfiles") {
    description = "Grava os JSON de configurações do Q2LocalProfile em build/profiles."
    classpath = sourceSets["dump"].runtimeClasspath
    mainClass.set("DumpProfilesKt")
    args(layout.buildDirectory.dir("profiles").get().asFile.absolutePath, layout.buildDirectory.dir("models").get().asFile.absolutePath)
}

tasks.register<JavaExec>("dumpCorpus") {
    description = "Gera o corpus sintético, junta <corpus>/real e converte cada placa com o MeshInput (propriedades corpus/out)."
    classpath = sourceSets["dump"].runtimeClasspath
    mainClass.set("DumpCorpusKt")
    jvmArgs("-Dsun.jnu.encoding=UTF-8", "-Dfile.encoding=UTF-8") // nomes com acento (ex.: Büchse.3mf)
    args((project.findProperty("corpus") ?: layout.buildDirectory.dir("corpus").get().asFile.absolutePath).toString(),
        (project.findProperty("out") ?: layout.buildDirectory.dir("corpus-out").get().asFile.absolutePath).toString())
}
// O dump enxerga o que é `internal` no código do app (MiniJson etc.).
kotlin.target.compilations.getByName("dump").associateWith(kotlin.target.compilations.getByName("main"))
