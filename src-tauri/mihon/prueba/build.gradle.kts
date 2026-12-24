// Extensión de Mihon solo para las pruebas: lee de tools/manga_repo.py. No se incluye en la app.
plugins {
    alias(mihonx.plugins.android.application)
}

// -Psegunda=1: la versión siguiente, que además trae otra fuente. Sirve para probar una actualización y el cambio de fuente
val segunda = providers.gradleProperty("segunda").isPresent

android {
    namespace = "eu.kanade.tachiyomi.extension.es.prueba"
    defaultConfig {
        applicationId = "eu.kanade.tachiyomi.extension.es.prueba"
        versionCode = if (segunda) 2 else 1
        versionName = if (segunda) "1.6.2" else "1.6.1"
        manifestPlaceholders["clases"] = if (segunda) ".Prueba;.Segunda" else ".Prueba"
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        isCoreLibraryDesugaringEnabled = false
    }
    lint.checkReleaseBuilds = false
}

// las librerías las pone la app que carga la extensión
configurations.matching { it.name.endsWith("RuntimeClasspath") }.configureEach {
    exclude(group = "org.jetbrains.kotlin")
    exclude(group = "org.jetbrains")
}

dependencies {
    compileOnly(projects.sourceApi)
    compileOnly(projects.core.common)
    compileOnly(libs.okhttp.core)
    compileOnly(libs.rxJava)
    compileOnly(libs.androidx.preference)
}
