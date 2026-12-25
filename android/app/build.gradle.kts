plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "lumbre.app"
    compileSdk = 36
    defaultConfig {
        // la misma que la app hecha con Tauri: la actualiza y trae sus datos (datos/Traslado.kt)
        applicationId = "io.github.mayayorigninal.lumbre"
        minSdk = 26
        targetSdk = 36
        versionCode = 7200 // la 0.7.1 llevaba el 7100
        versionName = "0.7.2"
        manifestPlaceholders["nombre"] = "Lumbre"
    }
    // un APK por procesador: cada teléfono descarga solo su parte
    splits { abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a", "x86_64"); isUniversalApk = false } }
    buildTypes {
        // se instala al lado de la de verdad, con sus propios datos, para probar en un aparato sin tocarla
        debug { applicationIdSuffix = ".prueba"; versionNameSuffix = "-prueba"; manifestPlaceholders["nombre"] = "Lumbre (prueba)" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    lint { fatal += "NewApi" } // usar algo que no existe en Android 8 cierra la app: que no compile
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true; unitTests.all { it.systemProperty("muestras", rootProject.file("../tests/samples").path); it.testLogging { events("passed", "failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } } }
    packaging { resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/versions/**", "DebugProbesKt.bin") }
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
dependencies {
    implementation(project(":nucleo"))
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("me.zhanghai.android.libarchive:library:1.1.6")
    implementation("io.legere:pdfiumandroid:2.0.1")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.work:work-runtime:2.10.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.16")
    testImplementation("androidx.test:core:1.7.0")
}

// El motor de lectura de los libros de texto es el mismo JavaScript del PC (app/js/nativa.js)
val web = layout.buildDirectory.dir("web")
val copyWeb = tasks.register<Sync>("copiarWeb") {
    from("../../app") { include("nativa.html", "js/**", "vendor/**", "fonts/**"); exclude("vendor/foliate-js/vendor/pdfjs/**", "vendor/libarchive/**", "js/manga/**", "**/README.md") }
    into(web.map { it.dir("web") })
}
android.sourceSets["main"].assets.srcDir(web)
// motor.apk lo crea src-tauri/mihon/compilar.sh; sin él todo funciona menos las fuentes de manga
android.sourceSets["main"].assets.srcDir("../../src-tauri/mihon/android/src/main/assets")
tasks.named("preBuild") { dependsOn(copyWeb) }
