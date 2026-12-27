import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
val keyFile = layout.buildDirectory.file("fk.p12").get().asFile
keyFile.parentFile.mkdirs()
keyFile.writeBytes(Base64.getDecoder().decode(rootProject.file("key.txt").readText().trim()))
android {
    namespace = "com.shamroukh.filekeeper"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.shamroukh.filekeeper"
        minSdk = 30
        targetSdk = 35
        versionCode = 2
        versionName = "1.1"
    }
    signingConfigs {
        getByName("debug") {
            storeFile = keyFile
            storeType = "PKCS12"
            storePassword = "filekeeper"
            keyAlias = "app"
            keyPassword = "filekeeper"
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
}
