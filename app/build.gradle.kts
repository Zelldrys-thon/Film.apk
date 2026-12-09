import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.cinemahub.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.cinemahub.app"
        minSdk = 24
        targetSdk = 34
        val localProperties = Properties()
        val localPropertiesFile = rootProject.file("local.properties")
        if (localPropertiesFile.exists()) {
            localProperties.load(localPropertiesFile.inputStream())
        }

        val appVersionName = (project.findProperty("VERSION_NAME") as? String)
            ?: System.getenv("VERSION_NAME")?.takeIf { it.isNotBlank() }
            ?: localProperties.getProperty("VERSION_NAME")
            ?: "1.2.2"
        val appVersionCode = (project.findProperty("VERSION_CODE") as? String)?.toIntOrNull()
            ?: System.getenv("VERSION_CODE")?.toIntOrNull()
            ?: localProperties.getProperty("VERSION_CODE")?.toIntOrNull()
            ?: 122
        versionCode = appVersionCode
        versionName = appVersionName

        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        val tmdbApiKey = localProperties.getProperty("TMDB_API_KEY") ?: "e9e9d8da18ae29fc430845952232787c"
        buildConfigField("String", "TMDB_API_KEY", "\"$tmdbApiKey\"")

        val githubRepo = localProperties.getProperty("GITHUB_REPO") ?: "Zelldrys-thon/Film.apk"
        buildConfigField("String", "GITHUB_REPO", "\"$githubRepo\"")

        val backendUrl = localProperties.getProperty("BACKEND_URL") ?: "https://film-apk.vercel.app/"
        buildConfigField("String", "BACKEND_URL", "\"$backendUrl\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.coil)

    // Lifecycle & ViewModel
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)

    // Coroutines
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.android)

    // Networking & Retrofit
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.google.code.gson:gson:2.10.1")

    // ExoPlayer (Media3 Native Video Player - 100% Ad-Free)
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-datasource:1.3.1")

    // Google Sign-In & Play Services Auth
    implementation("com.google.android.gms:play-services-auth:21.2.0")

    // On-device Background Removal (ML Kit Selfie Segmentation - cached offline)
    implementation("com.google.mlkit:segmentation-selfie:16.0.0-beta6")

    // Testing
    testImplementation(libs.junit)
}
