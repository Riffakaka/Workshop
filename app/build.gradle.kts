plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    signingConfigs {
        create("argusRelease") {
            val keystorePath = System.getenv("ARGUS_RELEASE_KEYSTORE_PATH")

            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("ARGUS_RELEASE_STORE_PASSWORD")
                    ?: error("Missing ARGUS_RELEASE_STORE_PASSWORD")
                keyAlias = System.getenv("ARGUS_RELEASE_KEY_ALIAS")
                    ?: error("Missing ARGUS_RELEASE_KEY_ALIAS")
                keyPassword = System.getenv("ARGUS_RELEASE_KEY_PASSWORD")
                    ?: error("Missing ARGUS_RELEASE_KEY_PASSWORD")
            }
        }
    }

    ndkVersion = "27.0.12077973"
    namespace = "app.treatlist.ru"
    compileSdk = 35
    defaultConfig {
        applicationId = "app.treatlist.ru"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        externalNativeBuild {
            cmake {
                abiFilters += "arm64-v8a"
            }
        }
    }
    flavorDimensions += "edition"

    productFlavors {
        create("stable") {
            dimension = "edition"
            resValue("string", "app_name", "Мастерская")
        }
        create("dev") {
            dimension = "edition"
            applicationIdSuffix = ".argus"
            versionNameSuffix = "-dev"
            resValue("string", "app_name", "Мастерская АРГУС")
        }
    }

    buildTypes {
        getByName("release") {
            // Отдельный пакет АРГУСа с постоянной подписью.
            applicationIdSuffix = ".release"
            signingConfig = signingConfigs.getByName("argusRelease")
            isMinifyEnabled = false
        }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20261213")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
