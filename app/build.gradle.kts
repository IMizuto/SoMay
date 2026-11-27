import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val signingProps = Properties().apply {
    val file = rootProject.file("signing.properties")
    if (file.isFile) file.inputStream().use(::load)
}
val updateFeedUrl = providers.gradleProperty("somay.updateUrl")
    .orElse("https://github.com/IMizuto/SoMay/releases/latest/download/version.json")
    .get()
    .replace("\"", "\\\"")
val enableMinify = providers.gradleProperty("somay.minify").orElse("false").get().toBoolean()

android {
    namespace = "vn.somay"
    compileSdk = 36

    defaultConfig {
        applicationId = "vn.somay"
        minSdk = 26
        targetSdk = 36
        versionCode = 7
        versionName = "0.2.3"
        buildConfigField("String", "UPDATE_FEED_URL", "\"$updateFeedUrl\"")
    }

    signingConfigs {
        val storePath = signingProps.getProperty("storeFile")?.takeIf { it.isNotBlank() }
        if (storePath != null && file(storePath).isFile) {
            create("release") {
                storeFile = file(storePath)
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = enableMinify
            isShrinkResources = enableMinify
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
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

kotlin { jvmToolchain(17) }

tasks.withType<Test> {
    maxHeapSize = "128m"
    jvmArgs("-XX:+UseSerialGC")
}

ksp { arg("room.schemaLocation", file("schemas").path) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    testImplementation("junit:junit:4.13.2")
}
