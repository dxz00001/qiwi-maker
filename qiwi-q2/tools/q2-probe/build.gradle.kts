plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

dependencies {
    implementation(project(":integration:printer-moonraker"))
}

application {
    mainClass.set("app.qiwi.q2.tools.probe.MainKt")
    applicationName = "q2-probe"
    applicationDefaultJvmArgs = listOf("-Dstdout.encoding=UTF-8", "-Dfile.encoding=UTF-8")
}
