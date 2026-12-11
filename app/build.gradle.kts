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
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
