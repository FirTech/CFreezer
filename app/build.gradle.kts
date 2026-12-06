import com.android.build.api.dsl.ApplicationExtension
import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import java.security.KeyStore
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.HexFormat
import java.util.Locale
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val signingProperties = providers.gradleProperty("cfreezerSigningProperties")
    .map { rootProject.file(it) }
    .getOrElse(rootProject.file("keystore.properties"))
val explicitSigningStore = providers.gradleProperty("cfreezerSigningStore")
val buildIdentity = providers.gradleProperty("cfreezerBuildId")
    .getOrElse(SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()))
require(buildIdentity.matches(Regex("[A-Za-z0-9._-]{1,80}"))) { "Invalid CFreezer build ID" }
val strictLint = providers.gradleProperty("cfreezerStrictLint").map(String::toBoolean).getOrElse(false)
val supportedAbis = setOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
val targetAbis = providers.gradleProperty("cfreezerAbis")
    .map { value -> value.split(",").map(String::trim).toSet() }
    .getOrElse(supportedAbis)
require(targetAbis.isNotEmpty() && targetAbis.all { it in supportedAbis }) {
    "cfreezerAbis must be a comma-separated list of: ${supportedAbis.joinToString()}"
}

val verifyReleaseSigning by tasks.registering {
    doLast {
        check(signingProperties.isFile) { "Release requires the original signing properties" }
        val properties = Properties().apply {
            signingProperties.reader(Charsets.UTF_8).use { load(it) }
        }
        val store = explicitSigningStore.orNull ?: properties.getProperty("storeFile")
        val keystore = store?.let { rootProject.file(it) }
        check(keystore != null && keystore.isFile) { "Release signing keystore is missing" }
        val password = properties.getProperty("storePassword")?.toCharArray()
        val alias = properties.getProperty("keyAlias")
        check(password != null && alias != null) { "Release signing properties are incomplete" }
        val keys = KeyStore.getInstance(keystore, password)
        check(keys.isKeyEntry(alias)) { "Release signing key is missing" }
        val certificate = keys.getCertificate(alias)
        val fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.encoded))
        check(fingerprint == "7a0317bfdb97f88fabce2e29fc8141846ffb6583345555777a0f134f4518bcf8") {
            "Release signing certificate does not match the installed CFreezer release"
        }
    }
}

tasks.matching { it.name == "packageRelease" || it.name == "packageReleaseBundle" }.configureEach {
    dependsOn(verifyReleaseSigning)
}

configure<ApplicationExtension> {
    namespace = "nep.timeline.cfreezer"
    compileSdk = 37

    // versionCode = major*10000 + minor*100 + patch, so it is monotonic and still readable:
    // 1.0.0 -> 10000, 1.0.1 -> 10001, 1.1.0 -> 10100, 2.0.0 -> 20000.
    val releaseSeries = "1.0"
    val versionCodeInt = 10000
    val buildTime = SimpleDateFormat("MMddHHmm", Locale.ROOT).format(Date())
    val versionLabel = "CFreezer-$releaseSeries($buildTime)"

    defaultConfig {
        applicationId = "nep.timeline.cfreezer"
        minSdk = 28
        targetSdk = 37
        versionCode = versionCodeInt
        versionName = versionLabel
        buildConfigField("String", "BUILD_ID", "\"$buildIdentity\"")

        ndk {
            abiFilters += targetAbis
        }
    }

    val freezerType = "Release"

    val releaseKeystoreAvailable = signingProperties.isFile
    if (releaseKeystoreAvailable) {
        // Read as UTF-8: the default Properties encoding (ISO-8859-1) mangles a non-ASCII path
        // such as the signing folder's Chinese name.
        val keystoreProperties = Properties().apply {
            signingProperties.reader(Charsets.UTF_8).use { load(it) }
        }
        signingConfigs {
            create("release") {
                storeFile = (explicitSigningStore.orNull ?: keystoreProperties.getProperty("storeFile"))
                    ?.let { rootProject.file(it) }
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        getByName("release") {
            if (releaseKeystoreAvailable)
                signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
            buildConfigField("String", "FREEZER_TYPE", "\"$freezerType\"")
        }
        getByName("debug") {
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )

            buildConfigField("String", "BUILD_TIME", "\"$buildTime\"")
            buildConfigField("String", "FREEZER_TYPE", "\"$freezerType\"")
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    buildFeatures {
        aidl = true
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    lint {
        abortOnError = strictLint
        checkReleaseBuilds = false
        if (strictLint) {
            checkOnly += setOf(
                "HardcodedDebugMode", "MissingApplicationIcon", "NewApi",
                "UnsafeProtectedBroadcastReceiver", "UnspecifiedRegisterReceiverFlag",
            )
        }
    }

    packaging {
        resources {
            excludes += "**"
        }

        buildOutputs.all {
            (this as BaseVariantOutputImpl).outputFileName = "$versionLabel.apk"
        }
    }
}

dependencies {
    implementation("com.google.code.gson:gson:2.14.0")

    compileOnly("de.robv.android.xposed:api:82:sources")
    compileOnly("de.robv.android.xposed:api:82")
    compileOnly("org.projectlombok:lombok:1.18.46")
    annotationProcessor("org.projectlombok:lombok:1.18.46")
    implementation("commons-io:commons-io:2.22.0")
    implementation("dev.rikka.rikkax.parcelablelist:parcelablelist:2.0.1")
    implementation("androidx.navigation3:navigation3-runtime:1.1.1")
    implementation("androidx.navigation3:navigation3-runtime-android:1.1.1")
    implementation("io.coil-kt.coil3:coil-compose:3.4.0")

    implementation("top.yukonga.miuix.kmp:miuix-blur:0.9.0")
    implementation("top.yukonga.miuix.kmp:miuix-preference:0.9.0")
    implementation("top.yukonga.miuix.kmp:miuix-navigation3-ui:0.9.0")
    implementation("top.yukonga.miuix.kmp:miuix-icons:0.9.0")
    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.0")

    implementation("io.github.kyant0:backdrop:1.0.6")

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("com.google.accompanist:accompanist-drawablepainter:0.37.3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("com.kongzue.dialogx:DialogX:0.0.49")

    // Home-page card reordering. Chosen over a hand-rolled drag: it is the Compose-native,
    // LazyColumn-aware implementation already used by Lawnchair, Home Assistant, Mihon and
    // HeliBoard, and it handles the edge-scroll and per-item animation cases a local
    // implementation would have to re-derive.
    implementation("sh.calvin.reorderable:reorderable:3.1.0")

    testImplementation("junit:junit:4.13.2")
    testRuntimeOnly("de.robv.android.xposed:api:82")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")

    val libsuVersion = "6.0.0"
    implementation("com.github.topjohnwu.libsu:core:$libsuVersion")
    implementation("com.github.topjohnwu.libsu:service:$libsuVersion")
    implementation("com.github.topjohnwu.libsu:io:$libsuVersion")
}
