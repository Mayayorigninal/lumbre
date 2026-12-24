// Lo que no depende de Android: formato de los datos, mezcla, sincronización, copias y previsión de capítulos.
// Al ser Kotlin puro se prueba en segundos, sin emulador, y contra el JavaScript del PC (herramienta tools/paridad.mjs).
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
dependencies {
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation(kotlin("test"))
}
tasks.test {
    useJUnitPlatform()
    systemProperty("paridad", rootProject.file("paridad.json").path)
    systemProperty("muestras", rootProject.file("../tests/samples").path)
    systemProperty("dav", System.getenv("DAV") ?: "")
    inputs.file(rootProject.file("paridad.json")).optional()
    testLogging { events("passed", "failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
