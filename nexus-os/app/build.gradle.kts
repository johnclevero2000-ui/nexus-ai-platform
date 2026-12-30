plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

// La firma llega por variables de entorno desde GitHub Actions. En el repositorio no hay ninguna clave.
val keystore = System.getenv("NEXUS_KEYSTORE")?.let(::file)?.takeIf { it.exists() }
val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace = "com.nexus.os"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nexus.os"
        minSdk = 34
        targetSdk = 35
        versionCode = build
        versionName = "0.7.$build"
        // Verdadero solo si la APK se firma con la clave guardada en los Secrets del repositorio.
        buildConfigField("boolean", "PERMANENT_SIGNATURE", (System.getenv("NEXUS_PERMANENT") == "true").toString())
        testInstrumentationRunner = "com.nexus.os.NexusTestRunner"
        manifestPlaceholders["nexusLabel"] = "@string/app_name"
    }

    signingConfigs {
        if (keystore != null) create("ci") {
            storeFile = keystore
            storePassword = System.getenv("NEXUS_KEYSTORE_PASSWORD")
            keyAlias = "nexus"
            keyPassword = System.getenv("NEXUS_KEYSTORE_PASSWORD")
        }
    }

    buildTypes {
        // APK de prueba de «Self Development»: se instala junto a la oficial, sin tocar sus datos ni usar su firma.
        if (findProperty("nexusPrueba") == "true") debug { applicationIdSuffix = ".prueba"; versionNameSuffix = "-prueba"; manifestPlaceholders["nexusLabel"] = "NEXUS prueba" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystore != null) signingConfigs.getByName("ci") else signingConfigs.getByName("debug")
            // Los Samsung con Android 14+ son arm64: dejar fuera el resto reduce mucho la APK.
            // La prueba en el emulador pide x86_64 con -PnexusAbi.
            ndk { abiFilters += (findProperty("nexusAbi") as String?) ?: "arm64-v8a" }
        }
    }

    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin") }
    lint { abortOnError = true; warningsAsErrors = false; checkReleaseBuilds = false; textReport = true }
}

// El complemento de Room evita que las variantes debug y release escriban a la vez el mismo esquema.
room { schemaDirectory("$projectDir/schemas") }

dependencies {
    implementation(project(":core"))
    implementation(libs.coroutines.android)
    implementation(libs.core.ktx)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)
    implementation(libs.documentfile)
    implementation(libs.mlkit.text)
    implementation(libs.mlkit.translate)
    implementation(libs.mlkit.language)
    // Editor de código. LGPL 2.1: ver docs/ARQUITECTURA_CODE.md
    implementation(libs.sora.editor)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.uiautomator)
    androidTestImplementation(libs.work.testing)
    androidTestImplementation(libs.room.testing)
}
