import com.google.firebase.crashlytics.buildtools.gradle.CrashlyticsExtension

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
    alias(libs.plugins.firebase.crashlytics)
}

val rootExtra = rootProject.extra

android {
    namespace = "co.candyhouse.app"
    compileSdk = rootExtra["compileSdkVersion"] as Int

    signingConfigs {
        create("release") {
            val passStore = System.getenv("storePassword")
            val passKey = System.getenv("keyPassword")
            val ssmKeyAlias = System.getenv("keyAlias")
            storeFile = file("keystore/Sesame.jks")
            storePassword = "$passStore"
            keyPassword = "$passKey"
            keyAlias = "$ssmKeyAlias"

            // 处理 CI 环境中的签名文件
            if (System.getenv("CI") == "true") {
                println("CI signing...")
                // CI 环境中跳过签名配置检查，因为签名将由 GitHub Actions 处理
                storeFile = null
                storePassword = null
                keyPassword = null
                keyAlias = null
            }
        }
    }

    defaultConfig {
        // 不是 git 檢出（例如下載的 ZIP）時留空，不讓建置失敗；機器上仍需裝有 git
        val gitHash = providers.exec {
            commandLine("git", "rev-parse", "--short=9", "HEAD")
            isIgnoreExitValue = true
        }.standardOutput.asText.get().trim()
        applicationId = "co.candyhouse.sesame2"
        minSdk = rootExtra["minSdkVersion"] as Int
        targetSdk = rootExtra["targetSdkVersion"] as Int
        versionCode = 910
        versionName = "3.0.266"
        buildConfigField("String", "GIT_HASH", "\"$gitHash\"")
        // WiFi Module 2 连 Wi-Fi 时写入的网关租户标识
        buildConfigField("String", "GATEWAY_TENANT_ID", "\"${rootExtra["candyhouse.sesame.gatewayTenantId"]}\"")
    }

    buildTypes {
        debug {
            // 與正式版並存：套件名不同才能同時安裝
            applicationIdSuffix = ".debug"
            buildConfigField("String", "WEB_ORIGIN", "\"${rootExtra["candyhouse.sesame.web.dev"]}\"")
            manifestPlaceholders["crashlyticsCollectionEnabled"] = "false"
            configure<CrashlyticsExtension> { mappingFileUploadEnabled = false }
            isMinifyEnabled = false
        }

        release {
            buildConfigField("String", "WEB_ORIGIN", "\"${rootExtra["candyhouse.sesame.web.prod"]}\"")
            manifestPlaceholders["crashlyticsCollectionEnabled"] = "true"
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val releaseSigning = signingConfigs.getByName("release")
            // 沒有簽章檔（公開倉庫）時產出未簽章的 release
            if (releaseSigning.storeFile?.exists() == true) {
                println("Local signing...")
                signingConfig = releaseSigning
            }
            ndk {
                debugSymbolLevel = "FULL"
            }
        }

        create("ci") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
        }

    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "/META-INF/DEPENDENCIES"
        }
    }

    buildFeatures {
        buildConfig = true
    }
}

androidComponents {
    onVariants(selector().withBuildType("ci")) { variant ->
        if (System.getenv("CI") == "true") {
            val versionCode = System.getenv("VERSION_CODE")
            if (versionCode != null) {
                variant.outputs.forEach { output ->
                    output.versionCode.set(versionCode.toInt())
                    println("Set CI version: $versionCode")
                }
            }
        }
    }
}

dependencies {
    implementation(project(":sesameSdk"))

    implementation(libs.androidx.activity)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.firebase.analytics)
    implementation(libs.firebase.crashlytics)
    implementation(libs.dfu)
    implementation(libs.play.services.location)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
}
