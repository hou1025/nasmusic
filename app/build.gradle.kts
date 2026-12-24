plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.chaquopy)
}

android {
    namespace = "com.nasmusic.player"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nasmusic.player"
        minSdk = 24
        targetSdk = 35
        versionCode = 135
        versionName = "2.3.98"
        // 内嵌 Python 搜索（Chaquopy）：保留 32 位 ABI，覆盖模拟器与主流机型。
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        }
    }

    buildTypes {
        release {
            // 选项B：release + R8 压缩体积；用 debug 签名以便覆盖安装（本地分发单包）。
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = libs.versions.composeCompiler.get() }

    // 让 Room 把每版 schema 落到 app/schemas/，纳入版本管理以支持迁移校验与回溯。
    ksp {
        arg("room.schemaLocation", "$projectDir/schemas")
        arg("room.incremental", "true")
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/DEPENDENCIES"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.documentfile)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.common)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.coil.compose)
    implementation(libs.okhttp)
    implementation(libs.smbj)
    implementation(libs.androidx.datastore.preferences)

    coreLibraryDesugaring(libs.desugar.jdk.libs)
}

// 内嵌 Python 搜索（Chaquopy）：Desktop MusicDL-WebPlayer 的裁剪版在设备本地跑，
// 手机不连电脑也能得到与桌面一致的搜索结果。Python 3.11 覆盖四 ABI（含 32 位）。
chaquopy {
    defaultConfig {
        // Python 3.11 是 Chaquopy 17.2.0 中唯一同时支持四 ABI（含 32 位 armeabi-v7a/x86）的版本。
        // 3.13 仅支持 arm64-v8a/x86_64，故按用户「ABI 保 32 位」要求固定 3.11。
        version = "3.11"
        pip {
            // 纯 Python 包（Chaquopy >=17 强制 --only-binary :all:，这些都有 wheel）。
            install("requests")
            install("click")
            install("json-repair")
            install("rich")
            install("typing-extensions")
            install("pathvalidate")
            install("beautifulsoup4")
            install("mutagen")
            install("tinytag")
            install("m3u8")
            install("tabulate")
            install("wcwidth")
            install("prettytable")
            install("platformdirs")
            install("prompt-toolkit")
            install("emoji")
            install("bleach")
            install("filetype")
            install("puremagic")
            install("fake-useragent")
            // native 包锁版本：确保命中 32 位（armeabi-v7a / x86）Android wheel。
            install("cryptography==42.0.8")
            install("pycryptodomex==3.21.0")
        }
    }
}
