plugins {
    alias(libs.plugins.android.library)
    `maven-publish`
}

android {
    namespace = "co.candyhouse.sesame"
    compileSdk = rootProject.extra["compileSdkVersion"] as Int
    defaultConfig {
        minSdk = rootProject.extra["minSdkVersion"] as Int
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = true }
    publishing { singleVariant("release") { withSourcesJar() } }
}

// 發佈設定寫在這裡，JitPack 才不會自行補上（它補的寫法在這種建置檔裡編不過）
publishing {
    publications {
        register<MavenPublication>("release") {
            afterEvaluate { from(components["release"]) }
        }
    }
}

dependencies {
    api(libs.androidx.lifecycle.livedata.core)
    api(libs.kotlinx.coroutines.core)
    api(libs.gson)
    implementation(libs.androidx.annotation)
}
