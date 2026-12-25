plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.maxjchuang.agentpocket"
    compileSdk = 35
    ndkVersion = "30.0.16248370"

    externalNativeBuild {
        ndkBuild {
            path = file("src/main/jni/moonlight-core/Android.mk")
        }
    }

    defaultConfig {
        applicationId = "io.github.maxjchuang.agentpocket"
        minSdk = 24
        targetSdk = 34
        versionCode = 11
        versionName = "2.9"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jcodec:jcodec:0.2.5")
    implementation("org.jmdns:jmdns:3.6.5")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation(files("libs/zx.jar"))
}
