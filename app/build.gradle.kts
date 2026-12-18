plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tankxu.aethertv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.tankxu.aethertv"
        minSdk = 25 // Fire OS 6 (Fire TV Stick 4K 一代)
        targetSdk = 35
        versionCode = 3
        versionName = "0.2.1"
    }

    // 正式签名：CI 从环境变量读取（见 .github/workflows/release.yml），本地不设置时 release 包不签名
    val releaseKeystore = System.getenv("AETHERTV_KEYSTORE_FILE")
    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("AETHERTV_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("AETHERTV_KEY_ALIAS") ?: "aethertv"
                keyPassword = System.getenv("AETHERTV_KEY_PASSWORD") ?: System.getenv("AETHERTV_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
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


android.buildFeatures.buildConfig = true

dependencies {
    // AndroidX WebKit：document-start 注入适配脚本（addDocumentStartJavaScript）
    implementation("androidx.webkit:webkit:1.12.1")
    // ZXing core（纯 Java，无传递依赖）：首页显示手机遥控地址的二维码
    implementation("com.google.zxing:core:3.5.3")
}
