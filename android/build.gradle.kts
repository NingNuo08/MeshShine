import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.ktfmt)
  id("com.android.compose.screenshot") version "0.0.1-alpha16" apply false
}

// Host-side visual checks are isolated from the regular release build.
val meshVisualTests = providers.gradleProperty("meshVisualTests").orNull == "true"

repositories {
  google()
  mavenCentral()
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

android {
  if (meshVisualTests) experimentalProperties["android.experimental.enableScreenshotTest"] = true
  ndkVersion = "23.1.7779620"
  compileSdk = providers.gradleProperty("androidCompileSdk").get().toInt()

  defaultConfig {
    applicationId = "com.tailscale.ipn.zh"
    minSdk = 26
    targetSdk = providers.gradleProperty("androidApiLevel").get().toInt()

    val client = getVersionProperty("CLIENT_VERSION")
    val core = getVersionProperty("CORE_VERSION")
    require(core.matches(Regex("""\d+\.\d+\.\d+""")))
    versionName = client
    versionCode = computeVersionCode(client)
    buildConfigField("String", "CORE_VERSION", "\"$core\"")
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    buildConfigField(
        "boolean",
        "USE_GOOGLE_DNS_FALLBACK",
        getLocalProperty("tailscale.useGoogleDnsFallback", "true"),
    )
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  packaging { jniLibs.keepDebugSymbols += "**/libgojni.so" }

  lint { warningsAsErrors = true }

  buildFeatures {
    buildConfig = true
    compose = true
  }

  flavorDimensions += "version"
  namespace = "com.tailscale.ipn"

  buildTypes {
    debug { manifestPlaceholders["leanbackRequired"] = isTV() }

    release {
      manifestPlaceholders["leanbackRequired"] = isTV()
      isMinifyEnabled = true
      isShrinkResources = true

      proguardFiles(
          getDefaultProguardFile("proguard-android-optimize.txt"),
          "proguard-rules.pro",
      )
    }
  }
}

if (meshVisualTests) apply(plugin = "com.android.compose.screenshot")

dependencies {
  // Android dependencies.
  implementation(libs.androidx.fragment)
  implementation(libs.androidx.core)
  implementation(libs.androidx.coreKtx)
  implementation(libs.androidx.browser)
  implementation(libs.androidx.security.crypto)
  implementation(libs.androidx.work.runtime)
  implementation(libs.androidx.work.runtimeKtx)

  // Kotlin dependencies.
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.kotlinx.coroutines.core)
  runtimeOnly(libs.kotlinx.coroutines.android)
  implementation(libs.kotlin.stdlib)
  implementation(libs.kotlin.reflect)

  // Compose dependencies.
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons)
  implementation(libs.androidx.compose.ui)
  debugImplementation(libs.androidx.compose.ui.tooling)
  implementation(libs.androidx.compose.ui.toolingPreview)
  implementation(libs.androidx.lifecycle.viewmodel.ktx)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.core.splashscreen)
  implementation(libs.androidx.compose.animation)

  // Navigation dependencies.
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.navigation.ui)

  // Supporting libraries.
  implementation(libs.coil.compose)
  implementation(libs.coil.network.okhttp)
  implementation(libs.zxing.core)
  implementation(libs.vico.compose)
  implementation(libs.vico.composeM3)
  implementation("io.github.kyant0:backdrop:2.0.1")

  // Tailscale dependencies.
  implementation(files("libs/libtailscale.aar"))

  // Integration tests.
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.ext.junitKtx)
  androidTestImplementation(libs.androidx.test.espresso.core)
  androidTestImplementation(libs.androidx.test.uiautomator)
  androidTestImplementation(libs.junit)

  if (meshVisualTests) {
    add("screenshotTestImplementation", platform(libs.androidx.compose.bom))
    add("screenshotTestImplementation", "com.android.tools.screenshot:screenshot-validation-api:0.0.1-alpha16")
    add("screenshotTestImplementation", libs.androidx.compose.ui.tooling)
  }

  // Unit tests.
  testImplementation(libs.junit)
  testImplementation(libs.mockito.core)
  testImplementation(libs.mockito.kotlin)
  testImplementation(libs.kotlinx.coroutines.test)
}

fun getLocalProperty(key: String, defaultValue: String): String {
  return try {
    val properties = Properties()
    project.file("local.properties").inputStream().use(properties::load)
    properties.getProperty(key) ?: defaultValue
  } catch (_: Throwable) {
    defaultValue
  }
}

fun getVersionProperty(key: String): String {
  val versionProperties = Properties()
  project.file("../zh/version.properties").inputStream().use(versionProperties::load)

  return versionProperties.getProperty(key).replace(Regex("^\"|\"$"), "")
}

// Reserve the old timestamp-based zh builds below 300 million.
fun computeVersionCode(client: String): Int {
  require(client.matches(Regex("""[1-9]\d{0,2}\.(0|[1-9]\d?)\.(0|[1-9]\d?)""")))
  val (major, minor, patch) = client.split(".").map { it.toInt() }
  return 300_000_000 + major * 100_000 + minor * 1000 + patch * 10 + (if (isTV()) 1 else 0)
}

fun isTV(): Boolean {
  return project.findProperty("PLATFORM")?.toString() == "tv"
}

// Some resource resolvers (notably Layoutlib) choose the generic zh pack for zh-TW or zh-HK
// if the only Traditional pack is script-qualified. Materialize exact region matches for
// all Hant regions without maintaining multiple copies of hundreds of translations.
abstract class StageMeshHantRegions : DefaultTask() {
  @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val traditional: DirectoryProperty
  @get:OutputDirectory abstract val generated: DirectoryProperty
  @get:javax.inject.Inject abstract val fs: org.gradle.api.file.FileSystemOperations

  @TaskAction fun stage() {
    fs.sync {
      into(generated)
      for (region in listOf("TW", "HK", "MO")) {
        from(traditional) {
          include("*.xml")
          into("values-zh-r$region")
        }
      }
    }
  }
}

androidComponents.onVariants { variant ->
  val task = tasks.register<StageMeshHantRegions>(
      "stage" + variant.name.replaceFirstChar { it.uppercaseChar() } + "MeshHantRegions") {
    traditional.set(layout.projectDirectory.dir("src/main/res/values-b+zh+Hant"))
  }
  variant.sources.res?.addGeneratedSourceDirectory(task, StageMeshHantRegions::generated)
}
