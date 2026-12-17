plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
val vc = (project.findProperty("vc") as String?)?.toInt() ?: 1
android {
    namespace = "it.mdovideo.store"
    compileSdk = 36
    defaultConfig { applicationId = "it.mdovideo.store"; minSdk = 26; targetSdk = 36; versionCode = vc; versionName = "1.0.$vc" }
    buildFeatures { compose = true; aidl = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    val keyFile = System.getenv("STORE_KEY_FILE")
    if (!keyFile.isNullOrBlank() && file(keyFile).isFile) {
        signingConfigs { create("releaseKey") { storeFile = file(keyFile); storePassword = System.getenv("STORE_KEY_PASSWORD"); keyAlias = "mdostore"; keyPassword = System.getenv("STORE_KEY_PASSWORD") } }
        buildTypes { getByName("release") { signingConfig = signingConfigs.getByName("releaseKey") } }
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}

