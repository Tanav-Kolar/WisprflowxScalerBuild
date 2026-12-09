plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// The product name lives here (and nowhere else in code). It feeds the app_name string resource.
val appName = "Showhow"

android {
    namespace = "app.showhow"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.showhow"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.0.1"
        resValue("string", "app_name", appName)
        // The system shows this in Accessibility settings and cannot format it, so it is built here.
        // NEEDS CLARIFICATION: a translated copy will need a per-locale value.
        resValue(
            "string",
            "service_description",
            "$appName reads the screen only to point at what to tap. Nothing is stored or sent.",
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    testImplementation(libs.junit)
}
