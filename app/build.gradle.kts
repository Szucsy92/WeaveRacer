plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.weaveracer.game"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.weaveracer.game"
        minSdk = 26
        targetSdk = 35
        // The CI gives both: versionCode = the run number, versionName = the VERSION file
        versionCode = System.getenv("APP_VERSION_CODE")?.toIntOrNull() ?: (project.findProperty("ciVersionCode") as String?)?.toInt() ?: 1
        versionName = System.getenv("APP_VERSION_NAME") ?: (project.findProperty("ciVersionName") as String?) ?: "2.2.0"
        // Only 64-bit ARM (every phone of today): the WebRTC library is ~10 MB per ABI
        ndk { abiFilters += setOf("arm64-v8a") }
        // The updater looks for the latest release in the repository the build was made in
        buildConfigField("String", "RELEASE_REPOSITORY", "\"${System.getenv("GITHUB_REPOSITORY") ?: project.findProperty("releaseRepo") ?: ""}\"")
        // Multiplayer signalling: public Nostr relays (replaceable), an optional TURN server for hard networks (as in OurPlace)
        buildConfigField("String", "NOSTR_RELAYS", "\"${System.getenv("NOSTR_RELAYS")?.takeIf { it.isNotBlank() } ?: project.findProperty("nostrRelays") ?: "wss://relay.damus.io,wss://nos.lol,wss://relay.primal.net"}\"")
        buildConfigField("String", "TURN_URLS", "\"${System.getenv("TURN_URLS")?.takeIf { it.isNotBlank() } ?: ""}\"")
        buildConfigField("String", "TURN_USERNAME", "\"${System.getenv("TURN_USERNAME")?.takeIf { it.isNotBlank() } ?: ""}\"")
        buildConfigField("String", "TURN_CREDENTIAL", "\"${System.getenv("TURN_CREDENTIAL")?.takeIf { it.isNotBlank() } ?: ""}\"")
    }

    // Release signing as in OurPlace: the app's own key, kept encrypted on the repository's `signing` branch, made once by the
    // workflow on its first run and loaded from there every time after (KS_FILE / KS_PASSWORD / KS_ALIAS). Without it the release
    // build fails on purpose: an APK signed with a passing key could never update the installed one.
    signingConfigs {
        create("release") {
            System.getenv("KS_FILE")?.let { f ->
                storeFile = file(f); storePassword = System.getenv("KS_PASSWORD")
                keyAlias = System.getenv("KS_ALIAS") ?: "foggyrace"; keyPassword = System.getenv("KS_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            // No shrinking: WebRTC reaches its Java classes from native code (JNI), which R8 cannot see.
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
        jniLibs.useLegacyPackaging = true   // the native libraries go in compressed (a smaller download)
    }
    // All the recorded sound is Ogg Vorbis and the textures are JPEG (already compressed: deflating them again only costs install time).
    androidResources { noCompress += listOf("ogg", "jpg") }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    // Multiplayer: the phone-to-phone data channel (WebRTC) and the signalling over Nostr relays (WebSocket), as in OurPlace
    implementation("io.getstream:stream-webrtc-android:1.3.8")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

// The unit tests print what they measure (FollowBehaviorTest: how the orb behaves over whole runs): show it in the CI log, not only for failures.
tasks.withType<Test>().configureEach {
    testLogging { showStandardStreams = true }
}
