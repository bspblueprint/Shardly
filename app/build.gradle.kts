import java.security.KeyStore

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.bspblueprint.swiftget"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bspblueprint.swiftget"
        minSdk = 26
        targetSdk = 35
        // Each GitHub build gets a higher version code, so Android treats it as an update.
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "1.0." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        // Torrent engine ships native code for phones (64-bit and 32-bit ARM).
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // Permanent signing key, so new builds install over old ones. CI passes it in KEYSTORE_PATH
    // (KEYSTORE_BASE64 secret, or the locked signing/release.p12 that opens with the
    // KEYSTORE_PASSWORD secret). Without it the build is signed with a throwaway debug key.
    val keystorePath = System.getenv("KEYSTORE_PATH")
    val storePass = System.getenv("KEYSTORE_PASSWORD").orEmpty()
    val alias = System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() } ?: keystorePath?.let { path ->
        runCatching {
            val ks = KeyStore.getInstance("PKCS12")
            file(path).inputStream().use { input -> ks.load(input, storePass.toCharArray()) }
            ks.aliases().toList().firstOrNull { name -> ks.isKeyEntry(name) }
        }.getOrNull()
    }
    // A key that is set but can't be opened stops the build, so it is never quietly signed with a throwaway key.
    if (keystorePath != null && alias == null) {
        throw GradleException(
            if (storePass.isEmpty()) "A signing key is set but KEYSTORE_PASSWORD is empty"
            else "The signing key doesn't open with KEYSTORE_PASSWORD (or holds no key)"
        )
    }
    val appSigning = if (keystorePath != null && file(keystorePath).exists() && alias != null) {
        signingConfigs.create("app") {
            storeFile = file(keystorePath)
            storePassword = storePass
            keyAlias = alias
            keyPassword = System.getenv("KEY_PASSWORD")?.takeIf { it.isNotBlank() } ?: storePass
        }
    } else null

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = appSigning ?: signingConfigs.getByName("debug")
        }
        debug {
            if (appSigning != null) signingConfig = appSigning
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true; buildConfig = true }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // Keeps the torrent library's .so files compressed in the APK (smaller download).
        jniLibs.useLegacyPackaging = true
    }
    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
            // Screenshot tests write PNGs of the main screens to app/build/screenshots.
            all { it.systemProperty("roborazzi.test.record", "true") }
        }
    }
}

// The torrent tests run the real engine on the build computer, so they need its desktop library.
val torrentDesktop: Configuration by configurations.creating
val unpackTorrentLibrary = tasks.register<Copy>("unpackTorrentLibrary") {
    from({ torrentDesktop.map { zipTree(it) } }) { include("lib/x86_64/*.so") }
    into(layout.buildDirectory.dir("torrent-desktop"))
}
tasks.withType<Test>().configureEach {
    dependsOn(unpackTorrentLibrary)
    systemProperty("libtorrent4j.jni.path", layout.buildDirectory.file("torrent-desktop/lib/x86_64/libtorrent4j.so").get().asFile.absolutePath)
}

dependencies {
    torrentDesktop(libs.libtorrent4j.linux)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.okhttp)

    implementation(libs.libtorrent4j)
    implementation(libs.libtorrent4j.arm64)
    implementation(libs.libtorrent4j.arm)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
