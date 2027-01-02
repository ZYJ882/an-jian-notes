plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

// 正式签名只从外部环境读取，禁止把密钥、密码或 signing.properties 提交进源码。
// 构建时提供：AN_JIAN_KEYSTORE、AN_JIAN_KEY_ALIAS、AN_JIAN_STORE_PASSWORD、AN_JIAN_KEY_PASSWORD。
fun externalSetting(name: String): String? =
    System.getenv(name)?.takeIf { it.isNotBlank() }
        ?: (project.findProperty(name) as String?)?.takeIf { it.isNotBlank() }

val formalKeystorePath = externalSetting("AN_JIAN_KEYSTORE")
val formalKeyAlias = externalSetting("AN_JIAN_KEY_ALIAS")
val formalStorePassword = externalSetting("AN_JIAN_STORE_PASSWORD")
val formalKeyPassword = externalSetting("AN_JIAN_KEY_PASSWORD")
val hasFormalSigning = listOf(
    formalKeystorePath,
    formalKeyAlias,
    formalStorePassword,
    formalKeyPassword
).all { !it.isNullOrBlank() } && file(formalKeystorePath!!).isFile

android {
    namespace = "com.example.anjiannotes"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.anjiannotes"
        minSdk = 26
        targetSdk = 35
        versionCode = 148
        versionName = "2.26.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    signingConfigs {
        if (hasFormalSigning) {
            create("formal") {
                storeFile = file(formalKeystorePath!!)
                storeType = "JKS"
                storePassword = formalStorePassword
                keyAlias = formalKeyAlias
                keyPassword = formalKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            if (hasFormalSigning) signingConfig = signingConfigs.getByName("formal")
        }
        release {
            isMinifyEnabled = false
            if (hasFormalSigning) signingConfig = signingConfigs.getByName("formal")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    // 内联 SVG 渲染（Apache-2.0，纯静态渲染、不执行 SVG 内嵌脚本），约 0.3 MB
    implementation(libs.androidsvg)
    ksp(libs.androidx.room.compiler)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
