import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    // AGP 9 的「内置 Kotlin」与当前 KSP 不兼容，故关闭内置 Kotlin（见 gradle.properties），
    // 显式应用 Kotlin 与 Compose 编译器插件。
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "com.chenzixin.wrongbook"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.chenzixin.wrongbook"
        minSdk = 24
        targetSdk = 37
        versionCode = 18
        versionName = "0.14.A01"

        // 更新源：仓库信息与镜像前缀。owner/repo 也可以在设置页里改。
        buildConfigField("String", "GITHUB_OWNER", "\"chenzhizixin2010\"")
        buildConfigField("String", "GITHUB_REPO", "\"wrongbook\"")
        // Alpha 通道走「只有 Release、没有源码」的分发仓库
        buildConfigField("String", "ALPHA_GITHUB_REPO", "\"wrongbook-alpha\"")
        buildConfigField("String", "UPDATE_MIRRORS", "\"https://gh-proxy.org/,https://gh-proxy.com/,https://gh.monlor.com/,https://ghproxy.net/,https://ghfast.top/\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }

        // 只保留真机 + 主流模拟器的 ABI：
        // - 32 位 x86 已经没有在售 Android 设备，留着白占 ~16MB（ML Kit 那套 .so 尤其大）
        // - arm 两种 + x86_64（MuMu 模拟器就是 x86_64，走查要用）
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    signingConfigs {
        // 固定开发签名：本地与 GitHub Actions 共用，保证「应用内更新」能覆盖安装。
        // 这是开发用自签名证书（密码在仓库里公开），**不要**用于应用商店上架。
        create("devFixed") {
            storeFile = rootProject.file("keystore/wrongbook-dev.jks")
            storePassword = "wrongbook123"
            keyAlias = "wrongbook"
            keyPassword = "wrongbook123"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("devFixed")
        }
        release {
            // release 暂用同一把开发签名，方便内测分发；上架前请换成你自己的证书
            signingConfig = signingConfigs.getByName("devFixed")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    androidResources {
        // 超分模型必须原样映射进内存，压缩后 TFLite 无法 mmap
        noCompress += "tflite"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)


    // Miuix（小米 HyperOS 风格）
    implementation(libs.miuix.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.icons)
    implementation(libs.cupertino)

    // Hilt
    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.compiler)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // 数据 / 安全
    implementation(libs.androidx.datastore.preferences)

    // 图片
    implementation(libs.coil.compose)

    // 超分推理（题目插图「高清重绘」用，模型内置在 assets/models）
    implementation(libs.tensorflow.lite)

    // PaddleOCR（PP-OCRv4）ONNX 推理；模型按需下载，不内置
    implementation(libs.onnxruntime.mobile)

    // 网络与序列化（P1 起使用）
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    // Markdown + LaTeX（P6 聊天渲染）
    implementation(libs.markwon.core)
    implementation(libs.markwon.ext.latex)
    implementation(libs.markwon.inline.parser)
    implementation(libs.jlatexmath.android)

    // 相机（P3）
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)

    // 本地 OCR（P3 使用）
    implementation(libs.mlkit.text.chinese)

    // 后台任务（P8 复习提醒）
    implementation(libs.androidx.work.runtime.ktx)

    // 测试
    testImplementation(libs.junit)

    // 仪器测试（DAO 行为，需要真机/模拟器）
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
