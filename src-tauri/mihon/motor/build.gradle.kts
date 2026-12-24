// Módulo que compilar.sh añade a una copia de Mihon.
plugins {
    alias(mihonx.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "lumbre.motor"
    defaultConfig {
        applicationId = "lumbre.motor"
        versionCode = 1
        versionName = "1"
    }
    buildTypes {
        getByName("release") {
            // sin reducir: las extensiones usan cualquier parte de estas librerías
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    packaging {
        // de las librerías nativas de Mihon, las extensiones solo usan la de JavaScript
        jniLibs.excludes += listOf("**/libarchive-jni.so", "**/libimagedecoder.so", "**/libconscrypt_jni.so", "**/libandroidx.graphics.path.so")
        resources.excludes += listOf("META-INF/**", "**/*.md", "LICENSE.txt")
    }
    lint.checkReleaseBuilds = false
}

kotlin {
    compilerOptions {
        optIn.add("kotlinx.serialization.ExperimentalSerializationApi")
    }
}

dependencies {
    implementation(projects.sourceApi)
    implementation(projects.core.common)
    implementation(projects.core.metro)
    implementation(projects.i18n)
    implementation(libs.bundles.serialization)
    implementation(libs.bundles.okhttp)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.injekt)
    implementation(libs.rxJava)
    implementation(libs.jsoup)
    implementation(libs.quickJs)
    implementation(libs.androidx.core)
    implementation(libs.androidx.preference)
}
