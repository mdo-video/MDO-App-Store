plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
val vc=(project.findProperty("vc") as String?)?.toInt() ?: 1
android {
    namespace="it.mdovideo.ai"
    compileSdk=36
    defaultConfig {
        applicationId="it.mdovideo.ai"; minSdk=28; targetSdk=36; versionCode=vc; versionName="1.0.$vc"
        ndk { abiFilters += "arm64-v8a" }
    }
    buildFeatures { compose=true }
    compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
    val keyFile=System.getenv("STORE_KEY_FILE")
    if(!keyFile.isNullOrBlank() && file(keyFile).isFile) {
        signingConfigs { create("releaseKey") { storeFile=file(keyFile); storePassword=System.getenv("STORE_KEY_PASSWORD"); keyAlias="mdostore"; keyPassword=System.getenv("STORE_KEY_PASSWORD") } }
        buildTypes { getByName("release") { signingConfig=signingConfigs.getByName("releaseKey") } }
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-ai")
    implementation("com.google.firebase:firebase-auth")
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
    implementation("com.google.firebase:firebase-appcheck-playintegrity")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.foundation:foundation")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.0")
}
