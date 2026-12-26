import java.io.FileInputStream
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// 优先从仓库外部读取正式签名配置，确保开源贡献者在无私钥时仍可回退 debug 签名编译
val keystorePropsFile = sequenceOf(
    System.getenv("CROWDCOUNTER_KEYSTORE_PROPS")?.let { file(it) },
    file("${System.getProperty("user.home")}/.config/crowdcounter/keystore.properties"),
    rootProject.file("keystore.properties"),
).firstOrNull { it != null && it.exists() }

val keystoreProps = Properties().apply {
    if (keystorePropsFile != null) {
        FileInputStream(keystorePropsFile).use { load(it) }
    }
}

android {
    namespace = "com.airdix.crowdcounter"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.airdix.crowdcounter"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "0.2.2"

        // 针对华为 P40 (Kirin 990 arm64-v8a) 精简包体
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        if (keystorePropsFile != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = if (keystorePropsFile != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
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

    // 关键：禁止压缩 ONNX 模型，降低首次加载解包内存峰值与耗时
    androidResources {
        noCompress += listOf("onnx")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")

    val cameraxVersion = "1.4.1"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.18.0")

    testImplementation("junit:junit:4.13.2")
}
