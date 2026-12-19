plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.lrb.beacon"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.lrb.beacon"
        minSdk = 26          // Android 8.0 — first release with the AdvertisingSet / Extended Advertising + Coded PHY APIs (API 26)
        targetSdk = 34
        versionCode = 7
        versionName = "1.2.1"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    buildFeatures {
        viewBinding = true
        // BuildConfig.VERSION_NAME feeds the session manifest's app_version —
        // must be generated (field logs 2026-12-18 exposed the hard-coded lie)
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// Robolectric inflates a full Android runtime on JVM — give the test workers
// real headroom and keep only one worker so small sandboxes survive.
tasks.withType<Test>().configureEach {
    maxHeapSize = "1024m"
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.11.1")
    testImplementation("androidx.test:core:1.5.0")
}
