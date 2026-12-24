import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

val keystoreProps = Properties().apply {
  val propsFile = rootProject.file("keystore.properties")
  if (propsFile.isFile) propsFile.inputStream().use { load(it) }
}

fun signingProp(envKey: String, propKey: String): String? =
  System.getenv(envKey)?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty(propKey)?.takeIf { it.isNotBlank() }

val releaseKeystoreFile = signingProp("KEYSTORE_FILE", "storeFile")?.let { path ->
  val f = file(path)
  if (f.isFile) f else rootProject.file(path).takeIf { it.isFile }
}
val releaseStorePassword = signingProp("KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingProp("KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingProp("KEY_PASSWORD", "keyPassword")
val forceDebugSigning = (findProperty("useDebugSigning") as? String)?.equals("true", ignoreCase = true) == true
val enableAbiSplits = (findProperty("enableAbiSplits") as? String)?.equals("true", ignoreCase = true) == true
val hasReleaseSigning = !forceDebugSigning &&
  releaseKeystoreFile != null &&
  !releaseStorePassword.isNullOrBlank() &&
  !releaseKeyAlias.isNullOrBlank() &&
  !releaseKeyPassword.isNullOrBlank()

val resolvedVersionName = (findProperty("versionName") as? String)
  ?.removePrefix("v")
  ?.takeIf { it.isNotBlank() }
  ?: "1.0.0"
val resolvedVersionCode = (findProperty("versionCode") as? String)
  ?.toIntOrNull()
  ?.takeIf { it > 0 }
  ?: 10000

android {
  namespace = "com.example.memevault"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.example.memevault"
    minSdk = 28
    targetSdk = 36
    versionCode = resolvedVersionCode
    versionName = resolvedVersionName
  }

  signingConfigs {
    if (hasReleaseSigning) {
      create("release") {
        storeFile = releaseKeystoreFile
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
        enableV1Signing = true
        enableV2Signing = true
        enableV3Signing = true
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      signingConfig = if (hasReleaseSigning) {
        signingConfigs.getByName("release")
      } else {
        signingConfigs.getByName("debug")
      }
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = false
    shaders = false
  }

  androidResources {
    // Keep ML Kit bundled Chinese OCR models uncompressed so native AssetManager/mmap loads reliably
    noCompress += listOf("tflite", "fb", "pb", "binarypb", "bincfg", "conv_model", "lstm_model")
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }

  if (enableAbiSplits) {
    splits {
      abi {
        isEnable = true
        reset()
        include("arm64-v8a")
        isUniversalApk = true
      }
    }
  }
}

kotlin {
  jvmToolchain(21)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.play.services)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  debugImplementation(libs.androidx.compose.ui.tooling)

  // Image & Animated GIF / WebP rendering
  implementation(libs.coil.compose)
  implementation(libs.coil.gif)

  // HTTP/2 multiplexed networking & connection pooling for Meme Plaza
  implementation(libs.okhttp)

  // On-device Offline Chinese OCR & Pinyin indexing
  implementation(libs.mlkit.text.recognition.chinese)
  implementation(libs.pinyin4j)

  // User-consented Shizuku IPC bridge for reading QQ / WeChat / Telegram private sticker caches
  implementation(libs.shizuku.api)
  implementation(libs.shizuku.provider)

  // On-device ONNX Runtime for optional on-demand Chinese-CLIP semantic image search (weights NOT bundled in APK)
  implementation(libs.onnxruntime.android)

  // Local unit tests
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.org.json)

  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)
}
