plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val debugApiBaseUrl = providers.gradleProperty("vyta.apiBaseUrl.debug").orElse("http://10.0.2.2:8000").get()
val releaseApiBaseUrl =
    providers.gradleProperty("vyta.apiBaseUrl.release").orElse("https://api.vyta.pillpal.xyz").get()

// Release builds must never talk plain HTTP; fail before any release build work starts.
val verifyReleaseApiBaseUrl =
    tasks.register("verifyReleaseApiBaseUrl") {
        val url = releaseApiBaseUrl
        doLast { check(url.startsWith("https://")) { "vyta.apiBaseUrl.release must be https://, was: $url" } }
    }
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verifyReleaseApiBaseUrl) }

android {
    namespace = "app.vyta"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.vyta"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        debug {
            buildConfigField("String", "API_BASE_URL", "\"$debugApiBaseUrl\"")
        }
        release {
            buildConfigField("String", "API_BASE_URL", "\"$releaseApiBaseUrl\"")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Signing is intentionally not configured yet; release is unsigned until secrets are wired in CI.
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":shared"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.koin.android)
    implementation(libs.androidx.work.runtime.ktx)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.sqldelight.sqlite.driver)
}
