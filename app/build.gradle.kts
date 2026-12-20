plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mytv.tv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.mytv.tv"
        // API 22 = Fire OS 5 (oldest Fire TV sticks still in use)
        minSdk = 22
        targetSdk = 34
        // GitHub Actions sets these from the release tag (v1.2.3 -> name 1.2.3, code 10203).
        versionCode = System.getenv("MYTV_VERSION_CODE")?.toIntOrNull() ?: 1
        versionName = System.getenv("MYTV_VERSION_NAME") ?: "0.1.0"
    }

    // The release key lives only in GitHub Actions secrets, never in the repo or on a PC.
    // Without it (a local build), release APKs fall back to the debug key; those can't
    // update a TV that has the GitHub-built app installed.
    val releaseStore = System.getenv("MYTV_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    signingConfigs {
        if (releaseStore != null) {
            create("release") {
                storeFile = releaseStore
                storeType = "pkcs12"
                storePassword = System.getenv("MYTV_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MYTV_KEY_ALIAS")
                keyPassword = System.getenv("MYTV_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseStore != null) signingConfigs.getByName("release")
                            else signingConfigs.getByName("debug")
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

dependencies {
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("androidx.core:core-ktx:1.13.1")
    testImplementation("junit:junit:4.13.2")
}

tasks.withType<Test>().configureEach {
    // Optional: point at a folder of downloaded filter lists to test against real EasyList / uBO rules.
    System.getenv("CV_LISTS")?.let { environment("CV_LISTS", it) }
    testLogging { showStandardStreams = true }
}
